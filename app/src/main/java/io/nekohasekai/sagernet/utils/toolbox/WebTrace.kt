package io.nekohasekai.sagernet.utils.toolbox

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Response
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.cert.X509Certificate

data class WebTrace(
    val host: String,
    val dns: Long? = null,
    val tcp: Long? = null,
    val tls: Long? = null,
    val http: Long? = null,
    val ip: String? = null,
    val code: Int? = null,
    val security: String? = null,
    val subject: String? = null,
    val issuer: String? = null,
)

// Keep the final exchange separate from earlier redirects and connection retries.
internal class WebTraceListener(private val proxied: Boolean) : EventListener() {
    private var trace = WebTrace("")
    var addresses = emptyList<InetAddress>()
        private set
    private var dnsStart = 0L
    private var tcpStart = 0L
    private var tlsStart = 0L
    private var requestStart = 0L

    fun snapshot() = trace.takeIf { it.host.isNotEmpty() }

    override fun callStart(call: Call) {
        trace = WebTrace(call.request().url.host)
        dnsStart = 0
        tcpStart = 0
        tlsStart = 0
        requestStart = 0
    }

    override fun dnsStart(call: Call, domainName: String) {
        trace = WebTrace(domainName)
        dnsStart = System.nanoTime()
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        if (!proxied) {
            addresses = inetAddressList.distinct()
            trace = trace.copy(dns = elapsed(dnsStart))
        }
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        tcpStart = System.nanoTime()
        tlsStart = 0
        if (!proxied) trace = WebTrace(trace.host, trace.dns, ip = inetSocketAddress.address?.hostAddress)
    }

    override fun secureConnectStart(call: Call) {
        if (!proxied) trace = trace.copy(tcp = elapsed(tcpStart))
        tlsStart = System.nanoTime()
    }

    override fun secureConnectEnd(call: Call, handshake: Handshake?) {
        trace = trace.copy(tls = elapsed(tlsStart))
    }

    override fun requestHeadersStart(call: Call) {
        requestStart = System.nanoTime()
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        val host = response.request.url.host
        if (host != trace.host && !proxied) trace = WebTrace(host)
        val handshake = response.handshake
        val cert = handshake?.peerCertificates?.firstOrNull() as? X509Certificate
        trace = trace.copy(host = host, http = elapsed(requestStart), code = response.code,
            security = handshake?.let { "${it.tlsVersion.javaName} · ${it.cipherSuite.javaName}" },
            subject = cleanDn(cert?.subjectX500Principal?.name),
            issuer = cleanDn(cert?.issuerX500Principal?.name))
        tcpStart = 0
    }

    private fun cleanDn(raw: String?): String? =
        raw?.replace("\\,", ",")?.replace("\\+", "+")?.replace("\\;", ";")

    private fun elapsed(start: Long) = if (start == 0L) null else elapsedMs(start)
}

internal fun elapsedMs(start: Long) = ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
