package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class SniProbeMode(val label: String) {
    TLS_SNI("TLS SNI"),
    HTTPS("HTTPS"),
    HTTP("HTTP"),
}

data class SniPresetPack(
    val title: String,
    val description: String,
    val domains: List<String>,
)

data class SniProbeResult(
    val domain: String,
    val mode: SniProbeMode,
    val port: Int,
    val reachable: Boolean,
    val statusLabel: String,
    val detail: String,
    val rttMs: Long?,
)

object SniZeroRatingEngine {

    val PRESET_PACKS: List<SniPresetPack> = listOf(
        SniPresetPack(
            title = "CDN & Messaging",
            description = "Cloudflare, WhatsApp, Instagram, Google, YouTube, Wikipedia",
            domains = listOf(
                "cloudflare.com",
                "1.1.1.1",
                "whatsapp.net",
                "m.facebook.com",
                "instagram.com",
                "m.youtube.com",
                "google.com",
                "fonts.googleapis.com",
                "cdn.jsdelivr.net",
                "wikipedia.org",
            ),
        ),
        SniPresetPack(
            title = "TR Operator & Portals",
            description = "Turkcell, Vodafone TR, Türk Telekom, BiP, Fizy, e-Devlet",
            domains = listOf(
                "turkcell.com.tr",
                "vodafone.com.tr",
                "turktelekom.com.tr",
                "bip.com",
                "fizy.com",
                "tvplus.com.tr",
                "giris.turkiye.gov.tr",
                "speedtest.net",
            ),
        ),
        SniPresetPack(
            title = "Cloud & Developer",
            description = "GitHub, Fastly, Akamai, AWS CloudFront, Azure Edge, unpkg",
            domains = listOf(
                "github.com",
                "unpkg.com",
                "cdnjs.cloudflare.com",
                "ajax.googleapis.com",
                "d1.awsstatic.com",
                "azureedge.net",
                "fastly.net",
                "akamai.net",
            ),
        ),
    )

    fun defaultDomainText(): String = PRESET_PACKS.first().domains.joinToString("\n")

    fun parseDomains(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        raw.split('\n', '\r', ',', ';', ' ')
            .forEach { token ->
                val clean = token.trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .substringBefore('/')
                    .substringBefore(':')
                    .trim()
                if (clean.isNotEmpty()) out.add(clean)
            }
        return out.toList()
    }

    fun scan(
        domains: List<String>,
        mode: SniProbeMode,
        port: Int,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): Flow<SniProbeResult> = channelFlow {
        val httpClient = lazy { buildHttpClient(directPhysical, connectivity) }
        val semaphore = Semaphore(6)
        val safePort = port.coerceIn(1, 65535)

        coroutineScope {
            domains.map { domain ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val res = when (mode) {
                            SniProbeMode.TLS_SNI -> probeTlsSni(domain, safePort, directPhysical, connectivity)
                            SniProbeMode.HTTPS -> probeHttp(domain, safePort, useHttps = true, httpClient.value)
                            SniProbeMode.HTTP -> probeHttp(domain, safePort, useHttps = false, httpClient.value)
                        }
                        send(res)
                    }
                }
            }.awaitAll()
        }
    }.flowOn(Dispatchers.IO)

    fun formatReachableReport(mode: SniProbeMode, port: Int, results: List<SniProbeResult>): String = buildString {
        val reachable = results.filter { it.reachable }.sortedBy { it.rttMs ?: Long.MAX_VALUE }
        appendLine("SNI / Zero-Rating Scan [${mode.label}:$port] (${reachable.size}/${results.size} reachable)")
        reachable.forEach { r ->
            appendLine("${r.domain} -> ${r.statusLabel} (${r.rttMs ?: 0} ms) ${r.detail}".trim())
        }
    }.trimEnd()

    private fun buildHttpClient(directPhysical: Boolean, connectivity: ConnectivityManager?): OkHttpClient {
        val useProxy = !directPhysical && DataStore.serviceState.connected
        val baseClient = newHttpClient(viaProxy = useProxy, timeoutSeconds = 5)
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        if (!directPhysical) return baseClient
        val net = IpLookupEngine.findPhysicalNetwork(connectivity) ?: return baseClient
        return baseClient.newBuilder()
            .socketFactory(net.socketFactory)
            .dns(
                Dns { host ->
                    val addrs = runCatching { net.getAllByName(host).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("DNS failed for $host")
                },
            )
            .build()
    }

    private suspend fun probeTlsSni(
        domain: String,
        port: Int,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): SniProbeResult {
        val startNs = System.nanoTime()
        return try {
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val resolved = physicalNet?.getAllByName(domain)?.firstOrNull() ?: InetAddress.getByName(domain)
            val rawSocket = physicalNet?.socketFactory?.createSocket() ?: Socket()
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslRef = AtomicReference<SSLSocket?>(null)
            try {
                withImmediateCancel(
                    onCancel = {
                        runCatching { sslRef.get()?.close() }
                        runCatching { rawSocket.close() }
                    },
                ) {
                    rawSocket.connect(InetSocketAddress(resolved, port), 4_500)
                    rawSocket.soTimeout = 4_500
                    val wrapped = sslFactory.createSocket(rawSocket, domain, port, true) as SSLSocket
                    sslRef.set(wrapped)
                    if (!IpLookupEngine.isIpLiteral(domain)) {
                        val params = wrapped.sslParameters
                        params.serverNames = listOf(SNIHostName(domain))
                        wrapped.sslParameters = params
                    }
                    wrapped.soTimeout = 4_500
                    wrapped.startHandshake()
                    val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                    val proto = wrapped.session?.protocol.orEmpty().ifBlank { "TLS" }
                    SniProbeResult(
                        domain = domain,
                        mode = SniProbeMode.TLS_SNI,
                        port = port,
                        reachable = true,
                        statusLabel = "TLS OK",
                        detail = "$proto · ${resolved.hostAddress}",
                        rttMs = rtt,
                    )
                }
            } finally {
                runCatching { sslRef.get()?.close() }
                runCatching { rawSocket.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val msg = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
            val label = if (msg.contains("timed out", ignoreCase = true)) "TIMEOUT" else "BLOCKED"
            SniProbeResult(
                domain = domain,
                mode = SniProbeMode.TLS_SNI,
                port = port,
                reachable = false,
                statusLabel = label,
                detail = msg.take(60),
                rttMs = null,
            )
        }
    }

    private suspend fun probeHttp(
        domain: String,
        port: Int,
        useHttps: Boolean,
        client: OkHttpClient,
    ): SniProbeResult {
        val scheme = if (useHttps) "https" else "http"
        val defaultPort = if (useHttps) 443 else 80
        val url = if (port == defaultPort) "$scheme://$domain/" else "$scheme://$domain:$port/"
        val mode = if (useHttps) SniProbeMode.HTTPS else SniProbeMode.HTTP
        val startNs = System.nanoTime()
        return try {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", appUserAgent())
                .build()
            client.newCall(req).executeCancellable { resp ->
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                val location = resp.header("Location")?.let { " -> $it" }.orEmpty()
                SniProbeResult(
                    domain = domain,
                    mode = mode,
                    port = port,
                    reachable = true,
                    statusLabel = "HTTP ${resp.code}",
                    detail = "${resp.protocol}$location".take(72),
                    rttMs = rtt,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val msg = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
            val label = if (msg.contains("timed out", ignoreCase = true)) "TIMEOUT" else "BLOCKED"
            SniProbeResult(
                domain = domain,
                mode = mode,
                port = port,
                reachable = false,
                statusLabel = label,
                detail = msg.take(60),
                rttMs = null,
            )
        }
    }
}
