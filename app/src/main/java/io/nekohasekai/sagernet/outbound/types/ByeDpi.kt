package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.config.directDomainResolver
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** Native CIADPI strategy outbound supplied by the V4War sing-box core. */
class ByeDpi : Outbound("byedpi") {
    @JvmField var args: String = ""

    override fun hasServerEndpoint(): Boolean = false
    override fun displayType(): String = "ByeDPI"
    override fun security(): SecurityInfo = SecurityInfo()

    override fun displayAddress(): String =
        args.trim().lineSequence().firstOrNull()?.take(48)?.takeIf { it.isNotEmpty() } ?: "ByeDPI"

    override fun parseFromLink(link: String): Boolean {
        val trimmed = link.trim()
        if (!trimmed.startsWith("byedpi://", ignoreCase = true)) return false
        val url = LinkParser.parse(trimmed)
        if (!url.isValid && !url.invalidPortOnly) return false
        url.fragment?.let { name = it }
        dial.parseFromLink(url)
        val q = url.query
        args = q.valueFully("args").ifEmpty { q.valueFully("cmd") }.trim()
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("byedpi")
        if (name.isNotEmpty()) url.fragment = name
        if (args.isNotBlank()) url.addQueryItem("args", args.trim())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "byedpi") return false
        super.parseFromJson(obj)
        if (obj.contains("args")) args = obj.string("args")
        return true
    }

    override fun exportToJson(): JsonObject = JsonObject().apply {
        this["type"] = "byedpi"
        merge(baseExportToJson())
        if (args.isNotBlank()) this["args"] = args.trim()
    }

    override fun build(ctx: BuildContext): BuildResult = JsonObject().let { obj ->
        obj["type"] = "byedpi"
        obj.merge(baseBuild(ctx))
        if (args.isNotBlank()) obj["args"] = args.trim()
        // ByeDPI dials destinations directly over the local interface; prefer IPv4 when unset
        // so IPv4-only Wi-Fi with vpn_ipv6=true does not hit IPv6 network-unreachable stalls.
        if (!obj.contains("domain_resolver") && ctx.defaultDomainStrategy.isBlank()) {
            obj["domain_resolver"] = directDomainResolver(ctx).apply {
                if (string("strategy").isBlank()) this["strategy"] = "prefer_ipv4"
            }
        }
        BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        val err = validateArgsSyntax(args)
        if (err.isNotEmpty()) {
            issues.addIssue(Severity.Error, "args", err, args)
        }
    }

    companion object {
        private val LISTENER_LONG_FLAGS = setOf("ip", "port", "daemon", "pidfile", "http-connect", "transparent")
        private val LISTENER_SHORT_FLAGS = setOf('i', 'p', 'D', 'w', 'G', 'E')

        fun validateArgsSyntax(raw: String): String {
            if (raw.isBlank()) return ""
            val tokens = ArrayList<String>()
            val cur = StringBuilder()
            var quote = '\u0000'
            var escaped = false
            var active = false
            for (ch in raw) {
                if (escaped) {
                    cur.append(ch)
                    escaped = false
                    active = true
                    continue
                }
                if (ch == '\\' && quote != '\'') {
                    escaped = true
                    active = true
                    continue
                }
                if (quote != '\u0000') {
                    if (ch == quote) quote = '\u0000' else cur.append(ch)
                    active = true
                    continue
                }
                if (ch == '\'' || ch == '"') {
                    quote = ch
                    active = true
                    continue
                }
                if (ch.isWhitespace()) {
                    if (active) {
                        tokens.add(cur.toString())
                        cur.setLength(0)
                        active = false
                    }
                    continue
                }
                cur.append(ch)
                active = true
            }
            if (escaped || quote != '\u0000') {
                return vtr(R.string.validation_byedpi_syntax)
            }
            if (active) tokens.add(cur.toString())

            for (tok in tokens) {
                if (tok.startsWith("--")) {
                    val name = tok.substring(2).substringBefore('=')
                    if (name in LISTENER_LONG_FLAGS) {
                        return vtr(R.string.validation_byedpi_listener_flag)
                    }
                } else if (tok.startsWith("-") && tok.length >= 2 && !tok[1].isDigit()) {
                    for (c in tok.substring(1)) {
                        if (c in "ALuyBKHVRsdoqfntlOQeMrmagWj") break
                        if (c in LISTENER_SHORT_FLAGS) {
                            return vtr(R.string.validation_byedpi_listener_flag)
                        }
                    }
                }
            }
            return ""
        }
    }
}
