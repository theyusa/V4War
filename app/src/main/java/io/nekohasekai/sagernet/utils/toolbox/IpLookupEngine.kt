package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.bg.CoreServiceClient
import io.nekohasekai.sagernet.bg.proto.CoreConfigs
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import io.v4war.mobile.Mobile
import io.v4war.mobile.ResolveRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class IpCategory {
    PUBLIC,
    PRIVATE,
    LOOPBACK,
    CGNAT,
    FAKE_IP,
    LINK_LOCAL,
    MULTICAST,
    RESERVED,
}

data class IpGeoInfo(
    val ip: String,
    val version: Int,
    val category: IpCategory,
    val country: String = "",
    val countryCode: String = "",
    val region: String = "",
    val city: String = "",
    val isp: String = "",
    val org: String = "",
    val asn: String = "",
    val timezone: String = "",
    val source: String = "",
    val error: String = "",
)

data class IpTargetLookupResult(
    val query: String,
    val normalizedTarget: String,
    val isIpLiteral: Boolean,
    val resolvedVia: String,
    val results: List<IpGeoInfo>,
    val error: String = "",
)

data class ExitComparisonResult(
    val vpnConnected: Boolean,
    val proxyExit: IpGeoInfo?,
    val directExit: IpGeoInfo?,
)

data class LocalNetworkInfo(
    val transportKey: String,
    val interfaceName: String = "",
    val lanIp: String = "",
    val gateway: String = "",
    val dnsServers: List<String> = emptyList(),
)

enum class IpRiskSeverity {
    LOW,
    MEDIUM,
    HIGH,
    VERY_HIGH,
}

enum class IpRiskGroup {
    DATACENTER,
    BLACKLIST,
    PROXY,
}

data class IpRiskCheckItem(
    val group: IpRiskGroup,
    val key: String,
    val hit: Boolean?,
)

data class IpRiskReport(
    val ip: String,
    val score: Int,
    val severity: IpRiskSeverity,
    val country: String = "",
    val countryCode: String = "",
    val region: String = "",
    val city: String = "",
    val asn: String = "",
    val isp: String = "",
    val org: String = "",
    val hostname: String = "",
    val checks: List<IpRiskCheckItem> = emptyList(),
    val analysisNote: String = "",
    val source: String = "Scamalytics",
    val scamalyticsScore: Int? = null,
    val residentialProxyScore: Int? = null,
    val residentialProxyProvider: String = "",
    val ippureScore: Int? = null,
    val proxyCheckScore: Int? = null,
    val proxyCheckType: String = "",
    val isBroadcastIp: Boolean? = null,
    val isResidentialIp: Boolean? = null,
)

private data class IpPureRiskSignal(
    val ip: String,
    val fraudScore: Int? = null,
    val isResidential: Boolean? = null,
    val isBroadcast: Boolean? = null,
    val countryCode: String = "",
    val country: String = "",
    val region: String = "",
    val city: String = "",
    val asn: String = "",
    val org: String = "",
)

private data class ProxyCheckSignal(
    val ip: String,
    val risk: Int? = null,
    val isProxy: Boolean? = null,
    val type: String = "",
    val provider: String = "",
    val org: String = "",
)

object IpLookupEngine {

    private val ipv4Regex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")

    /** Strips URL schemes, credentials, paths, and ports cleanly to yield host or IP literal. */
    fun normalizeTarget(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains("://")) {
            runCatching {
                val host = URI(trimmed).host
                if (!host.isNullOrBlank()) return host.trim('[', ']')
            }
        }
        if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 1) return trimmed.substring(1, endBracket)
        }
        val withoutPath = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        val colonCount = withoutPath.count { it == ':' }
        if (colonCount == 1) {
            val candidateHost = withoutPath.substringBefore(':')
            val candidatePort = withoutPath.substringAfter(':')
            if (candidatePort.all { it.isDigit() }) {
                return candidateHost
            }
        }
        return withoutPath.trim('[', ']')
    }

    fun isIpLiteral(host: String): Boolean {
        if (host.isBlank()) return false
        if (ipv4Regex.matches(host)) {
            return host.split('.').all { it.toIntOrNull() in 0..255 }
        }
        return host.contains(':') && runCatching { InetAddress.getByName(host) is Inet6Address }.getOrDefault(false)
    }

    fun classifyIp(ip: String): Pair<Int, IpCategory> {
        val addr = runCatching { InetAddress.getByName(ip.trim()) }.getOrNull()
            ?: return 4 to IpCategory.RESERVED
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val category = when {
                b0 == 127 -> IpCategory.LOOPBACK
                b0 == 10 -> IpCategory.PRIVATE
                b0 == 172 && b1 in 16..31 -> IpCategory.PRIVATE
                b0 == 192 && b1 == 168 -> IpCategory.PRIVATE
                b0 == 100 && b1 in 64..127 -> IpCategory.CGNAT
                b0 == 198 && (b1 == 18 || b1 == 19) -> IpCategory.FAKE_IP
                b0 == 169 && b1 == 254 -> IpCategory.LINK_LOCAL
                b0 in 224..239 -> IpCategory.MULTICAST
                b0 == 0 || b0 >= 240 -> IpCategory.RESERVED
                else -> IpCategory.PUBLIC
            }
            return 4 to category
        }
        if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val category = when {
                addr.isLoopbackAddress -> IpCategory.LOOPBACK
                addr.isLinkLocalAddress -> IpCategory.LINK_LOCAL
                addr.isMulticastAddress -> IpCategory.MULTICAST
                addr.isSiteLocalAddress -> IpCategory.PRIVATE
                (b0 and 0xFE) == 0xFC -> IpCategory.PRIVATE // fc00::/7 ULA
                b0 == 0xFC && b1 == 0x00 -> IpCategory.FAKE_IP
                else -> IpCategory.PUBLIC
            }
            return 6 to category
        }
        return 4 to IpCategory.RESERVED
    }

    fun parseIpWhoJson(body: String, fallbackIp: String = ""): IpGeoInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!json.optBoolean("success", true)) return null
        val ip = json.optString("ip").ifBlank { fallbackIp }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        val conn = json.optJSONObject("connection")
        val tz = json.optJSONObject("timezone")
        val asnInt = conn?.optInt("asn", 0) ?: 0
        val asnStr = if (asnInt > 0) "AS$asnInt" else ""
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            country = json.optString("country"),
            countryCode = json.optString("country_code"),
            region = json.optString("region"),
            city = json.optString("city"),
            isp = conn?.optString("isp").orEmpty(),
            org = conn?.optString("org").orEmpty(),
            asn = asnStr,
            timezone = tz?.optString("id").orEmpty(),
            source = "ipwho.is",
        )
    }

    fun parseGeoJsJson(body: String, fallbackIp: String = ""): IpGeoInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ip = json.optString("ip").ifBlank { fallbackIp }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        val asnVal = json.optString("asn").takeIf { it.isNotBlank() && it != "0" }?.let {
            if (it.startsWith("AS", ignoreCase = true)) it.uppercase(Locale.US) else "AS$it"
        }.orEmpty()
        val org = json.optString("organization_name").ifBlank { json.optString("organization") }
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            country = json.optString("country"),
            countryCode = json.optString("country_code"),
            region = json.optString("region"),
            city = json.optString("city"),
            isp = org,
            org = org,
            asn = asnVal,
            timezone = json.optString("timezone"),
            source = "geojs.io",
        )
    }

    fun parseIpSbJson(body: String, fallbackIp: String = ""): IpGeoInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ip = json.optString("ip").ifBlank { fallbackIp }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        val asnNum = json.optInt("asn", 0)
        val asn = if (asnNum > 0) "AS$asnNum" else ""
        val org = json.optString("organization").ifBlank { json.optString("asn_organization") }
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            country = json.optString("country"),
            countryCode = json.optString("country_code"),
            region = json.optString("region"),
            city = json.optString("city"),
            isp = json.optString("isp").ifBlank { org },
            org = org,
            asn = asn,
            timezone = json.optString("timezone"),
            source = "ip.sb",
        )
    }

    fun parseIpInfoJson(body: String, fallbackIp: String = ""): IpGeoInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.has("bogon") && json.optBoolean("bogon")) {
            val ip = json.optString("ip").ifBlank { fallbackIp }
            if (ip.isBlank()) return null
            val (ver, cat) = classifyIp(ip)
            return IpGeoInfo(ip = ip, version = ver, category = cat, source = "ipinfo.io")
        }
        val ip = json.optString("ip").ifBlank { fallbackIp }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        val orgRaw = json.optString("org").trim()
        val firstToken = orgRaw.substringBefore(' ', "")
        val asn = if (firstToken.startsWith("AS", ignoreCase = true) && firstToken.length > 2) firstToken else ""
        val orgName = if (asn.isNotEmpty()) orgRaw.substringAfter(' ', orgRaw).trim() else orgRaw
        val countryCode = json.optString("country")
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            country = countryCode,
            countryCode = countryCode,
            region = json.optString("region"),
            city = json.optString("city"),
            isp = orgName,
            org = orgName,
            asn = asn,
            timezone = json.optString("timezone"),
            source = "ipinfo.io",
        )
    }

    fun parseIfconfigCoJson(body: String, fallbackIp: String = ""): IpGeoInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val ip = json.optString("ip").ifBlank { fallbackIp }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        val asn = json.optString("asn")
        val org = json.optString("asn_org")
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            country = json.optString("country"),
            countryCode = json.optString("country_iso"),
            region = json.optString("region_name"),
            city = json.optString("city"),
            isp = org,
            org = org,
            asn = asn,
            timezone = json.optString("time_zone"),
            source = "ifconfig.co",
        )
    }

    fun parseCloudflareTrace(body: String): IpGeoInfo? {
        var ip = ""
        var loc = ""
        for (line in body.lines()) {
            val t = line.trim()
            if (t.startsWith("ip=")) ip = t.substringAfter("ip=").trim()
            if (t.startsWith("loc=")) loc = t.substringAfter("loc=").trim()
        }
        if (ip.isBlank()) return null
        val (ver, cat) = classifyIp(ip)
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            countryCode = loc,
            country = loc,
            source = "cloudflare",
        )
    }

    private fun parsePlainIp(body: String, source: String): IpGeoInfo? {
        val ip = body.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (!isIpLiteral(ip)) return null
        val (ver, cat) = classifyIp(ip)
        return IpGeoInfo(ip = ip, version = ver, category = cat, source = source)
    }

    suspend fun resolveViaCore(domain: String): Pair<List<String>, String> {
        val localRunning = CoreRuntime.running?.instance
        if (localRunning != null) {
            return runCatching {
                val req = ResolveRequest().apply { addDomain(domain) }
                val iter = Mobile.resolveDomains(localRunning, CoreRuntime.platform, req)
                val ips = mutableListOf<String>()
                var err = ""
                if (iter.hasNext()) {
                    val res = iter.next()
                    err = res.error.orEmpty()
                    val addrs = res.addresses()
                    while (addrs.hasNext()) {
                        addrs.next().takeIf { it.isNotBlank() }?.let { ips.add(it) }
                    }
                }
                ips.distinct() to err
            }.getOrElse { emptyList<String>() to (it.message ?: "Resolve failed") }
        }
        return runCatching {
            val raw = CoreServiceClient.call { it.resolveDomain(domain) }
            val json = JSONObject(raw)
            val arr = json.optJSONArray("ips")
            val ips = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val ip = arr.optString(i).trim()
                        if (ip.isNotEmpty()) add(ip)
                    }
                }
            }.distinct()
            ips to json.optString("error")
        }.getOrElse { emptyList<String>() to (it.message ?: "Core IPC resolve failed") }
    }

    fun isVpnActive(connectivity: ConnectivityManager?): Boolean {
        if (DataStore.serviceState.connected) return true
        return findVpnNetwork(connectivity) != null
    }

    @Suppress("DEPRECATION")
    fun findVpnNetwork(connectivity: ConnectivityManager?): Network? {
        connectivity ?: return null
        val active = connectivity.activeNetwork?.takeIf { net ->
            val caps = connectivity.getNetworkCapabilities(net)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        if (active != null) return active
        return connectivity.allNetworks.firstOrNull { net ->
            val caps = connectivity.getNetworkCapabilities(net)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    suspend fun queryProxyExit(connectivity: ConnectivityManager? = null): IpGeoInfo? = withContext(Dispatchers.IO) {
        val vpnConnected = isVpnActive(connectivity)
        if (!vpnConnected) return@withContext null
        if (DataStore.serviceState.connected) {
            val viaSocks = queryOwnExit(buildClient(viaProxy = true, physicalNetwork = null))
            if (viaSocks.ip.isNotBlank() && viaSocks.error.isBlank()) return@withContext viaSocks
        }
        val tunnelClient = buildTunnelClient(connectivity, timeoutSeconds = 6)
        if (tunnelClient != null) {
            val viaTunnel = queryOwnExit(tunnelClient)
            if (viaTunnel.ip.isNotBlank() && viaTunnel.error.isBlank()) return@withContext viaTunnel
            return@withContext viaTunnel
        }
        IpGeoInfo(
            ip = "",
            version = 4,
            category = IpCategory.RESERVED,
            error = "Unable to reach IP lookup endpoints",
        )
    }

    /** The map must not fall back to another network or to the VPN if the chosen link goes away. */
    internal suspend fun directCountry(network: Network): String? = withContext(Dispatchers.IO) {
        if (DataStore.killSwitch || !io.nekohasekai.sagernet.widget.ExitIp.isLookupEnabled()) return@withContext null
        val client = buildClient(viaProxy = false, physicalNetwork = network, timeoutSeconds = 3)
        val result = queryOwnExitFast(client, System.currentTimeMillis() + DIRECT_EXIT_BUDGET_MS)
        result?.countryCode?.takeIf { result.error.isBlank() && it.isNotBlank() }
    }

    suspend fun queryDirectExit(connectivity: ConnectivityManager?): IpGeoInfo = withContext(Dispatchers.IO) {
        queryDirectOwnExit(connectivity, isVpnActive(connectivity))
    }

    suspend fun compareExits(connectivity: ConnectivityManager?): ExitComparisonResult =
        withContext(Dispatchers.IO) {
            val vpnConnected = isVpnActive(connectivity)
            coroutineScope {
                val proxyDeferred = async { queryProxyExit(connectivity) }
                val directDeferred = async { queryDirectOwnExit(connectivity, vpnConnected) }
                ExitComparisonResult(
                    vpnConnected = vpnConnected,
                    proxyExit = proxyDeferred.await(),
                    directExit = directDeferred.await(),
                )
            }
        }

    private fun queryDirectOwnExit(connectivity: ConnectivityManager?, vpnConnected: Boolean): IpGeoInfo {
        val deadlineMs = System.currentTimeMillis() + DIRECT_EXIT_BUDGET_MS
        val candidates = candidatePhysicalNetworks(connectivity).take(2)
        for (net in candidates) {
            if (System.currentTimeMillis() >= deadlineMs) break
            val info = queryOwnExitFast(buildClient(viaProxy = false, physicalNetwork = net, timeoutSeconds = 3), deadlineMs)
            if (info != null && info.error.isBlank() && info.ip.isNotBlank()) return info
        }
        if (!vpnConnected && System.currentTimeMillis() < deadlineMs) {
            val unbound = queryOwnExitFast(buildClient(viaProxy = false, physicalNetwork = null, timeoutSeconds = 3), deadlineMs)
            if (unbound != null && unbound.error.isBlank() && unbound.ip.isNotBlank()) return unbound
        }
        return IpGeoInfo(
            ip = "",
            version = 4,
            category = IpCategory.RESERVED,
            error = "Direct network unavailable or timed out",
        )
    }

    private fun queryOwnExitFast(client: OkHttpClient, deadlineMs: Long): IpGeoInfo? {
        if (System.currentTimeMillis() < deadlineMs) {
            executeGet(client, "https://ipwho.is/")?.let { body ->
                parseIpWhoJson(body)?.let { return it }
            }
        }
        if (System.currentTimeMillis() < deadlineMs) {
            executeGet(client, "https://1.1.1.1/cdn-cgi/trace")?.let { body ->
                parseCloudflareTrace(body)?.let { return it }
            }
        }
        if (System.currentTimeMillis() < deadlineMs) {
            executeGet(client, "https://ipinfo.io/json")?.let { body ->
                parseIpInfoJson(body)?.let { return it }
            }
        }
        return null
    }

    private const val DIRECT_EXIT_BUDGET_MS = 3_800L

    suspend fun lookupTarget(
        rawQuery: String,
        viaProxy: Boolean,
        connectivity: ConnectivityManager?,
    ): IpTargetLookupResult = withContext(Dispatchers.IO) {
        val target = normalizeTarget(rawQuery)
        if (target.isBlank()) {
            return@withContext IpTargetLookupResult(
                query = rawQuery,
                normalizedTarget = "",
                isIpLiteral = false,
                resolvedVia = "",
                results = emptyList(),
                error = "Invalid host or IP",
            )
        }

        val vpnConnected = isVpnActive(connectivity)
        val useProxy = viaProxy && vpnConnected
        val candidates = if (!useProxy) candidatePhysicalNetworks(connectivity) else emptyList()
        val primaryPhysical = candidates.firstOrNull()
        val primaryClient = buildClient(viaProxy = useProxy, physicalNetwork = primaryPhysical)

        if (isIpLiteral(target)) {
            val info = lookupIpDetailsWithFallback(primaryClient, target, useProxy, vpnConnected, candidates)
            return@withContext IpTargetLookupResult(
                query = rawQuery,
                normalizedTarget = target,
                isIpLiteral = true,
                resolvedVia = if (useProxy) "Proxy" else "Direct",
                results = listOf(info),
            )
        }

        val resolvedIps = mutableListOf<String>()
        var resolvedVia = "System DNS"
        if (useProxy) {
            val (coreIps, _) = resolveViaCore(target)
            if (coreIps.isNotEmpty()) {
                resolvedIps.addAll(coreIps)
                resolvedVia = "Core DNS"
            }
        }

        if (resolvedIps.isEmpty()) {
            for (net in candidates) {
                val addrs = runCatching { net.getAllByName(target) }.getOrNull()
                if (addrs != null && addrs.isNotEmpty()) {
                    addrs.mapNotNull { it.hostAddress }.distinct().forEach { resolvedIps.add(it) }
                    if (resolvedIps.isNotEmpty()) {
                        resolvedVia = "Physical Network DNS"
                        break
                    }
                }
            }
        }

        if (resolvedIps.isEmpty()) {
            runCatching {
                InetAddress.getAllByName(target)
                    .mapNotNull { it.hostAddress }
                    .distinct()
                    .forEach { resolvedIps.add(it) }
                if (resolvedIps.isNotEmpty()) resolvedVia = "System DNS"
            }
        }

        if (resolvedIps.isEmpty()) {
            return@withContext IpTargetLookupResult(
                query = rawQuery,
                normalizedTarget = target,
                isIpLiteral = false,
                resolvedVia = resolvedVia,
                results = emptyList(),
                error = "DNS resolution returned no addresses",
            )
        }

        val capped = resolvedIps.distinct().take(6)
        val details = coroutineScope {
            capped.map { ip ->
                async { lookupIpDetailsWithFallback(primaryClient, ip, useProxy, vpnConnected, candidates) }
            }.awaitAll()
        }

        IpTargetLookupResult(
            query = rawQuery,
            normalizedTarget = target,
            isIpLiteral = false,
            resolvedVia = resolvedVia,
            results = details,
        )
    }

    private fun lookupIpDetailsWithFallback(
        primaryClient: OkHttpClient,
        ip: String,
        useProxy: Boolean,
        vpnConnected: Boolean,
        candidates: List<Network>,
    ): IpGeoInfo {
        val first = lookupIpDetails(primaryClient, ip)
        if (first.error.isBlank()) return first
        if (!useProxy) {
            for (alt in candidates.drop(1).take(2)) {
                val res = lookupIpDetails(buildClient(viaProxy = false, physicalNetwork = alt), ip)
                if (res.error.isBlank()) return res
            }
            if (!vpnConnected && candidates.isNotEmpty()) {
                val unbound = lookupIpDetails(buildClient(viaProxy = false, physicalNetwork = null), ip)
                if (unbound.error.isBlank()) return unbound
            }
        } else if (vpnConnected) {
            // If direct geo endpoints failed through proxy or proxy geo failed, keep error accurate.
            return first
        }
        return first
    }

    private fun queryOwnExit(client: OkHttpClient): IpGeoInfo {
        executeGet(client, "https://ipwho.is/")?.let { body ->
            parseIpWhoJson(body)?.let { return it }
        }
        executeGet(client, "https://ipinfo.io/json")?.let { body ->
            parseIpInfoJson(body)?.let { return it }
        }
        executeGet(client, "https://api.ip.sb/geoip")?.let { body ->
            parseIpSbJson(body)?.let { return it }
        }
        executeGet(client, "https://get.geojs.io/v1/ip/geo.json")?.let { body ->
            parseGeoJsJson(body)?.let { return it }
        }
        executeGet(client, "https://ifconfig.co/json")?.let { body ->
            parseIfconfigCoJson(body)?.let { return it }
        }
        executeGet(client, "https://1.1.1.1/cdn-cgi/trace")?.let { body ->
            parseCloudflareTrace(body)?.let { return it }
        }
        executeGet(client, "https://api64.ipify.org")?.let { body ->
            parsePlainIp(body, "ipify")?.let { return it }
        }
        return IpGeoInfo(
            ip = "",
            version = 4,
            category = IpCategory.RESERVED,
            error = "Unable to reach IP lookup endpoints",
        )
    }

    private fun lookupIpDetails(client: OkHttpClient, ip: String): IpGeoInfo {
        val (ver, cat) = classifyIp(ip)
        if (cat != IpCategory.PUBLIC) {
            return IpGeoInfo(ip = ip, version = ver, category = cat, source = "local")
        }
        executeGet(client, "https://ipwho.is/$ip")?.let { body ->
            parseIpWhoJson(body, ip)?.let { return it }
        }
        executeGet(client, "https://ipinfo.io/$ip/json")?.let { body ->
            parseIpInfoJson(body, ip)?.let { return it }
        }
        executeGet(client, "https://api.ip.sb/geoip/$ip")?.let { body ->
            parseIpSbJson(body, ip)?.let { return it }
        }
        executeGet(client, "https://get.geojs.io/v1/ip/geo/$ip.json")?.let { body ->
            parseGeoJsJson(body, ip)?.let { return it }
        }
        return IpGeoInfo(
            ip = ip,
            version = ver,
            category = cat,
            error = "Geo lookup unavailable",
        )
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

    private fun buildTunnelClient(
        connectivity: ConnectivityManager?,
        timeoutSeconds: Long = 6,
    ): OkHttpClient? {
        val vpnNet = findVpnNetwork(connectivity) ?: return null
        return OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .socketFactory(vpnNet.socketFactory)
            .dns(
                Dns { hostname ->
                    val addrs = runCatching { vpnNet.getAllByName(hostname).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("Unable to resolve $hostname on VPN tunnel")
                },
            )
            .build()
    }

    private fun buildClient(
        viaProxy: Boolean,
        physicalNetwork: Network?,
        timeoutSeconds: Long = if (viaProxy) 6 else 5,
        connectivity: ConnectivityManager? = null,
    ): OkHttpClient {
        if (viaProxy) {
            if (DataStore.serviceState.connected) {
                return newHttpClient(viaProxy = true, timeoutSeconds = timeoutSeconds)
            }
            buildTunnelClient(connectivity, timeoutSeconds)?.let { return it }
            return newHttpClient(viaProxy = true, timeoutSeconds = timeoutSeconds)
        }
        if (physicalNetwork != null) {
            // Bypass DataStore.killSwitch / global proxy settings and bind strictly to the physical interface.
            return OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .socketFactory(physicalNetwork.socketFactory)
                .dns(
                    Dns { hostname ->
                        val addrs = runCatching { physicalNetwork.getAllByName(hostname).toList() }.getOrDefault(emptyList())
                        if (addrs.isNotEmpty()) addrs else throw UnknownHostException("Unable to resolve $hostname on physical network")
                    },
                )
                .build()
        }
        return newHttpClient(viaProxy = false, timeoutSeconds = timeoutSeconds)
    }

    @Suppress("DEPRECATION")
    fun candidatePhysicalNetworks(connectivity: ConnectivityManager?): List<Network> {
        connectivity ?: return emptyList()
        val activeNonVpn = connectivity.activeNetwork?.takeIf { net ->
            val caps = connectivity.getNetworkCapabilities(net)
            caps != null &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        return connectivity.allNetworks
            .mapNotNull { net ->
                val caps = connectivity.getNetworkCapabilities(net) ?: return@mapNotNull null
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
                var score = 0
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)) score += 1000
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) score += 400
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)) score += 200
                if (net == activeNonVpn) score += 80
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) score += 30
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) score += 25
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) score += 15
                net to score
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    fun findPhysicalNetwork(connectivity: ConnectivityManager?): Network? =
        candidatePhysicalNetworks(connectivity).firstOrNull()

    fun normalizeCountryCode(raw: String?): String {
        val code = raw?.trim()?.uppercase(Locale.US)?.let {
            if (it == "UK") "GB" else it
        }.orEmpty()
        if (code == "XX" || code.length != 2) return ""
        return if (code[0] in 'A'..'Z' && code[1] in 'A'..'Z') code else ""
    }

    fun countryCodeToFlagEmoji(countryCode: String?): String {
        val code = normalizeCountryCode(countryCode)
        if (code.isEmpty()) return "🌐"
        val first = Character.codePointAt(code, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(code, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }

    fun detectLocalNetworkInfo(connectivity: ConnectivityManager?): LocalNetworkInfo {
        connectivity ?: return LocalNetworkInfo(transportKey = "none")
        val net = findPhysicalNetwork(connectivity) ?: return LocalNetworkInfo(transportKey = "none")
        val caps = connectivity.getNetworkCapabilities(net)
        val transportKey = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        val lp = connectivity.getLinkProperties(net)
        val ifName = lp?.interfaceName.orEmpty()
        val addrs = lp?.linkAddresses?.mapNotNull { it.address }.orEmpty()
        val lanIp = addrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
            ?: addrs.firstOrNull { !it.isLoopbackAddress }?.hostAddress.orEmpty()
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.hasGateway() }?.gateway?.hostAddress.orEmpty()
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress?.takeIf { s -> s.isNotBlank() } }.orEmpty()
        return LocalNetworkInfo(
            transportKey = transportKey,
            interfaceName = ifName,
            lanIp = lanIp,
            gateway = gateway,
            dnsServers = dns,
        )
    }

    suspend fun queryIpRiskReport(
        ip: String,
        viaProxy: Boolean,
        connectivity: ConnectivityManager?,
    ): IpRiskReport? = withContext(Dispatchers.IO) {
        val targetIp = ip.trim()
        if (!isIpLiteral(targetIp)) return@withContext null
        val useProxy = viaProxy && isVpnActive(connectivity)
        val physical = if (!useProxy) findPhysicalNetwork(connectivity) else null
        val client = buildClient(
            viaProxy = useProxy,
            physicalNetwork = physical,
            timeoutSeconds = 7,
            connectivity = connectivity,
        )
        coroutineScope {
            val scamDeferred = async {
                executeGet(client, "https://scamalytics.com/ip/$targetIp")?.let { html ->
                    parseScamalyticsHtml(targetIp, html)
                }
            }
            val ipPureDeferred = async {
                executeGet(client, "https://my.ippure.com/v1/info?ip=$targetIp")?.let { body ->
                    parseIpPureJson(targetIp, body)
                }
            }
            val proxyCheckDeferred = async {
                executeGet(client, "https://proxycheck.io/v2/$targetIp?vpn=1&asn=1&risk=1")?.let { body ->
                    parseProxyCheckJson(targetIp, body)
                }
            }
            fuseRiskReport(
                ip = targetIp,
                scamalytics = scamDeferred.await(),
                ipPure = ipPureDeferred.await(),
                proxyCheck = proxyCheckDeferred.await(),
            )
        }
    }

    private val COMMENT_REGEX = Regex("<!--[\\s\\S]*?-->")
    private val SCORE_REGEX = Regex("Fraud Score:\\s*(\\d+)")
    private val JSON_SCORE_REGEX = Regex("\"score\"\\s*:\\s*\"(\\d+)\"")
    private val JSON_RISK_REGEX = Regex("\"risk\"\\s*:\\s*\"([^\"]+)\"")
    private val PANEL_RISK_REGEX = Regex("class=\"panel_title[^\"]*\"[^>]*>([^<]+)<")
    private val ROW_REGEX = Regex(
        "<th\\s+class=\"title[^\"]*\"[^>]*>([\\s\\S]*?)</th>|<th>([\\s\\S]*?)</th>\\s*<td[^>]*>([\\s\\S]*?)</td>",
    )
    private val TAG_REGEX = Regex("<[^>]+>")
    private val SPACE_REGEX = Regex("\\s+")
    private val PANEL_BODY_REGEX = Regex("<div class=\"panel_body\">([\\s\\S]*?)</div>")

    private val CANONICAL_DC_PROXY = listOf("Datacenter", "Residential Proxy")
    private val CANONICAL_BLACKLISTS = listOf("Firehol", "IP2ProxyLite", "IPsum", "Spamhaus", "X4Bnet Spambot")
    private val CANONICAL_PROXY_TYPES = listOf(
        "Anonymizing VPN",
        "Tor Exit Node",
        "Server",
        "Public Proxy",
        "Web Proxy",
        "Search Engine Robot",
    )

    private fun cleanHtmlText(raw: String): String {
        var text = TAG_REGEX.replace(raw, " ")
        text = text.replace("&amp;", "&")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&rsquo;", "'")
        return SPACE_REGEX.replace(text, " ").trim()
    }

    private fun parseSeverity(text: String, score: Int): IpRiskSeverity {
        val value = text.lowercase(Locale.US)
        return when {
            value.contains("very high") -> IpRiskSeverity.VERY_HIGH
            value.contains("high") -> IpRiskSeverity.HIGH
            value.contains("medium") -> IpRiskSeverity.MEDIUM
            value.contains("low") -> IpRiskSeverity.LOW
            score >= 90 -> IpRiskSeverity.VERY_HIGH
            score >= 60 -> IpRiskSeverity.HIGH
            score >= 30 -> IpRiskSeverity.MEDIUM
            else -> IpRiskSeverity.LOW
        }
    }

    private fun formatAsn(rawAsn: String): String {
        val trimmed = rawAsn.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.startsWith("AS", ignoreCase = true) -> trimmed.uppercase(Locale.US)
            else -> "AS$trimmed"
        }
    }

    private fun buildCanonicalChecks(
        parsedChecks: Map<Pair<IpRiskGroup, String>, Boolean?>,
    ): List<IpRiskCheckItem> = buildList {
        for (key in CANONICAL_DC_PROXY) {
            add(IpRiskCheckItem(IpRiskGroup.DATACENTER, key, parsedChecks[IpRiskGroup.DATACENTER to key]))
        }
        for (key in CANONICAL_BLACKLISTS) {
            add(IpRiskCheckItem(IpRiskGroup.BLACKLIST, key, parsedChecks[IpRiskGroup.BLACKLIST to key]))
        }
        for (key in CANONICAL_PROXY_TYPES) {
            add(IpRiskCheckItem(IpRiskGroup.PROXY, key, parsedChecks[IpRiskGroup.PROXY to key]))
        }
    }

    private fun parseScamalyticsHtml(ip: String, html: String): IpRiskReport? {
        if (html.isBlank()) return null
        val body = COMMENT_REGEX.replace(html, "")
        val rawScore = SCORE_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: JSON_SCORE_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: return null
        val score = rawScore.toIntOrNull()?.coerceIn(0, 100) ?: return null
        val riskText = JSON_RISK_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: PANEL_RISK_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: ""
        val severity = parseSeverity(riskText, score)

        val info = LinkedHashMap<String, String>()
        val parsedChecks = LinkedHashMap<Pair<IpRiskGroup, String>, Boolean?>()
        var residentialProxyScore: Int? = null
        var residentialProxyProvider = ""
        var section = ""

        for (match in ROW_REGEX.findAll(body)) {
            val sectionTitle = match.groups[1]?.value
            if (sectionTitle != null) {
                section = cleanHtmlText(sectionTitle).lowercase(Locale.US)
                continue
            }
            val name = cleanHtmlText(match.groups[2]?.value.orEmpty())
            val value = cleanHtmlText(match.groups[3]?.value.orEmpty())
            if (name.isEmpty() || value.isEmpty()) continue

            val group = when {
                section == "datacenter" -> IpRiskGroup.DATACENTER
                section == "external blacklists" -> IpRiskGroup.BLACKLIST
                section == "proxies" -> IpRiskGroup.PROXY
                section == "residential proxy" && name == "Residential Proxy" -> IpRiskGroup.DATACENTER
                else -> null
            }
            if (group == null) {
                if (section == "residential proxy") {
                    if (name.equals("Score", ignoreCase = true)) {
                        value.toIntOrNull()?.let { residentialProxyScore = it.coerceIn(0, 100) }
                    } else if (name.equals("Last Proxy Provider", ignoreCase = true) && !value.equals("n/a", ignoreCase = true)) {
                        residentialProxyProvider = value
                    } else if (name.equals("Datacenter", ignoreCase = true) && parsedChecks[IpRiskGroup.DATACENTER to "Datacenter"] == null) {
                        when (value.lowercase(Locale.US)) {
                            "yes" -> parsedChecks[IpRiskGroup.DATACENTER to "Datacenter"] = true
                            "no" -> parsedChecks[IpRiskGroup.DATACENTER to "Datacenter"] = false
                        }
                    }
                    continue
                }
                if (!value.equals("n/a", ignoreCase = true) && !info.containsKey(name)) {
                    info[name] = value
                }
                continue
            }
            val hit = when (value.lowercase(Locale.US)) {
                "yes" -> true
                "no" -> false
                else -> null
            }
            parsedChecks[group to name] = hit
        }

        if (parsedChecks[IpRiskGroup.PROXY to "Server"] == true &&
            parsedChecks[IpRiskGroup.DATACENTER to "Datacenter"] == null
        ) {
            parsedChecks[IpRiskGroup.DATACENTER to "Datacenter"] = true
        }

        val countryCode = normalizeCountryCode(info["Country Code"])
        return IpRiskReport(
            ip = ip,
            score = score,
            severity = severity,
            country = info["Country Name"].orEmpty().trim().ifBlank { countryCode },
            countryCode = countryCode,
            region = info["State / Province"].orEmpty().trim(),
            city = info["City"].orEmpty().trim(),
            asn = formatAsn(info["ASN"].orEmpty()),
            isp = info["ISP Name"].orEmpty().trim(),
            org = info["Organization Name"].orEmpty().trim(),
            hostname = info["Hostname"].orEmpty().trim(),
            checks = buildCanonicalChecks(parsedChecks),
            analysisNote = PANEL_BODY_REGEX.find(body)?.groupValues?.getOrNull(1)?.let { cleanHtmlText(it) }.orEmpty(),
            scamalyticsScore = score,
            residentialProxyScore = residentialProxyScore,
            residentialProxyProvider = residentialProxyProvider,
        )
    }

    private fun parseIpPureJson(ip: String, body: String): IpPureRiskSignal? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val respIp = json.optString("ip").ifBlank { ip }
        if (respIp.isBlank()) return null
        val fraudScore = if (json.has("fraudScore") && !json.isNull("fraudScore")) json.optInt("fraudScore") else null
        val isRes = if (json.has("isResidential") && !json.isNull("isResidential")) json.optBoolean("isResidential") else null
        val isBroadcast = if (json.has("isBroadcast") && !json.isNull("isBroadcast")) json.optBoolean("isBroadcast") else null
        val asnInt = json.optInt("asn", 0)
        return IpPureRiskSignal(
            ip = respIp,
            fraudScore = fraudScore,
            isResidential = isRes,
            isBroadcast = isBroadcast,
            countryCode = json.optString("countryCode"),
            country = json.optString("country"),
            region = json.optString("region"),
            city = json.optString("city"),
            asn = if (asnInt > 0) "AS$asnInt" else "",
            org = json.optString("asOrganization"),
        )
    }

    private fun parseProxyCheckJson(ip: String, body: String): ProxyCheckSignal? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!root.optString("status").equals("ok", ignoreCase = true)) return null
        val entry = root.optJSONObject(ip) ?: return null
        val proxyStr = entry.optString("proxy")
        val isProxy = when (proxyStr.lowercase(Locale.US)) {
            "yes" -> true
            "no" -> false
            else -> null
        }
        val risk = if (entry.has("risk") && !entry.isNull("risk")) entry.optInt("risk") else null
        return ProxyCheckSignal(
            ip = ip,
            risk = risk,
            isProxy = isProxy,
            type = entry.optString("type"),
            provider = entry.optString("provider"),
            org = entry.optString("organisation"),
        )
    }

    private fun fuseRiskReport(
        ip: String,
        scamalytics: IpRiskReport?,
        ipPure: IpPureRiskSignal?,
        proxyCheck: ProxyCheckSignal?,
    ): IpRiskReport? {
        if (scamalytics == null && ipPure == null && proxyCheck == null) return null

        val scamScore = scamalytics?.scamalyticsScore ?: scamalytics?.score
        val resProxyScore = scamalytics?.residentialProxyScore
        val ipPureScore = ipPure?.fraudScore?.coerceIn(0, 100)
        val pcScore = proxyCheck?.risk?.coerceIn(0, 100)
        val pcIsProxy = proxyCheck?.isProxy == true
        val pcTypeLower = proxyCheck?.type.orEmpty().lowercase(Locale.US)

        val checkMap = LinkedHashMap<Pair<IpRiskGroup, String>, Boolean?>()
        scamalytics?.checks?.forEach { checkMap[it.group to it.key] = it.hit }

        val pcDcOrVpn = pcTypeLower == "vpn" || pcTypeLower == "hosting" || pcTypeLower == "compromised server"
        val explicitNotDc = (checkMap[IpRiskGroup.DATACENTER to "Datacenter"] == false) ||
            (pcTypeLower == "residential" && !pcIsProxy)
        val isDcOrServer = (checkMap[IpRiskGroup.DATACENTER to "Datacenter"] == true) ||
            (checkMap[IpRiskGroup.PROXY to "Server"] == true) ||
            (ipPure?.isResidential == false && !explicitNotDc) ||
            pcDcOrVpn

        if (isDcOrServer && checkMap[IpRiskGroup.DATACENTER to "Datacenter"] == null) {
            checkMap[IpRiskGroup.DATACENTER to "Datacenter"] = true
        } else if ((ipPure?.isResidential == true || pcTypeLower == "residential") &&
            checkMap[IpRiskGroup.DATACENTER to "Datacenter"] == null &&
            !pcDcOrVpn
        ) {
            checkMap[IpRiskGroup.DATACENTER to "Datacenter"] = false
        }

        if (checkMap[IpRiskGroup.PROXY to "Server"] == null && pcDcOrVpn) {
            checkMap[IpRiskGroup.PROXY to "Server"] = true
        }

        val isResProxy = (checkMap[IpRiskGroup.DATACENTER to "Residential Proxy"] == true) ||
            (resProxyScore != null && resProxyScore >= 25)
        if (isResProxy) {
            checkMap[IpRiskGroup.DATACENTER to "Residential Proxy"] = true
        }

        val blacklistHits = checkMap.entries.count { it.key.first == IpRiskGroup.BLACKLIST && it.value == true }
        val isTor = checkMap[IpRiskGroup.PROXY to "Tor Exit Node"] == true
        val isAnonVpn = checkMap[IpRiskGroup.PROXY to "Anonymizing VPN"] == true
        val isPublicOrWebProxy = (checkMap[IpRiskGroup.PROXY to "Public Proxy"] == true) ||
            (checkMap[IpRiskGroup.PROXY to "Web Proxy"] == true)
        val isBroadcast = ipPure?.isBroadcast == true

        val isCleanHomeWithResHistory = isResProxy &&
            !isDcOrServer &&
            !pcIsProxy &&
            blacklistHits == 0 &&
            (scamScore ?: 0) <= 5 &&
            (resProxyScore == null || resProxyScore < 75)

        val candidates = ArrayList<Int>(4)
        scamScore?.let { candidates.add(it) }
        ipPureScore?.let { candidates.add(it) }
        if (resProxyScore != null && resProxyScore > 0) {
            if (isCleanHomeWithResHistory) {
                candidates.add((resProxyScore * 0.42).toInt().coerceIn(15, 25))
            } else {
                candidates.add((resProxyScore * 0.68).toInt().coerceIn(30, 75))
            }
        }
        if (pcScore != null) {
            when {
                pcIsProxy && pcScore >= 60 -> {
                    val calibratedPc = if (scamScore != null && scamScore >= 15) {
                        ((scamScore * 0.45) + (pcScore * 0.55)).toInt()
                    } else {
                        minOf(pcScore, 52)
                    }
                    candidates.add(calibratedPc)
                }
                pcScore > 0 -> candidates.add(pcScore)
            }
        }

        var fused = candidates.maxOrNull() ?: 0
        if (isResProxy) fused = maxOf(fused, if (isCleanHomeWithResHistory) 15 else 35)
        if (isDcOrServer) fused = maxOf(fused, 35)
        if (isBroadcast) fused = maxOf(fused, if (fused < 15) 22 else minOf(95, fused + 8))
        if (isAnonVpn || isPublicOrWebProxy) fused = maxOf(fused, 60)
        if (blacklistHits >= 1) fused = maxOf(fused, (72 + minOf(blacklistHits - 1, 3) * 7).coerceAtMost(95))
        if (isTor) fused = maxOf(fused, 85)
        scamScore?.takeIf { it >= 70 }?.let { fused = maxOf(fused, it) }
        ipPureScore?.takeIf { it >= 70 }?.let { fused = maxOf(fused, it) }
        pcScore?.takeIf { it >= 80 }?.let { fused = maxOf(fused, it) }
        fused = fused.coerceIn(0, 100)

        val severity = parseSeverity("", fused)
        val rawCountryCode = sequenceOf(scamalytics?.countryCode, ipPure?.countryCode)
            .map { normalizeCountryCode(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val rawCountry = sequenceOf(scamalytics?.country, ipPure?.country, rawCountryCode)
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val region = sequenceOf(scamalytics?.region, ipPure?.region)
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val city = sequenceOf(scamalytics?.city, ipPure?.city)
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val asn = sequenceOf(scamalytics?.asn, ipPure?.asn?.let { formatAsn(it) })
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val isp = sequenceOf(scamalytics?.isp, proxyCheck?.provider, ipPure?.org)
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val org = sequenceOf(scamalytics?.org, proxyCheck?.org, ipPure?.org, isp)
            .map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() }.orEmpty()

        val sources = buildList {
            if (ipPure != null) add("IPPure")
            if (proxyCheck != null) add("ProxyCheck")
            if (scamalytics != null) add("Scamalytics")
        }.joinToString(" · ")

        return IpRiskReport(
            ip = ip,
            score = fused,
            severity = severity,
            country = rawCountry,
            countryCode = rawCountryCode,
            region = region,
            city = city,
            asn = asn,
            isp = isp,
            org = org,
            hostname = scamalytics?.hostname.orEmpty(),
            checks = buildCanonicalChecks(checkMap),
            analysisNote = scamalytics?.analysisNote.orEmpty(),
            source = sources.ifBlank { "Scamalytics" },
            scamalyticsScore = scamScore,
            residentialProxyScore = resProxyScore,
            residentialProxyProvider = scamalytics?.residentialProxyProvider.orEmpty(),
            ippureScore = ipPureScore,
            proxyCheckScore = pcScore,
            proxyCheckType = proxyCheck?.type.orEmpty(),
            isBroadcastIp = ipPure?.isBroadcast,
            isResidentialIp = ipPure?.isResidential,
        )
    }

}
