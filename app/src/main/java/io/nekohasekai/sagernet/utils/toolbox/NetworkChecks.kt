package io.nekohasekai.sagernet.utils.toolbox

import android.net.Network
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
    private fun web(name: String, host: String, group: ConnectivityCategory = WEB) =
        ServiceProbeSpec(host, name, group, ProbeKind.HTTP_GET, "https://$host/",
            iconRes = if (group == SOCIAL) R.drawable.ic_baseline_chat_bubble_outline_24 else R.drawable.ic_file_cloud_queue)

    private fun diagnostic(id: String, name: String, group: ConnectivityCategory, host: String = id) =
        ServiceProbeSpec(id, name, group, ProbeKind.DIAGNOSTIC, host, iconRes = when (group) {
            DNS -> R.drawable.ic_action_dns
            CDN -> R.drawable.ic_file_cloud_queue
            else -> R.drawable.ic_baseline_speed_24
        })

    // These checks belong only to the interactive screen.
    val extras = listOf(
        web("WhatsApp", "web.whatsapp.com", SOCIAL), web("WeChat", "www.wechat.com", SOCIAL),
        web("Instagram", "www.instagram.com", SOCIAL), web("Facebook", "www.facebook.com", SOCIAL),
        web("Snapchat", "www.snapchat.com", SOCIAL), web("Signal", "signal.org", SOCIAL),
        web("Binance", "www.binance.com"), web("Bing", "www.bing.com"),
        web("Yahoo", "www.yahoo.com"), web("DuckDuckGo", "duckduckgo.com"),
        web("Microsoft", "www.microsoft.com"), web("Apple", "www.apple.com"),
        web("Amazon", "www.amazon.com"), web("BBC", "www.bbc.com"), web("Google News", "news.google.com"),
        diagnostic("cf-edge", "Cloudflare", CDN, "www.cloudflare.com"),
        diagnostic("akamai", "Akamai", CDN, "www.akamai.com"),
        diagnostic("fastly", "Fastly", CDN, "www.fastly.com"),
        diagnostic("aws", "AWS CloudFront", CDN, "aws.amazon.com"),
        diagnostic("azure", "Azure Front Door", CDN, "azure.microsoft.com"),
        diagnostic("gstatic", "Google Edge", CDN, "www.gstatic.com"),
        diagnostic("system", "System DNS", DNS), diagnostic("google-dns", "Google", DNS, "8.8.8.8"),
        diagnostic("cf-dns", "Cloudflare", DNS, "1.1.1.1"), diagnostic("quad9", "Quad9", DNS, "9.9.9.9"),
        diagnostic("opendns", "OpenDNS", DNS, "208.67.222.222"),
        diagnostic("http", "HTTP", PROTOCOL, "TCP 80"), diagnostic("https", "HTTPS", PROTOCOL, "TCP 443"),
        diagnostic("udp", "UDP", PROTOCOL, "DNS 53 · NTP 123"),
        diagnostic("quic", "HTTP/3 (QUIC)", PROTOCOL, "UDP 443"),
        diagnostic("doh", "DNS-over-HTTPS", PROTOCOL, "HTTPS 443"),
        diagnostic("dot", "DNS-over-TLS", PROTOCOL, "TLS 853"),
        diagnostic("icmp", "ICMP Ping", PROTOCOL, "Echo")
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
