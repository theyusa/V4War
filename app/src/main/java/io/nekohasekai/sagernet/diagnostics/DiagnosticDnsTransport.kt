package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.utils.toolbox.DnsRecordType
import io.nekohasekai.sagernet.utils.toolbox.DnsWireCodec
import java.util.Locale

enum class DiagnosticDnsTransport(val label: String) { UDP("UDP DNS"), TCP("TCP DNS"), DOT("DNS over TLS"), DOH("DNS over HTTPS") }

/** Strict, bounded evidence parser. The general DNS display decoder intentionally accepts partial records. */
internal object DiagnosticDnsTransportVerdict {
    const val MAX_PACKET = 4096
    private const val MAX_RECORDS = 128
    private const val IN = 1
    private const val OPT = 41
    fun query() = DnsWireCodec.encodeQuery(DiagnosticProbeTargets.VPN_DNS_HOST, DnsRecordType.A)

    fun response(transport: DiagnosticDnsTransport, query: ByteArray, packet: ByteArray): DiagnosticProbeResult {
        fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, "${transport.label}: $message", true)
        fun invalid() = result(DiagnosticStatus.INCONCLUSIVE, "Unmatched or malformed DNS response")
        if (query.size < 17 || packet.size !in query.size..MAX_PACKET) return invalid()
        val flags = word(packet, 2)
        if (word(query, 0) != word(packet, 0) || flags and 0xF840 != 0x8000 || word(packet, 4) != 1 ||
            !query.copyOfRange(12, query.size).contentEquals(packet.copyOfRange(12, query.size))) return invalid()
        if (flags and 0x0200 != 0) return result(DiagnosticStatus.WARN, "Truncated DNS response, full answer unavailable")
        val counts = listOf(word(packet, 6), word(packet, 8), word(packet, 10))
        if (counts.sum() > MAX_RECORDS) return invalid()
        val decoded = runCatching { parseAnswers(packet, query.size, counts) }.getOrNull() ?: return invalid()
        val rcode = (decoded.extendedRcode shl 4) or (flags and 15)
        if (rcode != 0) return result(DiagnosticStatus.FAIL, "DNS response code $rcode")
        var name = DiagnosticProbeTargets.VPN_DNS_HOST.lowercase(Locale.ROOT)
        val visited = HashSet<String>()
        while (visited.add(name) && visited.size <= 8) {
            val next = decoded.aliases[name]
            val count = decoded.addresses[name] ?: 0
            if (next == null) return if (count > 0) result(DiagnosticStatus.PASS, "Validated IN A response, answers=$count (VPN socket, not upstream or leak proof)")
                else result(DiagnosticStatus.WARN, "Matched response with no valid A answer")
            if (count > 0) return invalid()
            name = next
        }
        return invalid()
    }

    private data class Answers(val addresses: Map<String, Int>, val aliases: Map<String, String>, val extendedRcode: Int)

    private fun parseAnswers(packet: ByteArray, start: Int, counts: List<Int>): Answers {
        val addresses = HashMap<String, Int>()
        val aliases = HashMap<String, String>()
        var offset = start
        var extendedRcode = 0
        var optSeen = false
        counts.forEachIndexed { section, count ->
            repeat(count) {
                val (name, header) = readName(packet, offset)
                require(header + 10 <= packet.size)
                val type = word(packet, header)
                val klass = word(packet, header + 2)
                val length = word(packet, header + 8)
                val data = header + 10
                val end = data + length
                require(end <= packet.size)
                when (type) {
                    DnsRecordType.A.code -> {
                        require(length == 4)
                        if (section == 0 && klass == IN) addresses[name] = (addresses[name] ?: 0) + 1
                    }
                    DnsRecordType.AAAA.code -> require(length == 16)
                    DnsRecordType.CNAME.code -> {
                        val (target, consumed) = readName(packet, data)
                        require(consumed == end && target.isNotEmpty())
                        if (section == 0 && klass == IN) {
                            val previous = aliases.put(name, target)
                            require(previous == null || previous == target)
                        }
                    }
                    OPT -> {
                        require(section == 2 && name.isEmpty() && !optSeen)
                        optSeen = true
                        extendedRcode = packet[header + 4].toInt() and 255
                        require(packet[header + 5].toInt() == 0)
                        var option = data
                        while (option < end) {
                            require(option + 4 <= end)
                            option += 4 + word(packet, option + 2)
                            require(option <= end)
                        }
                    }
                }
                offset = end
            }
        }
        require(offset == packet.size)
        return Answers(addresses, aliases, extendedRcode)
    }

    /** DNS names may use backward compression pointers; consume only the original wire name. */
    private fun readName(packet: ByteArray, start: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var pos = start
        var consumed = -1
        var expanded = 1
        var pointers = 0
        while (true) {
            require(pos in 12 until packet.size)
            val length = packet[pos].toInt() and 255
            if (length == 0) return labels.joinToString(".").lowercase(Locale.ROOT) to (if (consumed < 0) pos + 1 else consumed)
            if (length and 0xC0 == 0xC0) {
                require(pos + 1 < packet.size && ++pointers <= 16)
                val target = ((length and 63) shl 8) or (packet[pos + 1].toInt() and 255)
                require(target in 12 until pos)
                if (consumed < 0) consumed = pos + 2
                pos = target
            } else {
                require(length in 1..63 && pos + 1 + length <= packet.size)
                expanded += length + 1
                require(expanded <= 255)
                val label = String(packet, pos + 1, length, Charsets.US_ASCII)
                require(label.all { it in '!'..'~' && it != '.' && it != '\\' })
                labels.add(label)
                pos += length + 1
            }
        }
    }

    private fun word(bytes: ByteArray, offset: Int) = ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
}
