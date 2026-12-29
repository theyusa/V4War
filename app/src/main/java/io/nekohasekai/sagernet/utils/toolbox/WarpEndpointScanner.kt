package io.nekohasekai.sagernet.utils.toolbox

import android.net.Network
import io.nekohasekai.sagernet.bg.proto.CoreScanner
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.common.IpListEntry
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

enum class WarpScanMode {
    WIREGUARD,
    MASQUE,
}

data class WarpEndpointCandidate(
    val ip: String,
    val port: Int,
) {
    val endpoint: String get() = "$ip:$port"
}

data class WarpEndpointResult(
    val endpoint: String,
    val ip: String,
    val port: Int,
    val avgRttMs: Long,
    val lossPercent: Int,
    val reachable: Boolean,
    val probeMethod: String = "",
)

/**
 * Benchmarks official Cloudflare WARP edge ranges using genuine QUIC Version Negotiation UDP
 * probes (RFC 9000) to verify true UDP path reachability, packet loss, and RTT for both
 * MASQUE and WireGuard/AmneziaWG endpoints.
 */
object WarpEndpointScanner {

    val WIREGUARD_IPV4_PREFIXES: List<String> = listOf(
        "162.159.192",
        "162.159.193",
        "162.159.195",
        "188.114.96",
        "188.114.97",
        "188.114.98",
        "188.114.99",
    )

    val WIREGUARD_PORTS: List<Int> = listOf(
        2408, 500, 4500, 1701, 894, 908, 854, 880, 939, 987, 2371, 4198, 7156, 8742,
    )

    val MASQUE_ANCHOR_IPS: List<String> = listOf(
        "162.159.198.1",
        "162.159.198.2",
    )

    val MASQUE_IPV4_PREFIXES: List<String> = listOf(
        "162.159.198",
        "162.159.197",
    )

    val MASQUE_PORTS: List<Int> = listOf(443, 500, 1701, 4500, 4443, 8443, 8095)

    private const val QUIC_PROBE_PORT_FALLBACK = 443
    private const val QUIC_PROBE_SIZE = 1200

    fun generateCandidates(
        mode: WarpScanMode,
        count: Int = 48,
        random: Random = Random.Default,
    ): List<WarpEndpointCandidate> {
        if (count <= 0) return emptyList()
        val seen = LinkedHashSet<WarpEndpointCandidate>(count)
        if (mode == WarpScanMode.MASQUE) {
            for (port in MASQUE_PORTS) {
                for (ip in MASQUE_ANCHOR_IPS) {
                    if (seen.size >= count) break
                    seen.add(WarpEndpointCandidate(ip, port))
                }
                if (seen.size >= count) break
            }
            var attempts = 0
            val maxAttempts = count * 10
            while (seen.size < count && attempts < maxAttempts) {
                attempts++
                val prefix = MASQUE_IPV4_PREFIXES[random.nextInt(MASQUE_IPV4_PREFIXES.size)]
                val lastOctet = random.nextInt(1, 255)
                val port = MASQUE_PORTS[random.nextInt(MASQUE_PORTS.size)]
                seen.add(WarpEndpointCandidate("$prefix.$lastOctet", port))
            }
            return seen.toList()
        }

        var attempts = 0
        val maxAttempts = count * 8
        while (seen.size < count && attempts < maxAttempts) {
            attempts++
            val prefix = WIREGUARD_IPV4_PREFIXES[random.nextInt(WIREGUARD_IPV4_PREFIXES.size)]
            val lastOctet = random.nextInt(1, 255)
            val port = WIREGUARD_PORTS[random.nextInt(WIREGUARD_PORTS.size)]
            seen.add(WarpEndpointCandidate("$prefix.$lastOctet", port))
        }
        return seen.toList()
    }

    /**
     * Parses custom `ip:port`, bare `ip`, or IPv4 `cidr` lines (whitespace/comma/semicolon separated).
     */
    fun parseCustomCandidates(
        raw: String,
        mode: WarpScanMode,
        maxPerCidr: Int = 64,
        random: Random = Random.Default,
    ): List<WarpEndpointCandidate> {
        val defaultPort = if (mode == WarpScanMode.MASQUE) 443 else 2408
        val out = LinkedHashSet<WarpEndpointCandidate>()
        val tokens = raw.split('\n', ',', ';', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        for (token in tokens) {
            if (token.contains('/')) {
                val slash = token.indexOf('/')
                val ipPart = token.substring(0, slash).trim()
                val prefixLen = token.substring(slash + 1).trim().toIntOrNull()
                if (prefixLen == null || prefixLen !in 16..32) continue
                val base = parseIpv4Int(ipPart) ?: continue
                val hostBits = 32 - prefixLen
                val mask = if (prefixLen == 0) 0L else (0xFFFFFFFFL shl hostBits) and 0xFFFFFFFFL
                val network = base and mask
                val total = 1L shl hostBits
                val start = if (prefixLen <= 30) network + 1L else network
                val end = if (prefixLen <= 30) network + total - 2L else network + total - 1L
                val usable = (end - start + 1L).coerceAtLeast(0L)
                if (usable <= maxPerCidr) {
                    var addr = start
                    while (addr <= end) {
                        out.add(WarpEndpointCandidate(intToIpv4(addr), defaultPort))
                        addr++
                    }
                } else {
                    var added = 0
                    var attempts = 0
                    while (added < maxPerCidr && attempts < maxPerCidr * 4) {
                        attempts++
                        val offset = random.nextLong(usable)
                        if (out.add(WarpEndpointCandidate(intToIpv4(start + offset), defaultPort))) {
                            added++
                        }
                    }
                }
                continue
            }

            val colon = token.lastIndexOf(':')
            if (colon > 0 && !token.startsWith('[')) {
                val ip = token.substring(0, colon).trim()
                val port = token.substring(colon + 1).trim().toIntOrNull()
                if (parseIpv4Int(ip) != null && port != null && port in 1..65535) {
                    out.add(WarpEndpointCandidate(ip, port))
                }
            } else if (parseIpv4Int(token) != null) {
                out.add(WarpEndpointCandidate(token, defaultPort))
            }
        }
        return out.toList()
    }

    /** Parses endpoints from a saved [IpListEntry] using the same rules as [parseCustomCandidates]. */
    fun candidatesFromIpList(
        entry: IpListEntry,
        mode: WarpScanMode,
        maxPerCidr: Int = 64,
        random: Random = Random.Default,
    ): List<WarpEndpointCandidate> =
        parseCustomCandidates(entry.entries.joinToString("\n"), mode, maxPerCidr, random)

    /** Returns only candidates whose IPv4 falls inside official Cloudflare WARP / MASQUE prefixes. */
    fun filterCloudflareNodes(candidates: List<WarpEndpointCandidate>): List<WarpEndpointCandidate> {
        val allowed = WIREGUARD_IPV4_PREFIXES + MASQUE_IPV4_PREFIXES
        return candidates.filter { candidate ->
            allowed.any { prefix -> candidate.ip.startsWith("$prefix.") }
        }
    }

    fun sortResults(results: List<WarpEndpointResult>): List<WarpEndpointResult> =
        results.sortedWith(
            compareByDescending<WarpEndpointResult> { it.reachable }
                .thenBy { it.lossPercent }
                .thenBy { if (it.reachable) it.avgRttMs else Long.MAX_VALUE }
                .thenBy { it.endpoint },
        )

    /**
     * Builds a 1200-byte RFC 9000 QUIC Initial packet carrying a greased unsupported version
     * (`0x0a0a0a0a`). Cloudflare QUIC/MASQUE edges answer immediately with a stateless Version
     * Negotiation packet (`version = 0x00000000`), verifying genuine bidirectional UDP reachability.
     */
    fun buildQuicVersionNegotiationProbe(random: Random = Random.Default): ByteArray {
        val buf = ByteArray(QUIC_PROBE_SIZE)
        buf[0] = 0xC0.toByte() // Long Header, Initial
        buf[1] = 0x0A
        buf[2] = 0x0A
        buf[3] = 0x0A
        buf[4] = 0x0A
        buf[5] = 8 // DCID len
        for (i in 6 until 14) buf[i] = random.nextInt(256).toByte()
        buf[14] = 8 // SCID len
        for (i in 15 until 23) buf[i] = random.nextInt(256).toByte()
        return buf
    }

    fun isValidQuicResponse(packet: ByteArray, length: Int): Boolean {
        return length >= 15 && (packet[0].toInt() and 0x80) != 0
    }

    suspend fun scan(
        mode: WarpScanMode,
        candidates: List<WarpEndpointCandidate> = generateCandidates(mode),
        rounds: Int = 3,
        timeoutMs: Int = 1200,
        concurrency: Int = 16,
        bindNetwork: Network? = null,
        onProgress: ((done: Int, total: Int, result: WarpEndpointResult) -> Unit)? = null,
    ): List<WarpEndpointResult> = withContext(Dispatchers.IO) {
        val total = candidates.size
        val done = AtomicInteger(0)
        val sem = Semaphore(concurrency.coerceIn(1, 32))
        val safeRounds = rounds.coerceIn(1, 5)

        // Prefer native Go WireGuard Noise_IKpsk2 prober for WARP WireGuard endpoints when keys exist.
        if (mode == WarpScanMode.WIREGUARD && bindNetwork == null) {
            val warpConfig = buildNativeWarpProbeConfig()
            if (warpConfig != null) {
                val sessionId = "warp-ui-${System.nanoTime()}"
                val goItems = runCatching {
                    CoreScanner.probeWarpBatch(
                        sessionId = sessionId,
                        endpoints = candidates.map { it.endpoint },
                        warpConfigJson = warpConfig,
                        attempts = safeRounds,
                        timeoutMs = timeoutMs,
                        concurrency = concurrency,
                    )
                }.getOrNull()
                if (!goItems.isNullOrEmpty()) {
                    val mapped = goItems.map { item ->
                        val loss = (((item.sent - item.answered) * 100.0) / item.sent.coerceAtLeast(1))
                            .toInt().coerceIn(0, 100)
                        val res = WarpEndpointResult(
                            endpoint = "${item.ip}:${item.port}",
                            ip = item.ip,
                            port = item.port,
                            avgRttMs = item.handshakeMs,
                            lossPercent = loss,
                            reachable = item.passed,
                            probeMethod = "Go WireGuard",
                        )
                        val count = done.incrementAndGet()
                        onProgress?.invoke(count, total, res)
                        res
                    }
                    return@withContext sortResults(mapped)
                }
            }
        }

        val results = coroutineScope {
            candidates.map { candidate ->
                async {
                    val res = sem.withPermit {
                        probeEndpoint(candidate, mode, safeRounds, timeoutMs, bindNetwork)
                    }
                    val count = done.incrementAndGet()
                    onProgress?.invoke(count, total, res)
                    res
                }
            }.awaitAll()
        }
        sortResults(results)
    }

    private fun probeEndpoint(
        candidate: WarpEndpointCandidate,
        mode: WarpScanMode,
        rounds: Int,
        timeoutMs: Int,
        bindNetwork: Network?,
    ): WarpEndpointResult {
        var success = 0
        var sumRtt = 0L
        val probePort = if (mode == WarpScanMode.MASQUE) candidate.port else QUIC_PROBE_PORT_FALLBACK
        val method = if (mode == WarpScanMode.MASQUE) "QUIC UDP" else "UDP Edge"

        for (r in 0 until rounds) {
            val rtt = probeQuicUdp(candidate.ip, probePort, timeoutMs, bindNetwork)
            if (rtt > 0) {
                success++
                sumRtt += rtt
            }
        }
        val loss = (((rounds - success) * 100.0) / rounds).toInt().coerceIn(0, 100)
        val avgRtt = if (success > 0) (sumRtt / success).coerceAtLeast(1L) else timeoutMs.toLong()
        return WarpEndpointResult(
            endpoint = "${candidate.ip}:$probePort",
            ip = candidate.ip,
            port = probePort,
            avgRttMs = avgRtt,
            lossPercent = loss,
            reachable = success > 0,
            probeMethod = method,
        )
    }

    private fun probeQuicUdp(ip: String, port: Int, timeoutMs: Int, bindNetwork: Network?): Long {
        val start = System.nanoTime()
        return try {
            val addr = InetAddress.getByName(ip)
            DatagramSocket().use { udp ->
                bindNetwork?.let { runCatching { it.bindSocket(udp) } }
                udp.soTimeout = timeoutMs
                val probe = buildQuicVersionNegotiationProbe()
                udp.send(DatagramPacket(probe, probe.size, addr, port))

                val rx = ByteArray(1500)
                val reply = DatagramPacket(rx, rx.size)
                udp.receive(reply)
                if (!isValidQuicResponse(reply.data, reply.length)) return -1L
                ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            }
        } catch (_: Exception) {
            -1L
        }
    }

    private fun buildNativeWarpProbeConfig(): String? = runCatching {
        val priv = DataStore.warpPrivateKey.trim()
        val pub = DataStore.warpPublicKey.trim()
        if (priv.isEmpty() || pub.isEmpty()) return null
        val obj = JSONObject()
            .put("private_key", priv)
            .put("peer_public_key", pub)
        val nums = DataStore.warpReserved.mapNotNull { it.trim().toIntOrNull() }
        if (nums.size == 3) obj.put("reserved", JSONArray(nums))
        obj.toString()
    }.getOrNull()

    private fun parseIpv4Int(ip: String): Long? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        var v = 0L
        for (p in parts) {
            val octet = p.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            v = (v shl 8) or octet.toLong()
        }
        return (runCatching { InetAddress.getByName(ip) }.getOrNull() as? Inet4Address)?.let { v }
    }

    private fun intToIpv4(v: Long): String = String.format(
        Locale.US,
        "%d.%d.%d.%d",
        (v ushr 24) and 0xFF,
        (v ushr 16) and 0xFF,
        (v ushr 8) and 0xFF,
        v and 0xFF,
    )
}
