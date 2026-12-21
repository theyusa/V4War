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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
    val source: String = "crt.sh",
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

    private val hostLink = Regex("""(?i)(?:https?:)?//([a-z0-9.-]+\.[a-z]{2,})(?=[:/?#\s"'<>]|$)""")

    internal fun pageHosts(host: String, body: String, headers: List<Pair<String, String>>): List<String> {
        val links = headers.filter { it.first.equals("Link", true) }.joinToString(" ") { it.second }
        return hostLink.findAll(links + "\n" + body.replace("\\/", "/"))
            .map { it.groupValues[1].lowercase(Locale.US) }
            .filter { !it.equals(host, true) && !it.endsWith(".w3.org") }
            .distinct().take(6).toList()
    }

    internal fun targetUrl(raw: String, port: Int): HttpUrl? {
        val input = raw.trim()
        if (input.isBlank() || input.any { it.isWhitespace() } || '\\' in input) return null
        val explicit = "://" in input
        val scheme = if (port == 80) "http" else "https"
        val url = (if (explicit) input else "$scheme://$input").toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val authority = input.substringAfter("://").takeWhile { it !in "/?#" }
        val hasPort = ':' in authority.substringAfterLast(']')
        return url.newBuilder().apply {
            if (!explicit && !hasPort) port(port)
        }.fragment(null).build()
    }

    internal fun requestHeaders(raw: String): Headers {
        val builder = Headers.Builder()
        raw.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val name = line.substringBefore(':').trim()
            require(':' in line && name.matches(Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")))
            require(name.lowercase(Locale.US) !in setOf("host", "content-length", "transfer-encoding", "connection", "proxy-authorization", "upgrade"))
            builder.add(name, line.substringAfter(':').trim())
        }
        return builder.build()
    }

    fun inspect(
        url: HttpUrl,
        headers: Headers,
        method: SniHttpMethod,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
        useCertSpotter: Boolean = false,
    ): Flow<SniInspectionReport> = channelFlow {
        val host = url.host
        val safePort = url.port
        var state = SniInspectionReport(host = host, port = safePort)
        send(state)

        val httpClient = buildHttpClient(directPhysical, connectivity)

        coroutineScope {
            val ipJob = async(Dispatchers.IO) {
                resolveIpInfo(host, directPhysical, connectivity)
            }
            val tlsJob = async(Dispatchers.IO) {
                if (url.isHttps) probeTlsSni(host, safePort, directPhysical, connectivity) else null
            }
            val httpJob = async(Dispatchers.IO) {
                probeHttp(url, headers, method, directPhysical, httpClient)
            }
            val ctJob = async(Dispatchers.IO) {
                queryCertificateTransparency(host, httpClient, useCertSpotter)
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

    internal fun buildHttpClient(directPhysical: Boolean, connectivity: ConnectivityManager?): OkHttpClient {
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
        url: HttpUrl,
        headers: Headers,
        method: SniHttpMethod,
        directPhysical: Boolean,
        client: OkHttpClient,
    ): SniHttpInfo {
        val routeLabel = if (directPhysical || !DataStore.serviceState.connected) "Direct" else "Proxy"
        val requestLabel = "${method.label} " + url.newBuilder().query(null).build()
        val startNs = System.nanoTime()
        return try {
            val builder = Request.Builder()
                .url(url)
                .headers(headers)
                .apply { if (headers["User-Agent"] == null) header("User-Agent", appUserAgent()) }
            val req = if (method == SniHttpMethod.HEAD) builder.head().build() else builder.get().build()
            client.newCall(req).executeCancellable { resp ->
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                val protoLabel = resp.protocol.toString().uppercase(Locale.US)
                val statusText = resp.message.ifBlank { "" }
                val statusLine = "$protoLabel ${resp.code} $statusText".trim()
                val headerList = resp.headers.toList()
                val bodyPreview = if (method == SniHttpMethod.GET) {
                    runCatching { resp.peekBody(256 * 1024L).string() }.getOrDefault("")
                } else {
                    ""
                }
                val extractedHosts = pageHosts(url.host, bodyPreview, headerList)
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
        val headerCdn = detectCdnFromHeaders(httpInfo.headers, httpInfo.serverHeader)
        val primaryCdn = headerCdn
            ?: detectCdnFromIp(ipInfo.ipv4)
            ?: "Direct / Origin"
        val primaryIps = (ipInfo.ipv4 + ipInfo.ipv6).take(3)
        entries.add(SniCdnEntry(primaryCdn, primaryHost, if (headerCdn != null) "Server" else "DNS", primaryIps))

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
            error = if (primaryIps.isEmpty()) httpInfo.error else "",
        )
    }

    internal fun certificateDomain(host: String): String? = runCatching {
        HttpUrl.Builder().scheme("https").host(host.trimEnd('.')).build().topPrivateDomain()
    }.getOrNull()

    internal fun parseCertificates(domain: String, records: JSONArray, rtt: Long, useCertSpotter: Boolean = false): SniCtInfo {
        val names = sortedSetOf<String>()
        for (i in 0 until records.length()) {
            val record = records.getJSONObject(i)
            val values = if (useCertSpotter) {
                val dnsNames = record.getJSONArray("dns_names")
                (0 until dnsNames.length()).asSequence().map { dnsNames.getString(it) }
            } else record.getString("name_value").lineSequence()
            values.forEach { line ->
                val name = line.trim().removePrefix("*.").lowercase(Locale.US)
                if ('*' !in name && (name == domain || name.endsWith(".$domain"))) {
                    names.add(name)
                }
            }
        }
        return SniCtInfo(domain, records.length(), names.take(30), rtt)
    }

    private suspend fun queryCertificateTransparency(
        host: String,
        client: OkHttpClient,
        useCertSpotter: Boolean,
    ): SniCtInfo {
        val startNs = System.nanoTime()
        val source = if (useCertSpotter) "Cert Spotter" else "crt.sh"
        val baseDomain = certificateDomain(host)
            ?: return SniCtInfo(host, 0, emptyList(), 0, "CT requires a public domain", source)
        return try {
            val url = if (useCertSpotter) {
                "https://api.certspotter.com/v1/issuances?domain=$baseDomain&expand=dns_names"
            } else {
                "https://crt.sh/?q=$baseDomain&exclude=expired&deduplicate=Y&output=json"
            }
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", appUserAgent())
                .build()
            val ctClient = client.newBuilder()
                .callTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            suspend fun fetch(retryGatewayError: Boolean): SniCtInfo? = ctClient.newCall(req).executeCancellable { resp ->
                if (retryGatewayError && resp.code in 502..504) return@executeCancellable null
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val limit = 4L * 1024 * 1024
                val body = resp.peekBody(limit + 1)
                if (body.contentLength() > limit) error("CT response too large")
                val arr = JSONArray(body.string())
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                parseCertificates(baseDomain, arr, rtt, useCertSpotter).copy(source = source)
            }
            fetch(true) ?: run {
                delay(1000)
                checkNotNull(fetch(false))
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
                source = source,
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
