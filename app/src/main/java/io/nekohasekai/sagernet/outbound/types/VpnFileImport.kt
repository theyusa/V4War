package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr

/**
 * The shared toolkit of src/configs/sub/vpnFileImport.cpp (its anonymous namespace, `vpnfi*`): the .ovpn tokenizer
 * and directive reader, duration/prefix/fingerprint normalisers, and the QHostAddress::parseSubnet port. Used by
 * [OpenVpn.parseOvpnConfig] and [OpenConnect.parseOpenConnectProfile].
 */
internal object VpnFileImport {
    const val OVPN_DEFAULT_PORT = 1194

    class Directive(
        @JvmField val args: List<String>,
        @JvmField val inlineTag: String = "",
        @JvmField val inlineBody: List<String> = emptyList(),
    )

    class Remote {
        @JvmField var host: String = ""
        @JvmField var port: Int = 0
        @JvmField var network: String = ""
    }

    private val INTEGER = Regex("[+-]?[0-9]+")
    private val UNSIGNED = Regex("\\+?[0-9]+")

    /** QChar::isSpace(): ASCII whitespace, NEL, NBSP and the Unicode separator categories. */
    fun isSpace(c: Char): Boolean {
        if (c == ' ' || c in '\t'..'\r' || c == '\u0085' || c == '\u00a0') return true
        val type = Character.getType(c)
        return type == Character.SPACE_SEPARATOR.toInt() || type == Character.LINE_SEPARATOR.toInt() ||
            type == Character.PARAGRAPH_SEPARATOR.toInt()
    }

    /** QString::trimmed(). */
    fun trimmed(s: String): String {
        var start = 0
        var end = s.length
        while (start < end && isSpace(s[start])) start++
        while (end > start && isSpace(s[end - 1])) end--
        return s.substring(start, end)
    }

    /** QString::simplified(): trimmed, inner whitespace runs collapsed to one space. */
    private fun simplified(s: String): String {
        val sb = StringBuilder()
        var pendingSpace = false
        for (c in trimmed(s)) {
            if (isSpace(c)) {
                pendingSpace = true
                continue
            }
            if (pendingSpace) sb.append(' ')
            pendingSpace = false
            sb.append(c)
        }
        return sb.toString()
    }

    /** QString::toInt() with its ok flag: null when the text is not an integer. */
    fun toIntOk(s: String): Int? {
        val t = s.trim()
        if (!INTEGER.matches(t)) return null
        return t.toIntOrNull()
    }

    private fun toUInt(s: String): Long? {
        val t = s.trim()
        if (!UNSIGNED.matches(t)) return null
        val v = t.toLongOrNull() ?: return null
        return if (v > 0xFFFFFFFFL) null else v
    }

    /** sing-box listables accept a bare string as well as an array of lines (ovpnListable in openvpn.cpp, ocListable in openconnect.cpp). */
    fun listable(obj: JsonObject, key: String): MutableList<String> =
        if (obj.isString(key)) QtStrings.splitSkipEmpty(obj.string(key), "\n") else obj.array(key).strings()

    /** vpnfiTokenize (vpnFileImport.cpp): parse_line treats `#`/`;` as a comment only where a parameter would start. */
    fun tokenize(line: String): MutableList<String> {
        val tokens = ArrayList<String>()
        val token = StringBuilder()
        var quote: Char? = null
        var inToken = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (quote != null) {
                if (ch == quote) {
                    quote = null
                    i++
                    continue
                }
                if (ch == '\\' && quote == '"' && i + 1 < line.length && (line[i + 1] == '"' || line[i + 1] == '\\')) {
                    token.append(line[++i])
                    i++
                    continue
                }
                token.append(ch)
                i++
                continue
            }
            if (isSpace(ch)) {
                if (inToken) {
                    tokens.add(token.toString())
                    token.setLength(0)
                    inToken = false
                }
                i++
                continue
            }
            if (!inToken && (ch == '#' || ch == ';')) break
            inToken = true
            if (ch == '"' || ch == '\'') {
                quote = ch
                i++
                continue
            }
            if (ch == '\\' && i + 1 < line.length) {
                token.append(line[++i])
                i++
                continue
            }
            token.append(ch)
            i++
        }
        if (inToken) tokens.add(token.toString())
        return tokens
    }

    /** vpnfiReadOvpnDirectives (vpnFileImport.cpp): inline `<tag>` blocks and backslash continuations. */
    fun readOvpnDirectives(body: String): List<Directive> {
        val result = ArrayList<Directive>()
        val lines = body.split('\n')
        var pending = ""
        var i = 0
        while (i < lines.size) {
            val trimmedLine = trimmed(lines[i].replace("\r", ""))
            if (pending.isEmpty() && trimmedLine.length > 2 && trimmedLine.startsWith('<') && trimmedLine.endsWith('>') &&
                !trimmedLine.startsWith("</")
            ) {
                val tag = trimmed(trimmedLine.substring(1, trimmedLine.length - 1))
                val closing = "</$tag>"
                val inlineBody = ArrayList<String>()
                i++
                while (i < lines.size) {
                    val inner = trimmed(lines[i].replace("\r", ""))
                    if (inner == closing) break
                    inlineBody.add(inner)
                    i++
                }
                while (inlineBody.isNotEmpty() && inlineBody[inlineBody.size - 1].isEmpty()) inlineBody.removeAt(inlineBody.size - 1)
                while (inlineBody.isNotEmpty() && inlineBody[0].isEmpty()) inlineBody.removeAt(0)
                result.add(Directive(emptyList(), tag, inlineBody))
                i++
                continue
            }
            if (trimmedLine.endsWith('\\') && !trimmedLine.endsWith("\\\\")) {
                pending += trimmedLine.dropLast(1)
                pending += ' '
                i++
                continue
            }
            val full = pending + trimmedLine
            pending = ""
            val args = tokenize(full)
            if (args.isNotEmpty()) result.add(Directive(args))
            i++
        }
        if (pending.isNotEmpty()) {
            val args = tokenize(pending)
            if (args.isNotEmpty()) result.add(Directive(args))
        }
        return result
    }

    /** IsValidDuration (generate.cpp): the sing-box duration grammar, not negative. */
    fun isValidDuration(text: String): Boolean = Validation.duration(text, Validation.DurationRule(Empty.Required)).isEmpty()

    /** vpnfiAccept (vpnFileImport.cpp): keeps a directive's value only when the endpoint accepts it; otherwise the note says why it was dropped. */
    fun accept(key: String, value: String, message: String, notes: MutableList<String>): Boolean {
        if (message.isEmpty()) return true
        notes.add(vtr(R.string.validation_ovpn_note_ignored, key, value, message))
        return false
    }

    /** vpnfiDuration (vpnFileImport.cpp): sing-box wants a duration string where `.ovpn` writes bare seconds. */
    fun duration(key: String, value: String, notes: MutableList<String>): String {
        val t = value.trim()
        val seconds = if (INTEGER.matches(t)) t.toLongOrNull() else null
        if (seconds != null && seconds >= 0) return if (seconds > 0) "${seconds}s" else ""
        if (seconds == null && isValidDuration(value)) return value
        notes.add(vtr(R.string.validation_ovpn_note_unreadable_value, key, value))
        return ""
    }

    /** vpnfiDataCiphers (vpnFileImport.cpp): the canonical upper-case names; unsupported offers are dropped from the negotiation list. */
    fun dataCiphers(key: String, value: String, notes: MutableList<String>): MutableList<String> {
        val ciphers = ArrayList<String>()
        for (name in QtStrings.splitSkipEmpty(value, ":")) {
            // OpenVPN 2.6 marks an optional cipher with '?'; the core takes only the bare name.
            val upper = name.trim().uppercase().removePrefix("?")
            if (accept(key, name, OpenVpnChecks.openVpnCipherName(upper), notes)) ciphers.add(upper)
        }
        return ciphers
    }

    /** QHostAddress(text) for a string containing ':' (qhostaddress.cpp parse): the 16 bytes and the scope id. */
    private fun parseHostAddressV6(text: String): Pair<ByteArray, String>? {
        val a = simplified(text)
        if (a.isEmpty()) return null
        val pct = a.lastIndexOf('%')
        val scope = if (pct >= 0) a.substring(pct + 1) else ""
        val bytes = Hosts.parseIpv6(if (pct >= 0) a.substring(0, pct) else a) ?: return null
        return Pair(bytes, scope)
    }

    /** QNetmask::setAddress: the prefix length of an IP-style netmask, null unless it is 1s followed by 0s. */
    private fun netmaskPrefixLength(text: String): Int? {
        val a = simplified(text)
        val bytes: ByteArray = if (a.contains(':')) {
            parseHostAddressV6(a)?.first ?: return null
        } else {
            val v4 = Hosts.parseIpv4(a) ?: return null
            byteArrayOf((v4 shr 24).toByte(), (v4 shr 16).toByte(), (v4 shr 8).toByte(), v4.toByte())
        }
        var netmask = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 255) {
                netmask += 8
                i++
                continue
            }
            netmask += when (b) {
                254 -> 7
                252 -> 6
                248 -> 5
                240 -> 4
                224 -> 3
                192 -> 2
                128 -> 1
                0 -> 0
                else -> return null
            }
            break
        }
        i++
        while (i < bytes.size) {
            if (bytes[i].toInt() != 0) return null
            i++
        }
        return netmask
    }

    /** clearBits (qhostaddress.cpp) for a 128-bit address. */
    private fun clearBits(where: ByteArray, start: Int) {
        val end = 128
        if (start == end) return
        val bytemask = 256 - (1 shl (8 - (start and 7)))
        where[start / 8] = (where[start / 8].toInt() and bytemask).toByte()
        for (i in (start + 7) / 8 until end / 8) where[i] = 0
    }

    /**
     * QHostAddress::parseSubnet (qhostaddress.cpp): "a.b.c.d/nn", "a.b.c.d/m.m.m.m", the short "a.b/nn" forms and
     * "<ipv6>/nn"; the host bits are cleared. Returns the network address text and the prefix length, or null.
     */
    fun parseSubnet(subnet: String): Pair<String, Int>? {
        if (subnet.isEmpty()) return null
        val slash = subnet.indexOf('/')
        val netStr = if (slash != -1) subnet.substring(0, slash) else subnet
        var netmask = -1L
        val isIpv6 = netStr.contains(':')
        if (slash != -1) {
            netmask = if (!isIpv6 && subnet.indexOf('.', slash + 1) != -1) {
                (netmaskPrefixLength(subnet.substring(slash + 1)) ?: return null).toLong()
            } else {
                toUInt(subnet.substring(slash + 1)) ?: return null
            }
        }
        if (isIpv6) {
            if (netmask > 128) return null
            if (netmask < 0) netmask = 128
            val (bytes, scope) = parseHostAddressV6(netStr) ?: return null
            clearBits(bytes, netmask.toInt())
            val text = Hosts.formatIpv6(bytes) + (if (scope.isNotEmpty()) "%$scope" else "")
            return Pair(text, netmask.toInt())
        }
        if (netmask > 32) return null
        val parts = netStr.split('.').toMutableList()
        if (parts.size > 4) return null
        if (parts[parts.size - 1].isEmpty()) parts.removeAt(parts.size - 1)
        var addr = 0L
        for (part in parts) {
            val byteValue = toUInt(part) ?: return null
            if (byteValue > 255) return null
            addr = (addr shl 8) + byteValue
        }
        addr = (addr shl (8 * (4 - parts.size))) and 0xFFFFFFFFL
        if (netmask == -1L) {
            netmask = (8 * parts.size).toLong()
        } else if (netmask == 0L) {
            addr = 0
        } else if (netmask != 32L) {
            val shift = (32 - netmask).toInt()
            addr = addr and (((0xFFFFFFFFL ushr shift) shl shift) and 0xFFFFFFFFL)
        }
        return Pair(Hosts.formatIpv4(addr), netmask.toInt())
    }

    /** vpnfiPrefix (vpnFileImport.cpp): parseSubnet takes both the /24 and the /255.255.255.0 spelling. */
    fun prefix(address: String, mask: String): String {
        val parsed = parseSubnet("$address/$mask") ?: return ""
        return parsed.first + "/" + parsed.second
    }

    /** vpnfiNormalizePrefix (vpnFileImport.cpp). */
    fun normalizePrefix(prefix: String): String {
        val parsed = parseSubnet(prefix) ?: return ""
        return parsed.first + "/" + parsed.second
    }

    /** vpnfiFingerprint (vpnFileImport.cpp): 64 bare lowercase hex characters, not colon-separated. */
    fun fingerprint(raw: String): String {
        val hex = OpenVpnChecks.openVpnNormalizeFingerprint(raw)
        return if (hex.isNotEmpty() && OpenVpnChecks.openVpnFingerprint(hex).isEmpty()) hex else ""
    }

    /** vpnfiNetwork (vpnFileImport.cpp). */
    fun network(proto: String): String {
        val value = proto.lowercase()
        if (value == "udp" || value == "udp4" || value == "udp6" || value == "tcp" || value == "tcp4" || value == "tcp6") return value
        if (value == "tcp-client") return "tcp"
        if (value == "tcp4-client") return "tcp4"
        if (value == "tcp6-client") return "tcp6"
        return ""
    }

    /** vpnfiRouteKeyword (vpnFileImport.cpp). */
    fun routeKeyword(value: String): Boolean =
        value == "vpn_gateway" || value == "net_gateway" || value == "remote_host" || value == "default" || value == "dhcp"

    /** vpnfiParseRemote (vpnFileImport.cpp): `remote host [port] [proto]` in either order. */
    fun parseRemote(args: List<String>): Remote {
        val remote = Remote()
        if (args.size < 2) return remote
        remote.host = args[1]
        var i = 2
        while (i < args.size && i < 4) {
            val port = toIntOk(args[i])
            if (port != null && port > 0) {
                remote.port = port
            } else {
                val net = network(args[i])
                if (net.isNotEmpty()) remote.network = net
            }
            i++
        }
        return remote
    }

    /** The `key-direction` / `secret` / `tls-auth` direction argument (ParseOvpnConfig). */
    fun keyDirection(value: String): String = if (value == "1") "client" else if (value == "0") "server" else ""

    /** vpnfiOvpnIgnored (vpnFileImport.cpp): no endpoint equivalent, or the endpoint already behaves this way. */
    val OVPN_IGNORED: Set<String> = setOf(
        "allow-recursive-routing", "auth-nocache", "auth-token", "auth-token-user", "bind", "block-outside-dns",
        "client", "connect-retry", "connect-retry-max", "connect-timeout", "daemon", "dco", "dev-node", "dh",
        "dhcp-option", "dhcp-release", "dhcp-renew", "disable-dco", "down", "down-pre", "echo", "errors-to-stderr",
        "fast-io", "float", "group", "hash-size", "ifconfig-noexec", "ifconfig-nowarn", "ipchange", "key-method",
        "log", "log-append", "lport", "machine-readable-output", "max-routes", "mode", "mssfix-default", "mtu-disc",
        "mtu-test", "multihome", "mute", "mute-replay-warnings", "ncp-disable", "nice", "nobind", "opt-verify",
        "passtos", "persist-key", "persist-local-ip", "persist-remote-ip", "persist-tun", "ping-timer-rem", "pull",
        "push-peer-info", "rcvbuf", "register-dns", "remap-usr1", "remote-random-hostname", "resolv-retry",
        "route-delay", "route-method", "route-pre-down", "route-up", "script-security", "server-poll-timeout",
        "service", "setenv-safe", "single-session", "sndbuf", "socket-flags", "status", "suppress-timestamps",
        "syslog", "tls-client", "tls-exit", "tls-verify", "topology-subnet", "tran-window", "tun-mtu-extra",
        "txqueuelen", "up", "up-delay", "up-restart", "user", "verb", "windows-driver", "writepid",
    )

    /** vpnfiOvpnUnsupported (vpnFileImport.cpp): recognised, but nothing in the endpoint carries them. */
    val OVPN_UNSUPPORTED: Set<String> = setOf(
        "askpass", "capath", "cryptoapicert", "engine", "extra-certs", "http-proxy", "http-proxy-option",
        "inactive", "link-mtu", "management", "management-hold", "management-query-passwords", "no-replay",
        "ping-exit", "pkcs11-id", "pkcs11-providers", "providers", "socks-proxy", "tls-ciphersuites",
        "tls-crypt-v2-verify", "tls-export-cert", "x509-track", "x509-username-field",
    )

    /** vpnfiOvpnServerOnly (vpnFileImport.cpp). */
    val OVPN_SERVER_ONLY: Set<String> = setOf(
        "client-config-dir", "ifconfig-pool", "push", "server", "server-bridge", "tls-server",
    )
}
