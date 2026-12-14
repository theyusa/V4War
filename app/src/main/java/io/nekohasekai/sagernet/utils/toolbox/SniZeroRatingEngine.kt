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
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class SniHttpMethod(val label: String) {
    GET("GET"),
    HEAD("HEAD"),
}

data class SniIpInfo(
    val hostname: String,
    val ipv4: List<String>,
    val ipv6: List<String>,
    val rttMs: Long,
    val error: String = "",
)

data class SniTlsInfo(
    val sniHost: String,
    val port: Int,
    val protocol: String,
    val cipher: String,
    val peer: String,
    val subject: String,
    val issuer: String,
    val validFrom: String,
    val expires: String,
    val daysLeft: Long?,
    val signatureAlg: String,
    val publicKeyInfo: String,
    val serialHex: String,
    val chainCount: Int,
    val sanList: List<String>,
    val rttMs: Long,
    val error: String = "",
)

data class SniHttpInfo(
    val requestUrl: String,
    val routeLabel: String,
    val statusLine: String,
    val statusCode: Int,
    val serverHeader: String,
    val contentType: String,
    val headers: List<Pair<String, String>>,
    val extractedHosts: List<String>,
    val rttMs: Long,
    val error: String = "",
)

data class SniCdnEntry(
    val provider: String,
    val hostname: String,
    val source: String,
    val ips: List<String>,
)

data class SniCdnInfo(
    val primaryProvider: String,
    val providers: List<String>,
    val entries: List<SniCdnEntry>,
    val rttMs: Long,
    val error: String = "",
)

data class SniCtInfo(
    val domain: String,
    val certCount: Int,
    val hostnames: List<String>,
    val rttMs: Long,
    val error: String = "",
)

data class SniInspectionReport(
    val host: String,
    val port: Int,
    val ipInfo: SniIpInfo? = null,
    val tlsInfo: SniTlsInfo? = null,
    val httpInfo: SniHttpInfo? = null,
    val cdnInfo: SniCdnInfo? = null,
    val ctInfo: SniCtInfo? = null,
)

object SniZeroRatingEngine {

    private val HOST_LINK_REGEX = Regex("""(?i)(?:https?://)([a-z0-9.-]+\.[a-z]{2,})""")

    fun sanitizeHost(raw: String): String = raw.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .substringBefore(':')
        .trim()

    fun inspect(
        rawHost: String,
        port: Int,
        method: SniHttpMethod,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): Flow<SniInspectionReport> = channelFlow {
        val host = sanitizeHost(rawHost).ifEmpty { "chatgpt.com" }
        val safePort = port.coerceIn(1, 65535)
        var state = SniInspectionReport(host = host, port = safePort)
        send(state)

        val httpClient = buildHttpClient(directPhysical, connectivity)

        coroutineScope {
            val ipJob = async(Dispatchers.IO) {
                resolveIpInfo(host, directPhysical, connectivity)
            }
            val tlsJob = async(Dispatchers.IO) {
                probeTlsSni(host, safePort, directPhysical, connectivity)
            }
            val httpJob = async(Dispatchers.IO) {
                probeHttp(host, safePort, method, directPhysical, httpClient)
            }
            val ctJob = async(Dispatchers.IO) {
                queryCertificateTransparency(host, httpClient)
            }

            val ipInfo = ipJob.await()
            state = state.copy(ipInfo = ipInfo)
            send(state)

            val tlsInfo = tlsJob.await()
            state = state.copy(tlsInfo = tlsInfo)
            send(state)

            val httpInfo = httpJob.await()
            state = state.copy(httpInfo = httpInfo)
            send(state)

            val cdnInfo = analyzeCdn(host, httpInfo, ipInfo, directPhysical, connectivity)
            state = state.copy(cdnInfo = cdnInfo)
            send(state)

            val ctInfo = ctJob.await()
            state = state.copy(ctInfo = ctInfo)
            send(state)
        }
    }.flowOn(Dispatchers.IO)

    private fun buildHttpClient(directPhysical: Boolean, connectivity: ConnectivityManager?): OkHttpClient {
        val useProxy = !directPhysical && DataStore.serviceState.connected
        val baseClient = newHttpClient(viaProxy = useProxy, timeoutSeconds = 8)
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        if (!directPhysical) return baseClient
        val net = IpLookupEngine.findPhysicalNetwork(connectivity) ?: return baseClient
        return baseClient.newBuilder()
            .socketFactory(net.socketFactory)
            .dns(
                Dns { h ->
                    val addrs = runCatching { net.getAllByName(h).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("DNS failed for $h")
                },
            )
            .build()
    }

    private suspend fun resolveIpInfo(
        host: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): SniIpInfo {
        val startNs = System.nanoTime()
        return try {
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val addrs = (physicalNet?.getAllByName(host) ?: InetAddress.getAllByName(host)).toList()
            val v4 = addrs.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.distinct()
            val v6 = addrs.filterIsInstance<Inet6Address>().mapNotNull { it.hostAddress }.distinct()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            SniIpInfo(hostname = host, ipv4 = v4, ipv6 = v6, rttMs = rtt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            SniIpInfo(hostname = host, ipv4 = emptyList(), ipv6 = emptyList(), rttMs = rtt, error = e.message ?: "DNS failed")
        }
    }

    private suspend fun probeTlsSni(
        host: String,
        port: Int,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): SniTlsInfo {
        val startNs = System.nanoTime()
        return try {
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val resolved = physicalNet?.getAllByName(host)?.firstOrNull() ?: InetAddress.getByName(host)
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
                    rawSocket.connect(InetSocketAddress(resolved, port), 5_000)
                    rawSocket.soTimeout = 5_000
                    val wrapped = sslFactory.createSocket(rawSocket, host, port, true) as SSLSocket
                    sslRef.set(wrapped)
                    if (!IpLookupEngine.isIpLiteral(host)) {
                        val params = wrapped.sslParameters
                        params.serverNames = listOf(SNIHostName(host))
                        wrapped.sslParameters = params
                    }
                    wrapped.soTimeout = 5_000
                    wrapped.startHandshake()
                    val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                    val session = wrapped.session
                    val certs = session.peerCertificates.orEmpty().filterIsInstance<X509Certificate>()
                    val leaf = certs.firstOrNull()
                    val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val validFrom = leaf?.notBefore?.let { dateFmt.format(it) } ?: "-"
                    val expiresDate = leaf?.notAfter
                    val daysLeft = expiresDate?.let {
                        TimeUnit.MILLISECONDS.toDays(it.time - System.currentTimeMillis())
                    }
                    val expiresStr = if (expiresDate != null && daysLeft != null) {
                        "${dateFmt.format(expiresDate)} ($daysLeft days left)"
                    } else {
                        "-"
                    }
                    val subject = extractDnField(leaf?.subjectX500Principal?.name.orEmpty(), "CN")
                        .ifBlank { leaf?.subjectX500Principal?.name.orEmpty().ifBlank { "-" } }
                    val issuer = extractDnField(leaf?.issuerX500Principal?.name.orEmpty(), "O")
                        .ifBlank { extractDnField(leaf?.issuerX500Principal?.name.orEmpty(), "CN") }
                        .ifBlank { "-" }
                    val pubKey = when (val pk = leaf?.publicKey) {
                        is ECPublicKey -> "EC ${pk.params?.curve?.field?.fieldSize ?: 256} bit"
                        is RSAPublicKey -> "RSA ${pk.modulus.bitLength()} bit"
                        else -> pk?.algorithm ?: "-"
                    }
                    val serial = leaf?.serialNumber?.toString(16)?.uppercase(Locale.US) ?: "-"
                    val sanList = runCatching {
                        leaf?.subjectAlternativeNames.orEmpty().mapNotNull { item ->
                            item.getOrNull(1)?.toString()
                        }
                    }.getOrDefault(emptyList())

                    SniTlsInfo(
                        sniHost = host,
                        port = port,
                        protocol = session.protocol ?: "TLS",
                        cipher = session.cipherSuite ?: "-",
                        peer = "$host:$port",
                        subject = subject,
                        issuer = issuer,
                        validFrom = validFrom,
                        expires = expiresStr,
                        daysLeft = daysLeft,
                        signatureAlg = leaf?.sigAlgName ?: "-",
                        publicKeyInfo = pubKey,
                        serialHex = serial,
                        chainCount = certs.size,
                        sanList = sanList,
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
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            SniTlsInfo(
                sniHost = host,
                port = port,
                protocol = "-",
                cipher = "-",
                peer = "$host:$port",
                subject = "-",
                issuer = "-",
                validFrom = "-",
                expires = "-",
                daysLeft = null,
                signatureAlg = "-",
                publicKeyInfo = "-",
                serialHex = "-",
                chainCount = 0,
                sanList = emptyList(),
                rttMs = rtt,
                error = e.message ?: "TLS handshake failed",
            )
        }
    }

    private suspend fun probeHttp(
        host: String,
        port: Int,
        method: SniHttpMethod,
        directPhysical: Boolean,
        client: OkHttpClient,
    ): SniHttpInfo {
        val useHttps = port != 80
        val scheme = if (useHttps) "https" else "http"
        val defaultPort = if (useHttps) 443 else 80
        val url = if (port == defaultPort) "$scheme://$host/" else "$scheme://$host:$port/"
        val routeLabel = if (directPhysical || !DataStore.serviceState.connected) "Direct" else "Proxy"
        val requestLabel = "${method.label} $url"
        val startNs = System.nanoTime()
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", appUserAgent())
            val req = if (method == SniHttpMethod.HEAD) builder.head().build() else builder.get().build()
            client.newCall(req).executeCancellable { resp ->
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                val protoLabel = resp.protocol.toString().uppercase(Locale.US)
                val statusText = resp.message.ifBlank { "" }
                val statusLine = "$protoLabel ${resp.code} $statusText".trim()
                val headerList = resp.headers.names().take(20).map { name ->
                    name to (resp.header(name) ?: "")
                }
                val bodyPreview = if (method == SniHttpMethod.GET) {
                    runCatching { resp.peekBody(64 * 1024L).string() }.getOrDefault("")
                } else {
                    ""
                }
                val extractedHosts = if (bodyPreview.isNotEmpty()) {
                    HOST_LINK_REGEX.findAll(bodyPreview)
                        .map { it.groupValues[1].lowercase(Locale.US) }
                        .filter { it != host.lowercase(Locale.US) && !it.endsWith(".w3.org") }
                        .distinct()
                        .take(6)
                        .toList()
                } else {
                    emptyList()
                }
                SniHttpInfo(
                    requestUrl = requestLabel,
                    routeLabel = routeLabel,
                    statusLine = statusLine,
                    statusCode = resp.code,
                    serverHeader = resp.header("Server").orEmpty(),
                    contentType = resp.header("Content-Type").orEmpty().substringBefore(';').trim(),
                    headers = headerList,
                    extractedHosts = extractedHosts,
                    rttMs = rtt,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            SniHttpInfo(
                requestUrl = requestLabel,
                routeLabel = routeLabel,
                statusLine = "ERR",
                statusCode = 0,
                serverHeader = "",
                contentType = "",
                headers = emptyList(),
                extractedHosts = emptyList(),
                rttMs = rtt,
                error = e.message ?: "HTTP failed",
            )
        }
    }

    private suspend fun analyzeCdn(
        primaryHost: String,
        httpInfo: SniHttpInfo,
        ipInfo: SniIpInfo,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): SniCdnInfo {
        val startNs = System.nanoTime()
        val entries = mutableListOf<SniCdnEntry>()
        val primaryCdn = detectCdnFromHeaders(httpInfo.headers, httpInfo.serverHeader)
            ?: detectCdnFromIp(ipInfo.ipv4)
            ?: "Direct / Origin"
        val primaryIps = (ipInfo.ipv4 + ipInfo.ipv6).take(3)
        entries.add(SniCdnEntry(primaryCdn, primaryHost, "Server", primaryIps))

        if (httpInfo.extractedHosts.isNotEmpty()) {
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val subEntries = coroutineScope {
                httpInfo.extractedHosts.map { subHost ->
                    async(Dispatchers.IO) {
                        val ips = runCatching {
                            (physicalNet?.getAllByName(subHost) ?: InetAddress.getAllByName(subHost))
                                .mapNotNull { it.hostAddress }
                                .distinct()
                                .take(2)
                        }.getOrDefault(emptyList())
                        val cdn = detectCdnFromHost(subHost) ?: detectCdnFromIp(ips) ?: "Origin"
                        SniCdnEntry(cdn, subHost, "DNS", ips)
                    }
                }.awaitAll()
            }
            entries.addAll(subEntries)
        }

        val providers = entries.map { it.provider }.distinct()
        val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
        return SniCdnInfo(
            primaryProvider = primaryCdn,
            providers = providers,
            entries = entries,
            rttMs = rtt,
        )
    }

    private suspend fun queryCertificateTransparency(
        host: String,
        client: OkHttpClient,
    ): SniCtInfo {
        val startNs = System.nanoTime()
        val baseDomain = host.split('.').takeLast(2).joinToString(".").ifBlank { host }
        return try {
            val req = Request.Builder()
                .url("https://crt.sh/?q=$baseDomain&deduplicate=Y&output=json")
                .header("Accept", "application/json")
                .header("User-Agent", appUserAgent())
                .build()
            val ctClient = client.newBuilder()
                .callTimeout(18, TimeUnit.SECONDS)
                .readTimeout(18, TimeUnit.SECONDS)
                .build()
            ctClient.newCall(req).executeCancellable { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                val arr = JSONArray(raw)
                val hosts = LinkedHashSet<String>()
                for (i in 0 until minOf(arr.length(), 150)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val nameValue = obj.optString("name_value")
                    nameValue.split('\n').forEach { line ->
                        val cleaned = line.trim().removePrefix("*.").lowercase(Locale.US)
                        if (cleaned.isNotEmpty() && !cleaned.contains('*')) {
                            hosts.add(cleaned)
                        }
                    }
                }
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                SniCtInfo(
                    domain = baseDomain,
                    certCount = arr.length(),
                    hostnames = hosts.sorted().take(30),
                    rttMs = rtt,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            SniCtInfo(
                domain = baseDomain,
                certCount = 0,
                hostnames = emptyList(),
                rttMs = rtt,
                error = e.message ?: "CT lookup unavailable",
            )
        }
    }

    private fun extractDnField(dn: String, key: String): String {
        val prefix = "$key="
        return dn.split(',')
            .map { it.trim() }
            .firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim()
            .orEmpty()
    }

    private fun detectCdnFromHeaders(headers: List<Pair<String, String>>, server: String): String? {
        val lowerServer = server.lowercase(Locale.US)
        val keys = headers.map { it.first.lowercase(Locale.US) }
        val values = headers.joinToString(" ") { it.second.lowercase(Locale.US) }
        return when {
            "cloudflare" in lowerServer || "cf-ray" in keys -> "Cloudflare"
            "cloudfront" in values || "x-amz-cf-id" in keys -> "CloudFront"
            "vercel" in lowerServer || "x-vercel-id" in keys -> "Vercel"
            "fastly" in values || "x-fastly-request-id" in keys -> "Fastly"
            "akamai" in values || "x-akamai-transformed" in keys -> "Akamai"
            "gws" in lowerServer || "sffe" in lowerServer || "esf" in lowerServer -> "Google"
            else -> null
        }
    }

    private fun detectCdnFromHost(host: String): String? {
        val h = host.lowercase(Locale.US)
        return when {
            "google" in h || "gstatic" in h || "googleapis" in h -> "Google"
            "cloudflare" in h -> "Cloudflare"
            "cloudfront" in h || "aws" in h -> "CloudFront"
            "vercel" in h -> "Vercel"
            "fastly" in h -> "Fastly"
            "akamai" in h -> "Akamai"
            else -> null
        }
    }

    private fun detectCdnFromIp(ips: List<String>): String? {
        val first = ips.firstOrNull() ?: return null
        return when {
            first.startsWith("104.16.") || first.startsWith("104.18.") || first.startsWith("172.64.") || first.startsWith("172.67.") -> "Cloudflare"
            first.startsWith("142.250.") || first.startsWith("142.251.") || first.startsWith("172.217.") -> "Google"
            first.startsWith("13.224.") || first.startsWith("13.227.") || first.startsWith("54.230.") -> "CloudFront"
            else -> null
        }
    }
}
