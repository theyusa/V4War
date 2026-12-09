package io.nekohasekai.sagernet.tools.gps

import android.content.Context
import android.net.Network
import android.net.NetworkCapabilities
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appRequestsViaProxy
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.Proxy
import java.net.URLEncoder

/**
 * Online OpenStreetMap Nominatim geocoder and Active VPN Exit GeoIP coordinate resolver.
 * Uses the app's existing OkHttp proxy/tunnel configuration.
 */
object NominatimGeocoder {

    private const val NOMINATIM_SEARCH_URL = "https://nominatim.openstreetmap.org/search"
    private const val NOMINATIM_REVERSE_URL = "https://nominatim.openstreetmap.org/reverse"

    suspend fun search(query: String, limit: Int = 10): Result<List<GeoSearchResult>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "$NOMINATIM_SEARCH_URL?format=jsonv2&addressdetails=1&limit=${limit.coerceIn(1, 20)}&q=$encoded"
        val client = newHttpClient(viaProxy = appRequestsViaProxy(), timeoutSeconds = 10)
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", appUserAgent())
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Nominatim HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                parseSearchResults(body)
            }
        }
    }

    suspend fun reverse(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val url = "$NOMINATIM_REVERSE_URL?format=jsonv2&lat=$lat&lon=$lon&zoom=14"
        val client = newHttpClient(viaProxy = appRequestsViaProxy(), timeoutSeconds = 8)
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", appUserAgent())
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                obj.optString("display_name").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /**
     * Queries the currently active VPN exit IP and GeoIP coordinates using the app's
     * active proxy/tunnel setup, with offline city index + Nominatim fallback if an endpoint omits lat/lon.
     */
    suspend fun queryActiveVpnExitLocation(context: Context): Result<VpnExitLocationResult> = withContext(Dispatchers.IO) {
        if (!DataStore.serviceState.connected) {
            return@withContext Result.failure(IllegalStateException("VPN is not connected"))
        }

        val client = buildProxyExitClient()
            ?: return@withContext Result.failure(IllegalStateException("No active VPN proxy or tunnel network"))

        // 1. ipwho.is (returns ip, country, country_code, region, city, latitude, longitude)
        executeGet(client, "https://ipwho.is/")?.let { body ->
            parseIpWhoLocation(body)?.let { return@withContext Result.success(it) }
        }
        // 2. geojs.io (returns ip, country, country_code, region, city, latitude, longitude)
        executeGet(client, "https://get.geojs.io/v1/ip/geo.json")?.let { body ->
            parseGeoJsLocation(body)?.let { return@withContext Result.success(it) }
        }
        // 3. ipapi.co (returns ip, country_name, country_code, region, city, latitude, longitude)
        executeGet(client, "https://ipapi.co/json/")?.let { body ->
            parseIpApiCoLocation(body)?.let { return@withContext Result.success(it) }
        }
        // 4. ipinfo.io (returns ip, country, region, city, loc="lat,lon")
        executeGet(client, "https://ipinfo.io/json")?.let { body ->
            parseIpInfoLocation(body)?.let { return@withContext Result.success(it) }
        }
        // 5. ip-api.com (returns query, country, countryCode, regionName, city, lat, lon)
        executeGet(client, "http://ip-api.com/json/")?.let { body ->
            parseIpApiComLocation(body)?.let { return@withContext Result.success(it) }
        }

        // 6. Fallback: Cloudflare trace gives IP + country code -> match offline city index or Nominatim
        executeGet(client, "https://www.cloudflare.com/cdn-cgi/trace")?.let { body ->
            var ip = ""
            var loc = ""
            for (line in body.lines()) {
                val t = line.trim()
                if (t.startsWith("ip=")) ip = t.substringAfter("ip=").trim()
                if (t.startsWith("loc=")) loc = t.substringAfter("loc=").trim()
            }
            if (loc.isNotBlank()) {
                CityQuickIndex.findByCityOrCountry(context, "", loc, "")?.let { city ->
                    return@withContext Result.success(
                        VpnExitLocationResult(
                            ip = ip,
                            city = city.name,
                            region = "",
                            country = city.country,
                            countryCode = city.countryCode,
                            latitude = city.latitude,
                            longitude = city.longitude,
                            source = "cloudflare + offline index",
                        ),
                    )
                }
            }
        }

        Result.failure(IllegalStateException("Unable to determine active VPN exit coordinates"))
    }

    internal fun parseSearchResults(body: String): List<GeoSearchResult> {
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optString("lat").toDoubleOrNull() ?: obj.optDouble("lat", Double.NaN)
                val lon = obj.optString("lon").toDoubleOrNull() ?: obj.optDouble("lon", Double.NaN)
                if (!GeoMath.isValidCoordinate(lat, lon)) continue
                val fullName = obj.optString("display_name").ifBlank { GeoMath.formatWgs84(lat, lon, 4) }
                val shortName = obj.optString("name").ifBlank { fullName.substringBefore(',').trim() }
                val subtitle = fullName.substringAfter(',', "").trim()
                    .ifBlank { obj.optString("type").ifBlank { "OpenStreetMap" } }
                add(
                    GeoSearchResult(
                        displayName = shortName,
                        subtitle = subtitle,
                        latitude = lat,
                        longitude = lon,
                        isOffline = false,
                    ),
                )
            }
        }
    }

    internal fun parseIpWhoLocation(body: String): VpnExitLocationResult? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!json.optBoolean("success", true)) return null
        val lat = json.optDouble("latitude", Double.NaN)
        val lon = json.optDouble("longitude", Double.NaN)
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        return VpnExitLocationResult(
            ip = json.optString("ip"),
            city = json.optString("city"),
            region = json.optString("region"),
            country = json.optString("country"),
            countryCode = json.optString("country_code"),
            latitude = lat,
            longitude = lon,
            source = "ipwho.is",
        )
    }

    internal fun parseGeoJsLocation(body: String): VpnExitLocationResult? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val lat = json.optString("latitude").toDoubleOrNull() ?: json.optDouble("latitude", Double.NaN)
        val lon = json.optString("longitude").toDoubleOrNull() ?: json.optDouble("longitude", Double.NaN)
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        return VpnExitLocationResult(
            ip = json.optString("ip"),
            city = json.optString("city"),
            region = json.optString("region"),
            country = json.optString("country"),
            countryCode = json.optString("country_code"),
            latitude = lat,
            longitude = lon,
            source = "geojs.io",
        )
    }

    internal fun parseIpApiCoLocation(body: String): VpnExitLocationResult? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.optBoolean("error", false)) return null
        val lat = json.optDouble("latitude", Double.NaN)
        val lon = json.optDouble("longitude", Double.NaN)
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        return VpnExitLocationResult(
            ip = json.optString("ip"),
            city = json.optString("city"),
            region = json.optString("region"),
            country = json.optString("country_name").ifBlank { json.optString("country") },
            countryCode = json.optString("country_code").ifBlank { json.optString("country") },
            latitude = lat,
            longitude = lon,
            source = "ipapi.co",
        )
    }

    internal fun parseIpInfoLocation(body: String): VpnExitLocationResult? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val loc = json.optString("loc").split(',')
        if (loc.size != 2) return null
        val lat = loc[0].trim().toDoubleOrNull() ?: return null
        val lon = loc[1].trim().toDoubleOrNull() ?: return null
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        val cc = json.optString("country")
        return VpnExitLocationResult(
            ip = json.optString("ip"),
            city = json.optString("city"),
            region = json.optString("region"),
            country = cc,
            countryCode = cc,
            latitude = lat,
            longitude = lon,
            source = "ipinfo.io",
        )
    }

    internal fun parseIpApiComLocation(body: String): VpnExitLocationResult? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.optString("status") != "success") return null
        val lat = json.optDouble("lat", Double.NaN)
        val lon = json.optDouble("lon", Double.NaN)
        if (!GeoMath.isValidCoordinate(lat, lon)) return null
        return VpnExitLocationResult(
            ip = json.optString("query"),
            city = json.optString("city"),
            region = json.optString("regionName"),
            country = json.optString("country"),
            countryCode = json.optString("countryCode"),
            latitude = lat,
            longitude = lon,
            source = "ip-api.com",
        )
    }

    private fun buildProxyExitClient(): OkHttpClient? {
        if (!DataStore.mixedInboundDisabled) {
            return newHttpClient(viaProxy = true, timeoutSeconds = 6)
        }
        val net = tunnelNetwork() ?: return null
        return newHttpClient(viaProxy = false, timeoutSeconds = 6).newBuilder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(net.socketFactory)
            .dns(
                Dns { hostname ->
                    net.getAllByName(hostname).toList()
                },
            )
            .build()
    }

    private fun tunnelNetwork(): Network? {
        val network = SagerNet.connectivity.activeNetwork ?: return null
        val caps = SagerNet.connectivity.getNetworkCapabilities(network) ?: return null
        return network.takeIf { caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
    }

    private fun executeGet(client: OkHttpClient, url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", appUserAgent())
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }
}
