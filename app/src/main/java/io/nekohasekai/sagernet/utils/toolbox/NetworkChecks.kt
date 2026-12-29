package io.nekohasekai.sagernet.utils.toolbox

import android.net.Network
import androidx.annotation.DrawableRes
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityCategory.*
import io.nekohasekai.sagernet.utils.toolbox.ServiceProbeSpec.ProbeKind
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

data class ProbeSample(val target: String, val ok: Boolean, val ms: Long, val info: String,
    val suspicious: Boolean = false)

internal object NetworkChecks {
    private val sites = listOf("google.com", "www.cloudflare.com", "wikipedia.org", "github.com")
    private val permits = Semaphore(6)
    private fun web(name: String, host: String, @DrawableRes icon: Int,
                    group: ConnectivityCategory = WEB, adaptDarkTint: Boolean = false) =
        ServiceProbeSpec(host, name, group, ProbeKind.HTTP_GET, "https://$host/",
            iconRes = icon, adaptDarkTint = adaptDarkTint)

    private fun diagnostic(id: String, name: String, group: ConnectivityCategory,
                           @DrawableRes icon: Int, host: String = id) =
        ServiceProbeSpec(id, name, group, ProbeKind.DIAGNOSTIC, host, iconRes = icon)

    // These checks belong only to the interactive screen.
    val extras = listOf(
        web("WhatsApp", "web.whatsapp.com", R.drawable.ic_platform_whatsapp, SOCIAL),
        web("WeChat", "www.wechat.com", R.drawable.ic_platform_wechat, SOCIAL),
        web("Instagram", "www.instagram.com", R.drawable.ic_platform_instagram, SOCIAL),
        web("Facebook", "www.facebook.com", R.drawable.ic_platform_facebook, SOCIAL),
        web("Snapchat", "www.snapchat.com", R.drawable.ic_platform_snapchat, SOCIAL),
        web("Signal", "signal.org", R.drawable.ic_platform_signal, SOCIAL),
        web("Binance", "www.binance.com", R.drawable.ic_platform_binance),
        web("Bing", "www.bing.com", R.drawable.ic_platform_microsoftbing),
        web("Yahoo", "www.yahoo.com", R.drawable.ic_platform_yahoo),
        web("DuckDuckGo", "duckduckgo.com", R.drawable.ic_platform_duckduckgo),
        web("Microsoft", "www.microsoft.com", R.drawable.ic_platform_microsoft),
        web("Apple", "www.apple.com", R.drawable.ic_platform_apple, adaptDarkTint = true),
        web("Amazon", "www.amazon.com", R.drawable.ic_platform_amazon),
        web("BBC", "www.bbc.com", R.drawable.ic_platform_bbc),
        web("Google News", "news.google.com", R.drawable.ic_platform_googlenews),
        diagnostic("cf-edge", "Cloudflare", CDN, R.drawable.ic_platform_cloudflare, "www.cloudflare.com"),
        diagnostic("akamai", "Akamai", CDN, R.drawable.ic_platform_akamai, "www.akamai.com"),
        diagnostic("fastly", "Fastly", CDN, R.drawable.ic_platform_fastly, "www.fastly.com"),
        diagnostic("aws", "AWS CloudFront", CDN, R.drawable.ic_platform_amazonaws, "aws.amazon.com"),
        diagnostic("azure", "Azure Front Door", CDN, R.drawable.ic_platform_microsoftazure, "azure.microsoft.com"),
        diagnostic("gstatic", "Google Edge", CDN, R.drawable.ic_platform_google, "www.gstatic.com"),
        diagnostic("system", "System DNS", DNS, R.drawable.ic_platform_system_dns),
        diagnostic("google-dns", "Google", DNS, R.drawable.ic_platform_google, "8.8.8.8"),
        diagnostic("cf-dns", "Cloudflare", DNS, R.drawable.ic_platform_cloudflare, "1.1.1.1"),
        diagnostic("quad9", "Quad9", DNS, R.drawable.ic_platform_quad9, "9.9.9.9"),
        diagnostic("opendns", "OpenDNS", DNS, R.drawable.ic_platform_opendns, "208.67.222.222"),
        diagnostic("http", "HTTP", PROTOCOL, R.drawable.ic_platform_http, "TCP 80"),
        diagnostic("https", "HTTPS", PROTOCOL, R.drawable.ic_platform_https, "TCP 443"),
        diagnostic("udp", "UDP", PROTOCOL, R.drawable.ic_platform_udp, "DNS 53 · NTP 123"),
        diagnostic("quic", "HTTP/3 (QUIC)", PROTOCOL, R.drawable.ic_platform_quic, "UDP 443"),
        diagnostic("doh", "DNS-over-HTTPS", PROTOCOL, R.drawable.ic_platform_doh, "HTTPS 443"),
        diagnostic("dot", "DNS-over-TLS", PROTOCOL, R.drawable.ic_platform_dot, "TLS 853"),
        diagnostic("icmp", "ICMP Ping", PROTOCOL, R.drawable.ic_platform_icmp, "Echo"),
    )

    fun directOnly(spec: ServiceProbeSpec) = spec.category == DNS ||
        (spec.category == PROTOCOL && spec.id !in setOf("http", "https", "doh"))

    fun status(samples: List<ProbeSample>) = when (samples.count { it.ok }) {
        0 -> ConnectivityStatus.ERROR
        samples.size -> ConnectivityStatus.AVAILABLE
        else -> ConnectivityStatus.PARTIAL
    }

    private suspend fun samples(targets: List<String>, probe: suspend (String) -> String) = coroutineScope {
        targets.map { target -> async {
            permits.withPermit {
                ensureActive()
                val start = System.nanoTime()
                try {
                    val info = probe(target)
                    ProbeSample(target, true, elapsedMs(start), info)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ensureActive()
                    ProbeSample(target, false, elapsedMs(start), e.message ?: e.javaClass.simpleName,
                        suspicious = e is UnexpectedDnsAnswer)
                }
            }
        } }.awaitAll()
    }

    suspend fun check(spec: ServiceProbeSpec, base: OkHttpClient, network: Network?): ServiceProbeResult {
        val client = base.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(5, TimeUnit.SECONDS).build()
        val id = spec.id
        if (spec.category == CDN) return cdn(spec, client, network)
        fun direct(): Network {
            check(!DataStore.killSwitch) { app.getString(R.string.reach_blocked) }
            return requireNotNull(network)
        }
        val checks = when (id) {
            "http", "https" -> samples(sites) { host ->
                client.newCall(Request.Builder().url("$id://$host/").head().build())
                    .executeCancellable { "HTTP ${it.code}" }
            }
            "doh" -> samples(listOf("dns.google", "cloudflare-dns.com", "dns.quad9.net")) {
                ProtocolChecks.doh(client, it)
            }
            "dot" -> samples(listOf("dns.google", "one.one.one.one", "dns.quad9.net")) {
                ProtocolChecks.dot(direct(), it)
            }
            "icmp" -> samples(listOf("1.1.1.1", "8.8.8.8", "google.com", "www.cloudflare.com")) {
                ProtocolChecks.ping(direct(), it)
            }
            "quic" -> samples(listOf("www.google.com", "www.cloudflare.com", "www.youtube.com", "www.facebook.com", "one.one.one.one")) {
                ProtocolChecks.quic(direct(), it)
            }
            "udp" -> samples(listOf("8.8.8.8", "1.1.1.1", "time.google.com", "time.cloudflare.com")) {
                if (it.startsWith("time.")) ProtocolChecks.ntp(direct(), it)
                else ProtocolChecks.dns(direct(), it, "example.com")
            }
            else -> samples(sites + "example.com") { ProtocolChecks.dns(direct(), spec.url, it) }
        }
        return ServiceProbeResult(spec, status(checks), rttMs = checks.filter { it.ok }.map { it.ms }
            .average().toLong(), detail = "${checks.count { it.ok }}/${checks.size}", samples = checks)
    }

    private suspend fun cdn(spec: ServiceProbeSpec, client: OkHttpClient, network: Network?): ServiceProbeResult {
        val trace = WebTraceListener(network == null)
        val start = System.nanoTime()
        val result = try {
            val request = Request.Builder().url("https://${spec.url}/").head().build()
            client.newBuilder().connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
                .eventListener(trace).build().newCall(request).executeCancellable {
                ServiceProbeResult(spec, ConnectivityStatus.AVAILABLE, rttMs = elapsedMs(start), detail = "HTTP ${it.code}")
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ServiceProbeResult(spec, ConnectivityStatus.ERROR, detail = e.message.orEmpty())
        }
        val addresses = trace.addresses.take(16)
        if (network == null || addresses.isEmpty()) return result.copy(trace = trace.snapshot())
        val responses = samples(addresses.map { it.hostAddress!! }) { ip ->
            check(!DataStore.killSwitch)
            network.socketFactory.createSocket().use { socket ->
                withImmediateCancel({ socket.close() }) {
                    socket.connect(InetSocketAddress(ip, 443), 2000)
                    "TCP 443"
                }
            }
        }
        return result.copy(trace = trace.snapshot(), samples = responses,
            detail = app.getString(R.string.reach_edges, responses.count { it.ok }, responses.size))
    }
}
