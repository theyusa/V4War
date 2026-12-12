package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.validation.Family
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.vtr

/**
 * Configs::ResolverSource (include/configs/common/ResolverSource.h): typed resolver lines plus the id of a desktop
 * resolver IP list. Android has no IP lists, so [ipListId] is only carried through the JSON (`resolver_list`) and
 * never built.
 */
data class ResolverSource(
    @JvmField var lines: List<String> = emptyList(),
    @JvmField var ipListId: Int = -1,
) {
    /**
     * Only blank and # lines. Unlike the desktop, [ipListId] does not count: Android never builds the list, so a
     * source holding only a list builds exactly like an empty one.
     */
    fun isEmpty(): Boolean = lines.all { raw -> raw.trim().let { it.isEmpty() || it.startsWith('#') } }

    fun hasIpList(): Boolean = ipListId >= 0
}

enum class ResolverFlavor {
    /** Lines become xdns mask addresses: no scheme means udp://, no udp or tcp port means 53. */
    Xdns,
}

class ResolverBuild(@JvmField val resolvers: JsonArray, @JvmField val error: String)

/** The XDNS resolver grammar of src/configs/common/ResolverSource.cpp, without the IP list reader and its cache. */
object ResolverSources {

    // Xray's xdns client opens a socket and a reader goroutine per resolver when it starts.
    private const val MAX_XDNS = 256
    private const val MAX_IMPORT_LINES = 4096

    private val URL_SCHEMES = listOf("udp", "tcp", "https")

    private enum class Kind { Skip, Url }

    private class Line {
        var kind = Kind.Skip
        var scheme = ""
        var host = ""
        var port = 0
        var path = ""
        var v6 = false
        var error = ""
    }

    private fun failed(message: String) = Line().also { it.error = message }

    private fun shapeMessage(): String = vtr(R.string.validation_resolver_shape_xdns)

    /** QHostAddress(ip).toString(), or [ip] itself when it is no address. */
    private fun canonicalIp(ip: String): String {
        if (ip.contains(':')) return Hosts.parseIpv6(ip)?.let { Hosts.formatIpv6(it) } ?: ip
        return Hosts.parseIpv4(ip)?.let { Hosts.formatIpv4(it) } ?: ip
    }

    private fun parseUrl(text: String): Line {
        val invalid = { failed(shapeMessage()) }
        val sep = text.indexOf("://")
        val scheme = text.substring(0, sep).lowercase()
        if (scheme !in URL_SCHEMES) return invalid()
        var authority = text.substring(sep + 3)
        var path = ""
        val slash = authority.indexOf('/')
        if (slash >= 0) {
            path = authority.substring(slash)
            authority = authority.substring(0, slash)
        }
        val bad = { c: Char -> c.isWhitespace() || c == '?' || c == '#' || c == '@' }
        if (authority.isEmpty() || authority.any(bad) || path.any(bad)) return invalid()
        if (path.isNotEmpty() && path != "/" && scheme != "https") return failed(vtr(R.string.validation_resolver_path))
        var host = authority
        var port: String? = null
        if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close < 0) return invalid()
            host = authority.substring(1, close)
            val after = authority.substring(close + 1)
            if (after.isNotEmpty()) {
                if (!after.startsWith(':')) return invalid()
                port = after.substring(1)
            }
            if (Validation.ip(host, Family.V6).isNotEmpty()) return invalid()
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                if (authority.indexOf(':') != colon) return invalid()
                host = authority.substring(0, colon)
                port = authority.substring(colon + 1)
            }
        }
        Validation.host(host).let { if (it.isNotEmpty()) return failed(it) }
        val line = Line()
        if (port != null) {
            if (port.isEmpty()) return invalid()
            Validation.port(port).let { if (it.isNotEmpty()) return failed(it) }
            line.port = Validation.toInt(port)?.toInt() ?: 0
        }
        line.kind = Kind.Url
        line.scheme = scheme
        line.host = if (Validation.ip(host).isEmpty()) canonicalIp(host) else Hosts.toAceHost(host)
        line.v6 = host.contains(':')
        line.path = if (path == "/") "" else path
        return line
    }

    // Xray's xdns mask reads an address without a scheme as udp://, and Go's URL parser splits a bare IPv6 at its last colon.
    private fun parseXdns(raw: String): Line {
        val text = raw.trim()
        if (text.isEmpty() || text.startsWith('#')) return Line()
        if (text.contains("://")) return parseUrl(text)
        if (text.equals("system", ignoreCase = true)) return failed(vtr(R.string.validation_resolver_xdns_system))
        val slash = text.indexOf('/')
        if (slash >= 0) {
            val head = text.substring(0, slash).replace("[", "")
            return failed(
                if (Validation.ip(head).isEmpty()) vtr(R.string.validation_resolver_xdns_range)
                else shapeMessage()
            )
        }
        if (Validation.ip(text, Family.V6).isEmpty()) return failed(vtr(R.string.validation_resolver_xdns_ipv6))
        val line = parseUrl("udp://$text")
        if (line.error.isEmpty() && Validation.ip(line.host).isNotEmpty()) return failed(shapeMessage())
        return line
    }

    private fun hostPort(host: String, v6: Boolean, port: Int): String {
        if (port <= 0) return host
        return (if (v6) "[$host]" else host) + ":" + port
    }

    private fun xdnsText(line: Line): String {
        val host = line.host.lowercase()
        if (line.scheme != "https") return line.scheme + "://" + hostPort(host, line.v6, if (line.port > 0) line.port else 53)
        val authority = if (line.v6) "[$host]" else host
        return "https://" + (if (line.port > 0) "$authority:${line.port}" else authority) + line.path
    }

    /** BuildResolvers: builds XDNS resolver addresses up to [MAX_XDNS]. */
    @JvmStatic
    @JvmOverloads
    fun build(
        source: ResolverSource,
        @Suppress("UNUSED_PARAMETER") flavor: ResolverFlavor,
        owner: String,
        @Suppress("UNUSED_PARAMETER") ctx: BuildContext = BuildContext.DEFAULT,
    ): ResolverBuild {
        val resolvers = JsonArray()
        val seen = HashSet<String>()
        fun add(value: Any, key: String) {
            if (key in seen) return
            if (resolvers.size >= MAX_XDNS) return
            seen.add(key)
            resolvers.add(value)
        }

        fun invalid(raw: String, error: String) = ResolverBuild(resolvers, "$owner: the resolver \"${raw.trim()}\" is invalid: $error")

        for (raw in source.lines) {
            val line = parseXdns(raw)
            if (line.error.isNotEmpty()) return invalid(raw, line.error)
            if (line.kind == Kind.Url) xdnsText(line).let { add(it, it) }
        }
        return ResolverBuild(resolvers, "")
    }

    /** ImportResolverLines: under an import scope the lines are trimmed, checked and capped; otherwise kept as they are. */
    @JvmStatic
    fun importLines(lines: List<String>, @Suppress("UNUSED_PARAMETER") flavor: ResolverFlavor, field: String): List<String> {
        if (!ParseDiag.active()) return lines
        val kept = ArrayList<String>()
        var truncated = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (kept.size >= MAX_IMPORT_LINES) {
                truncated = true
                break
            }
            val message = ResolverChecks.xdnsLine(line)
            if (acceptOptional(field, message, line)) kept.add(line)
        }
        if (truncated) ParseDiag.warn(field, vtr(R.string.validation_resolver_import_limit, MAX_IMPORT_LINES.toString()))
        return kept
    }

    /** XdnsResolverAddress: the address [build] gives an Xdns line; "" when the line adds none. */
    @JvmStatic
    fun xdnsAddress(line: String): String {
        val parsed = parseXdns(line)
        if (parsed.error.isNotEmpty() || parsed.kind != Kind.Url) return ""
        return xdnsText(parsed)
    }

    internal fun xdnsLineError(line: String): String = parseXdns(line).error
}

/** The resolver Checks of ResolverSource.h: "" for a usable line, otherwise one translated sentence. */
object ResolverChecks {
    @JvmStatic
    fun xdnsLine(line: String): String = ResolverSources.xdnsLineError(line)
}
