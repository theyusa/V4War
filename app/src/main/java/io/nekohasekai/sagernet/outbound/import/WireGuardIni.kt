package io.nekohasekai.sagernet.outbound.import

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr

/** Translate client profiles only. Never run wg-quick hooks or include raw lines in diagnostics. */
internal object WireGuardIni {
    private val fields = listOf(
        "private_key", "listen_port", "mtu", "jc", "jmin", "jmax", "s1", "s2", "s3", "s4",
        "h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5", "id", "ip", "ib",
        "header_protection_key", "content_padding_addition", "rekey_after_time", "rekey_timeout",
        "reject_after_time", "keepalive_timeout", "max_handshake_attempts", "random_trailers", "disable_cookies",
    ).associateBy { it.replace("_", "") }

    fun parse(text: String, issues: MutableList<Issue>): JsonObject? {
        val endpoint = JsonObject()
        val addresses = JsonArray()
        val peers = JsonArray()
        endpoint["type"] = "wireguard"
        endpoint["address"] = addresses
        endpoint["peers"] = peers
        var section: JsonObject? = null
        var skipped = false
        fun invalid(line: Int): JsonObject? {
            issues.add(Issue(Severity.Error, "WireGuard", vtr(R.string.wg_ini_invalid, line)))
            return null
        }
        fun complete(peer: JsonObject) = peer.contains("address") && peer.contains("public_key") &&
            peer.array("allowed_ips").isNotEmpty()

        for ((index, raw) in text.lineSequence().withIndex()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty() || line.startsWith(';')) continue
            val number = index + 1
            when (line.lowercase()) {
                "[interface]" -> {
                    if (section != null) return invalid(number)
                    section = endpoint
                    continue
                }
                "[peer]" -> {
                    val previous = section ?: return invalid(number)
                    if (previous !== endpoint && !complete(previous)) return invalid(number)
                    section = JsonObject()
                    section["allowed_ips"] = JsonArray()
                    peers.add(section)
                    continue
                }
            }
            val target = section ?: return invalid(number)
            val key = line.substringBefore('=').trim().lowercase().replace("_", "")
            val value = line.substringAfter('=', "").trim()
            if (value.isEmpty() || key.isEmpty() || line.startsWith('[')) return invalid(number)
            if ((target === endpoint && key == "address") || (target !== endpoint && key == "allowedips")) {
                val list = if (target === endpoint) addresses else target.array("allowed_ips")
                for (entry in value.split(',')) {
                    val ip = entry.trim()
                    if (Validation.cidr(ip, allowBareIp = true).isNotEmpty()) return invalid(number)
                    list.add(if ('/' in ip) ip else ip + if (':' in ip) "/128" else "/32")
                }
                continue
            }
            val field = if (target === endpoint) fields[key] else when (key) {
                "publickey" -> "public_key"
                "presharedkey" -> "pre_shared_key"
                "endpoint" -> "address"
                "persistentkeepalive", "persistentkeepaliveinterval" -> "persistent_keepalive_interval"
                "reserved" -> "reserved"
                else -> null
            }
            if (field == null) {
                skipped = true
                continue
            }
            if (target.contains(field)) return invalid(number)
            when (field) {
                "private_key", "public_key", "pre_shared_key" -> {
                    if (Validation.base64Key(value, 32, urlAlphabet = false, padded = true, empty = Empty.Required).isNotEmpty()) return invalid(number)
                    target[field] = value
                }
                "address" -> {
                    if (Validation.hostPort(value, portRequired = true).isNotEmpty()) return invalid(number)
                    target[field] = value.substringBeforeLast(':').removeSurrounding("[", "]")
                    target["port"] = value.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return invalid(number)
                }
                "reserved" -> {
                    val bytes = WireGuard.parseReservedBytes(value)
                    if (bytes.size != 3) return invalid(number)
                    target[field] = JsonArray().also { array -> bytes.forEach { array.add(it) } }
                }
                "persistent_keepalive_interval" -> {
                    if (value.equals("off", true)) continue
                    val parts = value.split('-')
                    if (parts.size > 2 || parts.any { (it.toIntOrNull() ?: -1) !in 0..65535 }) return invalid(number)
                    if (parts.first().toInt() > parts.last().toInt()) return invalid(number)
                    WireGuard.putAwgRange(target, field, value)
                }
                "mtu", "listen_port", "jc", "jmin", "jmax", "s1", "s2", "s3", "s4" -> {
                    val n = value.toIntOrNull()?.takeIf { it >= 0 } ?: return invalid(number)
                    if (field == "listen_port" && n > 65535) return invalid(number)
                    target[field] = n
                }
                "random_trailers", "disable_cookies" -> target[field] = when (value.lowercase()) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> return invalid(number)
                }
                else -> target[field] = value
            }
        }
        if (peers.isEmpty() || !complete(section ?: return null)) return invalid(text.count { it == '\n' } + 1)
        if (skipped) issues.add(Issue(Severity.Warning, "WireGuard", vtr(R.string.wg_ini_skipped)))
        return endpoint
    }
}
