package io.nekohasekai.sagernet.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

internal data class HomeDnsProbe(
    val isVpnConnected: Boolean,
    val activeIface: String,
    val physicalDns: List<String>,
    val fakeIpDetected: Boolean,
    val sampleIp: String?,
    val resolverIp: String?,
    val resolverGeo: String?,
)

internal suspend fun probeHomeDns(appCtx: Context): HomeDnsProbe = withContext(Dispatchers.IO) {
    val cm = appCtx.getSystemService(ConnectivityManager::class.java)
    val activeNet = cm?.activeNetwork
    val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
    val link = activeNet?.let { cm.getLinkProperties(it) }
    val isVpnConnected = DataStore.serviceState.connected &&
        (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
            link?.interfaceName?.startsWith("tun") == true)
    val activeIface = link?.interfaceName ?: "—"

    val physicalDns = mutableListOf<String>()
    @Suppress("DEPRECATION")
    cm?.allNetworks?.forEach { net ->
        val c = cm.getNetworkCapabilities(net)
        if (c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            cm.getLinkProperties(net)?.dnsServers?.forEach { dns ->
                val host = dns.hostAddress.orEmpty()
                if (host.isNotBlank()) physicalDns.add(host)
            }
        }
    }

    val sampleIp = runCatching {
        InetAddress.getAllByName("www.google.com").firstOrNull()?.hostAddress
    }.getOrNull()
    val fakeIpDetected = sampleIp != null &&
        (sampleIp.startsWith("198.18.") || sampleIp.startsWith("198.19."))

    var resolverIp: String? = null
    var resolverGeo: String? = null
    runCatching {
        val req = Request.Builder()
            .url("https://edns.ip-api.com/json")
            .header("User-Agent", appUserAgent())
            .build()
        val client = newHttpClient(viaProxy = false, timeoutSeconds = 8)
            .newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        client.newCall(req).execute().use { resp ->
            val json = JSONObject(resp.body?.string().orEmpty())
            val dnsObj = json.optJSONObject("dns")
            if (dnsObj != null) {
                resolverIp = dnsObj.optString("ip").takeIf { it.isNotBlank() }
                resolverGeo = dnsObj.optString("geo").takeIf { it.isNotBlank() }
            }
        }
    }

    HomeDnsProbe(
        isVpnConnected,
        activeIface,
        physicalDns,
        fakeIpDetected,
        sampleIp,
        resolverIp,
        resolverGeo,
    )
}
