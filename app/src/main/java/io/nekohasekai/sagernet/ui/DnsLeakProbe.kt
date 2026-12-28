package io.nekohasekai.sagernet.ui

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Patterns
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

internal class DnsLeakProbe(private val manager: ConnectivityManager) {
    data class Exit(val ip: String, val note: String)
    data class Sample(val domain: String, val ip: String?) {
        val intercepted = ip?.startsWith("198.18.") == true || ip?.startsWith("198.19.") == true
    }

    private val initialNetwork = manager.activeNetwork
    private val vpn = IpLookupEngine.findVpnNetwork(manager)
    private val network = vpn ?: initialNetwork
    val connected = vpn != null
    val link = network?.let(manager::getLinkProperties)
    val privateDns = Build.VERSION.SDK_INT >= 28 && link?.isPrivateDnsActive == true

    @Suppress("DEPRECATION")
    val physical = manager.allNetworks.filter {
        manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false
    }.flatMap { manager.getLinkProperties(it)?.dnsServers.orEmpty() }.toSet()

    fun changed() = manager.activeNetwork != initialNetwork || IpLookupEngine.findVpnNetwork(manager) != vpn

    private val client = newHttpClient(viaProxy = false, timeoutSeconds = 8)
        .newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    private fun read(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", appUserAgent()).build()
        return runCatching {
            client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull()
    }

    private fun exit(ip: String?, note: String): Exit? =
        ip?.takeIf { Patterns.IP_ADDRESS.matcher(it).matches() }?.let { Exit(it, note) }

    fun egress(): Exit? {
        val fields = read("https://1.1.1.1/cdn-cgi/trace").orEmpty().lineSequence()
            .associate { it.substringBefore('=') to it.substringAfter('=').trim() }
        val warp = fields["warp"]?.takeUnless { it == "off" }?.let { "WARP: $it" }
        return exit(fields["ip"], listOfNotNull(fields["loc"], warp).joinToString(" · "))
            ?: exit(read("https://api.ipify.org")?.trim(), "")
    }

    fun resolver(): Exit? {
        val body = read("https://edns.ip-api.com/json") ?: return null
        val dns = runCatching { JSONObject(body).optJSONObject("dns") }.getOrNull() ?: return null
        return exit(dns.optString("ip"), dns.optString("geo"))
    }

    fun samples() = listOf("www.google.com", "cloudflare.com", "wikipedia.org").map { domain ->
        val addresses = runCatching { InetAddress.getAllByName(domain).toList() }.getOrDefault(emptyList())
        val address = addresses.firstOrNull { it is java.net.Inet4Address } ?: addresses.firstOrNull()
        Sample(domain, address?.hostAddress)
    }
}
