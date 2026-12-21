package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.LinkCodec
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.vtr

/** Keep repeated port/protocol pairs in the original URI for the native plugin. */
internal object MieruOptions {
    // Presets from throneproj/ThroneForAndroid e70cb75a, Mieru 3.41.
    const val MIERU_HTTP_NONCE_PATTERN =
        "IlAIAyoYNDc0NTU0MjAyZjIwNDg1NDU0NTAyZjMxKhg1MDRmNTM1NDIwMmYyMDQ4NTQ1NDUwMmYqGDQ4NDU0MTQ0MjAyZjIwNDg1NDU0NTAyZg=="

    /** mieru.h mieruFirstPacketFragmentPattern: mieru #337 (3.41) splits only each connection's first write, into an 8-16 byte fragment and the rest, 1-10 ms apart. */
    const val MIERU_FIRST_PACKET_FRAGMENT_PATTERN = "GgwIARAKGAEgCCgQMAI="

    private fun decode(raw: String): ByteArray? {
        if (raw.trimEnd('=').length % 4 == 1) return null
        return Base64Strict.decode(raw) ?: Base64Strict.decode(raw, urlSafe = true)
    }

    // Preserve unknown protobuf fields verbatim. Invalid lengths must never discard a user's pattern.
    private fun fields(data: ByteArray, visit: (Int, Int, Int) -> Unit): Boolean {
        var pos = 0
        fun varint(): Long? {
            var n = 0L
            for (shift in 0..63 step 7) {
                if (pos >= data.size) return null
                val byte = data[pos++].toInt() and 255
                if (shift == 63 && byte > 1) return null
                n = n or ((byte and 127).toLong() shl shift)
                if (byte < 128) return n
            }
            return null
        }
        while (pos < data.size) {
            val start = pos
            val tag = varint() ?: return false
            if (tag !in 8L..0xffffffffL) return false
            val size = when (tag.toInt() and 7) {
                0 -> {
                    if (varint() == null) return false
                    0L
                }
                1 -> 8L
                2 -> varint() ?: return false
                5 -> 4L
                else -> return false
            }
            if (size < 0 || size > data.size - pos) return false
            pos += size.toInt()
            visit((tag ushr 3).toInt(), start, pos)
        }
        return true
    }

    fun merge(pattern: String, preset: String): String? {
        val current = decode(pattern.trim()) ?: return null
        val update = decode(preset) ?: return null
        val replaced = HashSet<Int>()
        if (!fields(update) { key, _, _ -> replaced.add(key) } || replaced.isEmpty()) return null
        val result = java.io.ByteArrayOutputStream()
        val valid = fields(current) { key, start, end ->
            if (key !in replaced) result.write(current, start, end - start)
        }
        if (!valid) return null
        result.write(update)
        return Base64Strict.encode(result.toByteArray())
    }

    fun linkPattern(link: String): String =
        if (link.startsWith("mierus://", true)) LinkParser.parse(link).query.valueFully("traffic-pattern") else ""

    private fun protocol(value: String) = value.trim().uppercase() in setOf("TCP", "UDP")

    private fun binding(value: String, transportAllowed: Boolean): Boolean {
        val parts = value.trim().split('/', limit = 2)
        if (parts.size == 2 && (!transportAllowed || !protocol(parts.last()))) return false
        val range = parts.first().trim().split('-', limit = 2)
        if (range.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return false
        val start = range.first().toIntOrNull() ?: return false
        val end = range.last().toIntOrNull() ?: return false
        return start in 1..65535 && end in start..65535
    }

    fun validate(link: String, extra: JsonObject, issues: MutableList<Issue>) {
        val query = if (link.startsWith("mierus://", true)) LinkParser.parse(link).query else null
        for (key in listOf("port_bindings", "server_ports")) {
            val raw = extra.string(key).trim()
            if (raw.isNotEmpty() && raw.split(',').any { !binding(it, key == "port_bindings") }) {
                issues.add(Issue(Severity.Error, key, vtr(R.string.mieru_invalid_binding)))
            }
        }
        for ((key, raw) in query?.items.orEmpty()) {
            val value = LinkCodec.decodeFully(raw)
            if ((key == "port" && !binding(value, false)) ||
                (key in listOf("protocol", "transport") && value.isNotBlank() && !protocol(value))) {
                issues.add(Issue(Severity.Error, key, vtr(R.string.mieru_invalid_binding)))
                break
            }
        }
        val pattern = extra.string("traffic_pattern").trim().ifEmpty { query?.valueFully("traffic-pattern").orEmpty().trim() }
        if (pattern.isNotEmpty() && decode(pattern)?.let { it.isNotEmpty() && fields(it) { _, _, _ -> } } != true) {
            issues.add(Issue(Severity.Error, "traffic_pattern", vtr(R.string.mieru_invalid_pattern)))
        }
    }
}
