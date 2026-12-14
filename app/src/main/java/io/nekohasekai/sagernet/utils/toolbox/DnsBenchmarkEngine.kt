package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.DnsPreset
import io.nekohasekai.sagernet.database.DnsProtocol
import io.nekohasekai.sagernet.database.DnsServerHistory
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class DnsBenchmarkProtocolFilter {
    ALL,
    DOH,
    DOT,
    DOQ,
    UDP_TCP,
}

enum class DnsBenchmarkSource {
    ALL,
    REMOTE,
    DIRECT,
}

enum class DnsBenchProto(val label: String) {
    DOH("DoH"),
    DOT("DoT"),
    DOQ("DoQ"),
    TCP("TCP"),
    UDP("UDP"),
}

data class DnsBenchmarkTarget(
    val address: String,
    val name: String,
    val protocol: DnsBenchProto,
    val note: String = "",
)

data class DnsBenchmarkResult(
    val target: DnsBenchmarkTarget,
    val rttMs: Double?,
    val rcodeName: String,
    val resolvedIp: String,
    val error: String = "",
) {
    val success: Boolean get() = rttMs != null && error.isBlank()
}

object DnsBenchmarkEngine {

    private val random = SecureRandom()

    fun buildTargets(
        source: DnsBenchmarkSource,
        filter: DnsBenchmarkProtocolFilter,
        customEndpoints: List<String> = emptyList(),
    ): List<DnsBenchmarkTarget> {
        val rawPresets = when (source) {
            DnsBenchmarkSource.REMOTE -> DnsServerHistory.remotePresetsWithHistory()
            DnsBenchmarkSource.DIRECT -> DnsServerHistory.directPresetsWithHistory()
            DnsBenchmarkSource.ALL -> {
                val merged = LinkedHashMap<String, DnsPreset>()
                for (p in DnsServerHistory.remotePresetsWithHistory()) {
                    merged.putIfAbsent(p.address, p)
                }
                for (p in DnsServerHistory.directPresetsWithHistory()) {
                    merged.putIfAbsent(p.address, p)
                }
                merged.values.toList()
            }
        }

        val out = LinkedHashMap<String, DnsBenchmarkTarget>()
        for (preset in rawPresets) {
            if (preset.address.isBlank() || preset.protocol == DnsProtocol.MULTI || preset.protocol == DnsProtocol.SYSTEM) {
                continue
            }
            val proto = classifyProtocol(preset.address) ?: continue
            out.putIfAbsent(
                preset.address,
                DnsBenchmarkTarget(
                    address = preset.address,
                    name = preset.name,
                    protocol = proto,
                    note = preset.note,
                ),
            )
        }

        // Ensure TCP DNS examples are also represented alongside UDP/DoH/DoT/DoQ
        if (source != DnsBenchmarkSource.DIRECT) {
            out.putIfAbsent("tcp://1.1.1.1", DnsBenchmarkTarget("tcp://1.1.1.1", "Cloudflare", DnsBenchProto.TCP, "DNS over TCP"))
            out.putIfAbsent("tcp://8.8.8.8", DnsBenchmarkTarget("tcp://8.8.8.8", "Google Public DNS", DnsBenchProto.TCP, "DNS over TCP"))
        }

        for (raw in customEndpoints) {
            val addr = raw.trim()
            if (addr.isBlank()) continue
            val proto = classifyProtocol(addr) ?: continue
            out.putIfAbsent(addr, DnsBenchmarkTarget(addr, addr, proto, "Custom"))
        }

        return out.values.filter { target ->
            when (filter) {
                DnsBenchmarkProtocolFilter.ALL -> true
                DnsBenchmarkProtocolFilter.DOH -> target.protocol == DnsBenchProto.DOH
                DnsBenchmarkProtocolFilter.DOT -> target.protocol == DnsBenchProto.DOT
                DnsBenchmarkProtocolFilter.DOQ -> target.protocol == DnsBenchProto.DOQ
                DnsBenchmarkProtocolFilter.UDP_TCP -> target.protocol == DnsBenchProto.UDP || target.protocol == DnsBenchProto.TCP
            }
        }
    }

    fun classifyProtocol(address: String): DnsBenchProto? {
        val lower = address.trim().lowercase()
        if (lower.isEmpty() || ',' in lower) return null
        if (lower.startsWith("local") || lower.startsWith("dhcp://")) return null
        return when {
            lower.startsWith("https://") || lower.startsWith("h3://") -> DnsBenchProto.DOH
            lower.startsWith("tls://") -> DnsBenchProto.DOT
            lower.startsWith("quic://") -> DnsBenchProto.DOQ
            lower.startsWith("tcp://") -> DnsBenchProto.TCP
            else -> DnsBenchProto.UDP
        }
    }

    fun benchmark(
        targets: List<DnsBenchmarkTarget>,
        domain: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): Flow<DnsBenchmarkResult> = channelFlow {
        val cleanDomain = DnsWireCodec.normalizeQueryName(domain.ifBlank { "cloudflare.com" }, DnsRecordType.A)
            .ifBlank { "cloudflare.com" }
        val dohClient = lazy { buildDohClient(directPhysical, connectivity) }
        val semaphore = Semaphore(6)

        coroutineScope {
            targets.map { target ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val res = probeTarget(target, cleanDomain, directPhysical, connectivity, dohClient)
                        send(res)
                    }
                }
            }.awaitAll()
        }
    }.flowOn(Dispatchers.IO)

    fun applyToRemoteDns(address: String) {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return
        DataStore.remoteDns = trimmed
        DnsServerHistory.rememberRemote(trimmed)
    }

    fun applyToDirectDns(address: String) {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return
        DataStore.directDns = trimmed
        DnsServerHistory.rememberDirect(trimmed)
    }

    fun formatReport(domain: String, results: List<DnsBenchmarkResult>): String = buildString {
        appendLine("DNS Benchmark -> $domain (${results.size} servers)")
        results.sortedWith(compareBy<DnsBenchmarkResult> { !it.success }.thenBy { it.rttMs ?: Double.MAX_VALUE })
            .forEachIndexed { idx, r ->
                val rtt = r.rttMs?.let { String.format(java.util.Locale.US, "%.1f ms", it) } ?: r.error.ifBlank { "ERR" }
                appendLine("${idx + 1}. [${r.target.protocol.label}] ${r.target.name} (${r.target.address}) -> $rtt")
            }
    }.trimEnd()

    private suspend fun probeTarget(
        target: DnsBenchmarkTarget,
        domain: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
        dohClient: Lazy<OkHttpClient>,
    ): DnsBenchmarkResult = when (target.protocol) {
        DnsBenchProto.DOH -> probeDoh(target, domain, dohClient.value)
        DnsBenchProto.DOT -> probeDot(target, domain, directPhysical, connectivity)
        DnsBenchProto.DOQ -> probeDoq(target, directPhysical, connectivity)
        DnsBenchProto.TCP -> probeTcp(target, domain, directPhysical, connectivity)
        DnsBenchProto.UDP -> probeUdp(target, domain, directPhysical, connectivity)
    }

    private fun buildDohClient(directPhysical: Boolean, connectivity: ConnectivityManager?): OkHttpClient {
        val useProxy = !directPhysical && DataStore.serviceState.connected
        val baseClient = newHttpClient(viaProxy = useProxy, timeoutSeconds = 5)
        if (!directPhysical) return baseClient
        val net = IpLookupEngine.findPhysicalNetwork(connectivity) ?: return baseClient
        return baseClient.newBuilder()
            .socketFactory(net.socketFactory)
            .dns(
                Dns { host ->
                    val addrs = runCatching { net.getAllByName(host).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("Unable to resolve $host")
                },
            )
            .build()
    }

    private suspend fun probeDoh(
        target: DnsBenchmarkTarget,
        domain: String,
        client: OkHttpClient,
    ): DnsBenchmarkResult {
        val url = if (target.address.startsWith("h3://", ignoreCase = true)) {
            "https://" + target.address.substringAfter("://")
        } else {
            target.address
        }
        val startNs = System.nanoTime()
        return try {
            val packet = DnsWireCodec.encodeQuery(domain, DnsRecordType.A)
            val body = packet.toRequestBody("application/dns-message".toMediaType())
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-message")
                .header("User-Agent", appUserAgent())
                .post(body)
                .build()
            client.newCall(req).executeCancellable { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val raw = resp.body?.bytes() ?: error("Empty body")
                val decoded = DnsWireCodec.decodeResponse(raw)
                val rtt = (System.nanoTime() - startNs) / 1_000_000.0
                val ip = decoded.answers.firstOrNull()?.value.orEmpty()
                DnsBenchmarkResult(target, rtt, decoded.rcodeName, ip)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            DnsBenchmarkResult(target, null, "ERR", "", e.message ?: "DoH failed")
        }
    }

    private suspend fun probeDot(
        target: DnsBenchmarkTarget,
        domain: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): DnsBenchmarkResult {
        val hostPort = target.address.substringAfter("tls://").substringBefore('/')
        val (host, port) = parseHostPort(hostPort, 853)
        val startNs = System.nanoTime()
        return try {
            val packet = DnsWireCodec.encodeQuery(domain, DnsRecordType.A)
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
                    val out = DataOutputStream(wrapped.getOutputStream())
                    val inp = DataInputStream(wrapped.getInputStream())
                    out.writeShort(packet.size)
                    out.write(packet)
                    out.flush()
                    val respLen = inp.readUnsignedShort()
                    val respBytes = ByteArray(respLen)
                    inp.readFully(respBytes)
                    val decoded = DnsWireCodec.decodeResponse(respBytes)
                    val rtt = (System.nanoTime() - startNs) / 1_000_000.0
                    val ip = decoded.answers.firstOrNull()?.value.orEmpty()
                    DnsBenchmarkResult(target, rtt, decoded.rcodeName, ip)
                }
            } finally {
                runCatching { sslRef.get()?.close() }
                runCatching { rawSocket.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            DnsBenchmarkResult(target, null, "ERR", "", e.message ?: "DoT failed")
        }
    }

    /**
     * Probes DoQ (quic://host[:port]) via RFC 9000 QUIC Version Negotiation on UDP 853.
     * Any RFC-compliant DoQ server responds immediately with a Version Negotiation packet,
     * giving an accurate UDP+QUIC round-trip measurement without external QUIC dependencies.
     */
    private suspend fun probeDoq(
        target: DnsBenchmarkTarget,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): DnsBenchmarkResult {
        val hostPort = target.address.substringAfter("quic://").substringBefore('/')
        val (host, port) = parseHostPort(hostPort, 853)
        val startNs = System.nanoTime()
        return try {
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val resolved = physicalNet?.getAllByName(host)?.firstOrNull() ?: InetAddress.getByName(host)
            val socket = DatagramSocket()
            try {
                physicalNet?.bindSocket(socket)
                socket.soTimeout = 4_000
                val dcid = ByteArray(8).also { random.nextBytes(it) }
                val scid = ByteArray(8).also { random.nextBytes(it) }
                val packet = ByteArray(1200)
                packet[0] = 0xC0.toByte() // Long Header + Fixed Bit
                // Reserved grease QUIC version 0x0a0a0a0a to elicit Version Negotiation
                packet[1] = 0x0A
                packet[2] = 0x0A
                packet[3] = 0x0A
                packet[4] = 0x0A
                packet[5] = dcid.size.toByte()
                System.arraycopy(dcid, 0, packet, 6, dcid.size)
                packet[6 + dcid.size] = scid.size.toByte()
                System.arraycopy(scid, 0, packet, 7 + dcid.size, scid.size)

                withImmediateCancel(onCancel = { runCatching { socket.close() } }) {
                    socket.send(DatagramPacket(packet, packet.size, resolved, port))
                    val recvBuf = ByteArray(1500)
                    val resp = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(resp)
                    val rtt = (System.nanoTime() - startNs) / 1_000_000.0
                    val isLongHeader = resp.length >= 7 && (recvBuf[0].toInt() and 0x80) != 0
                    if (!isLongHeader) error("Invalid QUIC response")
                    DnsBenchmarkResult(target, rtt, "QUIC", "UDP:$port")
                }
            } finally {
                runCatching { socket.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            DnsBenchmarkResult(target, null, "ERR", "", e.message ?: "DoQ failed")
        }
    }

    private suspend fun probeTcp(
        target: DnsBenchmarkTarget,
        domain: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): DnsBenchmarkResult {
        val hostPort = target.address.substringAfter("tcp://").substringBefore('/')
        val (host, port) = parseHostPort(hostPort, 53)
        val startNs = System.nanoTime()
        return try {
            val packet = DnsWireCodec.encodeQuery(domain, DnsRecordType.A)
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val resolved = physicalNet?.getAllByName(host)?.firstOrNull() ?: InetAddress.getByName(host)
            val socket = physicalNet?.socketFactory?.createSocket() ?: Socket()
            try {
                withImmediateCancel(onCancel = { runCatching { socket.close() } }) {
                    socket.connect(InetSocketAddress(resolved, port), 5_000)
                    socket.soTimeout = 5_000
                    val out = DataOutputStream(socket.getOutputStream())
                    val inp = DataInputStream(socket.getInputStream())
                    out.writeShort(packet.size)
                    out.write(packet)
                    out.flush()
                    val respLen = inp.readUnsignedShort()
                    val respBytes = ByteArray(respLen)
                    inp.readFully(respBytes)
                    val decoded = DnsWireCodec.decodeResponse(respBytes)
                    val rtt = (System.nanoTime() - startNs) / 1_000_000.0
                    val ip = decoded.answers.firstOrNull()?.value.orEmpty()
                    DnsBenchmarkResult(target, rtt, decoded.rcodeName, ip)
                }
            } finally {
                runCatching { socket.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            DnsBenchmarkResult(target, null, "ERR", "", e.message ?: "TCP DNS failed")
        }
    }

    private suspend fun probeUdp(
        target: DnsBenchmarkTarget,
        domain: String,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): DnsBenchmarkResult {
        val hostPort = target.address.removePrefix("udp://").substringBefore('/')
        val (host, port) = parseHostPort(hostPort, 53)
        val startNs = System.nanoTime()
        return try {
            val packet = DnsWireCodec.encodeQuery(domain, DnsRecordType.A)
            val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
            val resolved = physicalNet?.getAllByName(host)?.firstOrNull() ?: InetAddress.getByName(host)
            val socket = DatagramSocket()
            try {
                physicalNet?.bindSocket(socket)
                socket.soTimeout = 4_000
                withImmediateCancel(onCancel = { runCatching { socket.close() } }) {
                    socket.send(DatagramPacket(packet, packet.size, resolved, port))
                    val recvBuf = ByteArray(4096)
                    val resp = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(resp)
                    val decoded = DnsWireCodec.decodeResponse(recvBuf.copyOf(resp.length))
                    val rtt = (System.nanoTime() - startNs) / 1_000_000.0
                    val ip = decoded.answers.firstOrNull()?.value.orEmpty()
                    DnsBenchmarkResult(target, rtt, decoded.rcodeName, ip)
                }
            } finally {
                runCatching { socket.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            DnsBenchmarkResult(target, null, "ERR", "", e.message ?: "UDP DNS failed")
        }
    }

    private fun parseHostPort(raw: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx > 0) {
                val host = trimmed.substring(1, closeIdx)
                val port = trimmed.substring(closeIdx + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colonCount = trimmed.count { it == ':' }
        if (colonCount == 1) {
            val idx = trimmed.indexOf(':')
            val host = trimmed.substring(0, idx)
            val port = trimmed.substring(idx + 1).toIntOrNull() ?: defaultPort
            return host to port
        }
        return trimmed to defaultPort
    }
}
