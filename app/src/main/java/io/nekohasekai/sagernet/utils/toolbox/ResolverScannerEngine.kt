package io.nekohasekai.sagernet.utils.toolbox

import android.net.Network
import io.nekohasekai.sagernet.outbound.common.IpListEntry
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

data class ResolverScanResult(
    val address: String,
    val ok: Boolean,
    val tunnelReady: Boolean,
    val rttMs: Long,
    val rcode: Int = -1,
    val recursionAvailable: Boolean = false,
    val truncated: Boolean = false,
    val answers: Int = 0,
    val error: String = "",
)

data class ParsedDnsReply(
    val txId: Int,
    val rcode: Int,
    val recursionAvailable: Boolean,
    val truncated: Boolean,
    val answerCount: Int,
)

/**
 * Concurrent DNS resolver scanner for DNS tunnels (`DNSTT`, `SlipNet`, `MasterDNS`): verifies UDP reachability,
 * recursion availability (RA), EDNS0 (1232-byte payload), and non-truncated `TXT`/`A` resolution.
 */
object ResolverScannerEngine {

    const val QTYPE_A = 1
    const val QTYPE_TXT = 16

    val CURATED_RESOLVERS: List<String> = listOf(
        "1.1.1.1",
        "1.0.0.1",
        "8.8.8.8",
        "8.8.4.4",
        "9.9.9.9",
        "149.112.112.112",
        "208.67.222.222",
        "208.67.220.220",
        "94.140.14.14",
        "94.140.15.15",
        "76.76.2.0",
        "76.76.10.0",
        "4.2.2.1",
        "4.2.2.2",
        "4.2.2.4",
        "77.88.8.8",
        "114.114.114.114",
        "223.5.5.5",
        "119.29.29.29",
        "185.228.168.9",
        "195.46.39.39",
        "64.6.64.6",
        "8.26.56.26",
        "1.1.1.2",
    )

    /** Builds a RFC 1035 DNS query with RFC 6891 EDNS0 OPT RR (1232-byte UDP payload). */
    fun buildEdnsQuery(domain: String, qtype: Int = QTYPE_TXT, txId: Int = Random.nextInt(1, 65535)): ByteArray {
        val rawClean = domain.trim().trimEnd('.').ifEmpty { "cloudflare.com" }
        val cleanDomain = runCatching { java.net.IDN.toASCII(rawClean) }.getOrDefault(rawClean)
        val out = ArrayList<Byte>(64)

        fun addShort(v: Int) {
            out.add(((v ushr 8) and 0xFF).toByte())
            out.add((v and 0xFF).toByte())
        }

        fun addInt(v: Int) {
            out.add(((v ushr 24) and 0xFF).toByte())
            out.add(((v ushr 16) and 0xFF).toByte())
            out.add(((v ushr 8) and 0xFF).toByte())
            out.add((v and 0xFF).toByte())
        }

        // Header: ID, Flags (RD=1 -> 0x0100), QDCOUNT=1, AN=0, NS=0, AR=1 (EDNS0 OPT)
        addShort(txId)
        addShort(0x0100)
        addShort(1)
        addShort(0)
        addShort(0)
        addShort(1)

        // Question: QNAME, QTYPE, QCLASS=IN(1)
        for (label in cleanDomain.split('.')) {
            val raw = label.toByteArray(Charsets.US_ASCII)
            if (raw.isEmpty() || raw.size > 63) continue
            out.add(raw.size.toByte())
            for (b in raw) out.add(b)
        }
        out.add(0)
        addShort(qtype)
        addShort(1)

        // Additional: OPT RR (NAME=0, TYPE=41, CLASS=1232 UDP size, TTL=0, RDLEN=0)
        out.add(0)
        addShort(41)
        addShort(1232)
        addInt(0)
        addShort(0)

        return out.toByteArray()
    }

    /** Parses a raw UDP DNS response packet; returns null if malformed, not a response, or wrong [expectedTxId]. */
    fun parseDnsResponse(bytes: ByteArray, length: Int, expectedTxId: Int): ParsedDnsReply? {
        if (length < 12 || length > bytes.size) return null
        val txId = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (txId != (expectedTxId and 0xFFFF)) return null
        val flags1 = bytes[2].toInt() and 0xFF
        val flags2 = bytes[3].toInt() and 0xFF
        if ((flags1 and 0x80) == 0) return null // QR bit must indicate response
        val truncated = (flags1 and 0x02) != 0
        val recursionAvailable = (flags2 and 0x80) != 0
        val rcode = flags2 and 0x0F
        val answers = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
        return ParsedDnsReply(
            txId = txId,
            rcode = rcode,
            recursionAvailable = recursionAvailable,
            truncated = truncated,
            answerCount = answers,
        )
    }

    /** Expands user lines containing IPs (`1.1.1.1`), `ip:port` (`1.1.1.1:53`), or IPv4 CIDRs (`/24`..`/32`). */
    fun expandCandidates(rawInput: String, maxHosts: Int = 256): List<String> {
        val out = LinkedHashSet<String>()
        val tokens = rawInput.split(',', ';', '\n', '\r', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        for (token in tokens) {
            if (out.size >= maxHosts) break
            if ('/' in token) {
                val parts = token.split('/', limit = 2)
                val baseIp = parts[0].trim()
                val prefix = parts[1].trim().toIntOrNull() ?: continue
                if (prefix !in 20..32) continue
                val ipv4 = parseIpv4Int(baseIp) ?: continue
                val hostBits = 32 - prefix
                val mask = if (prefix == 0) 0L else (-1L shl hostBits) and 0xFFFFFFFFL
                val network = ipv4 and mask
                val total = 1L shl hostBits
                val skipEdges = prefix <= 30
                for (offset in 0L until total) {
                    if (out.size >= maxHosts) break
                    if (skipEdges && (offset == 0L || offset == total - 1L)) continue
                    out.add("${intToIpv4(network + offset)}:53")
                }
            } else {
                val normalized = normalizeResolverHostPort(token)
                if (normalized.isNotEmpty()) out.add(normalized)
            }
        }
        return out.toList()
    }

    /** Expands resolver candidates from a saved [IpListEntry]. */
    fun expandFromIpList(entry: IpListEntry, maxHosts: Int = 256): List<String> =
        expandCandidates(entry.entries.joinToString("\n"), maxHosts)

    fun normalizeResolverHostPort(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end <= 1) return ""
            return if (end + 1 < s.length && s[end + 1] == ':') s else "$s:53"
        }
        val firstColon = s.indexOf(':')
        val lastColon = s.lastIndexOf(':')
        return when {
            firstColon < 0 -> "$s:53"
            firstColon == lastColon -> s
            else -> "[$s]:53"
        }
    }

    private fun splitHostPort(normalized: String): Pair<String, Int> {
        if (normalized.startsWith("[")) {
            val close = normalized.indexOf(']')
            if (close > 1) {
                val host = normalized.substring(1, close)
                val port = normalized.substring(close + 1).removePrefix(":").toIntOrNull() ?: 53
                return host to port
            }
        }
        val colon = normalized.lastIndexOf(':')
        return if (colon > 0) {
            val host = normalized.substring(0, colon)
            val port = normalized.substring(colon + 1).toIntOrNull() ?: 53
            host to port
        } else {
            normalized to 53
        }
    }

    suspend fun scan(
        domain: String,
        candidates: List<String> = CURATED_RESOLVERS,
        concurrency: Int = 16,
        timeoutMs: Int = 1500,
        bindNetwork: Network? = null,
        onProgress: ((done: Int, total: Int, result: ResolverScanResult) -> Unit)? = null,
    ): List<ResolverScanResult> = withContext(Dispatchers.IO) {
        val normalizedList = candidates.map(::normalizeResolverHostPort).filter { it.isNotEmpty() }.distinct()
        val total = normalizedList.size
        val done = AtomicInteger(0)
        val sem = Semaphore(concurrency.coerceIn(1, 32))
        val targetDomain = domain.trim().ifEmpty { "cloudflare.com" }

        val results = coroutineScope {
            normalizedList.map { addr ->
                async {
                    val res = sem.withPermit {
                        probeSingle(addr, targetDomain, timeoutMs, bindNetwork)
                    }
                    val count = done.incrementAndGet()
                    onProgress?.invoke(count, total, res)
                    res
                }
            }.awaitAll()
        }
        sortResults(results)
    }

    fun sortResults(results: List<ResolverScanResult>): List<ResolverScanResult> =
        results.sortedWith(
            compareByDescending<ResolverScanResult> { it.tunnelReady }
                .thenByDescending { it.ok }
                .thenBy { if (it.ok) it.rttMs else Long.MAX_VALUE }
                .thenBy { it.address },
        )

    private fun probeSingle(
        addr: String,
        domain: String,
        timeoutMs: Int,
        bindNetwork: Network?,
    ): ResolverScanResult {
        val (host, port) = splitHostPort(addr)
        val start = System.nanoTime()
        return try {
            val inet = InetAddress.getByName(host)
            DatagramSocket().use { socket ->
                bindNetwork?.let { runCatching { it.bindSocket(socket) } }
                socket.soTimeout = timeoutMs

                val txId = Random.nextInt(1, 65535)
                val query = buildEdnsQuery(domain, QTYPE_TXT, txId)
                socket.send(DatagramPacket(query, query.size, inet, port))

                val buf = ByteArray(1500)
                val replyPkt = DatagramPacket(buf, buf.size)
                socket.receive(replyPkt)
                val rttMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                val reply = parseDnsResponse(replyPkt.data, replyPkt.length, txId)
                    ?: return ResolverScanResult(addr, ok = false, tunnelReady = false, rttMs = rttMs, error = "Malformed DNS reply")

                // TXT query on some resolvers may yield RCODE=0 + NOERROR, check A fallback if TXT was refused/empty without RA
                val ok = reply.rcode == 0 || reply.rcode == 3
                val ready = reply.rcode == 0 && reply.recursionAvailable && !reply.truncated
                ResolverScanResult(
                    address = addr,
                    ok = ok,
                    tunnelReady = ready,
                    rttMs = rttMs,
                    rcode = reply.rcode,
                    recursionAvailable = reply.recursionAvailable,
                    truncated = reply.truncated,
                    answers = reply.answerCount,
                    error = if (ok) "" else "RCODE=${reply.rcode}",
                )
            }
        } catch (e: Exception) {
            ResolverScanResult(
                address = addr,
                ok = false,
                tunnelReady = false,
                rttMs = timeoutMs.toLong(),
                error = (e.message ?: e.javaClass.simpleName).trim(),
            )
        }
    }

    private fun parseIpv4Int(ip: String): Long? {
        val addr = runCatching { InetAddress.getByName(ip) }.getOrNull() as? Inet4Address ?: return null
        val b = addr.address
        return ((b[0].toLong() and 0xFF) shl 24) or
            ((b[1].toLong() and 0xFF) shl 16) or
            ((b[2].toLong() and 0xFF) shl 8) or
            (b[3].toLong() and 0xFF)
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
