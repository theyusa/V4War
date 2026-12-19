package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.common.QuicFields
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.common.certificatePinsFromHex
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.jsonStringList
import io.nekohasekai.sagernet.validation.vtr

/** Hysteria v1 outbound aligned with v4war-sing-box/option/hysteria.go (`HysteriaOutboundOptions`). */
class Hysteria : Outbound("hysteria") {
    @JvmField var server_ports: MutableList<String> = ArrayList()
    @JvmField var hop_interval: String = ""
    @JvmField var up_mbps: Int = 0
    @JvmField var down_mbps: Int = 0
    @JvmField var obfs: String = ""
    /** "", "STRING", or "BASE64". */
    @JvmField var auth_type: String = ""
    @JvmField var auth: String = ""
    @JvmField var network: String = ""
    @JvmField var tls: Tls = Tls().apply {
        enabled = true
        utls.supported = false
    }
    @JvmField var quic: QuicFields = QuicFields()

    override fun hasTls(): Boolean = true
    override fun mustTls(): Boolean = true
    override fun getTls(): Tls = tls
    override fun hasQuic(): Boolean = true
    override fun getQuic(): QuicFields = quic
    override fun serverPortOptional(): Boolean = server_ports.isNotEmpty()
    override fun displayType(): String = "Hysteria"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        val q = url.query
        if (q.has("auth")) {
            auth = q.value("auth")
            if (auth.isNotEmpty()) auth_type = "STRING"
        }
        if (q.has("auth_str")) {
            auth = q.value("auth_str")
            if (auth.isNotEmpty()) auth_type = "STRING"
        }
        if (q.has("auth_base64")) {
            auth = q.value("auth_base64")
            if (auth.isNotEmpty()) auth_type = "BASE64"
        }
        if (q.has("obfsParam")) {
            obfs = q.value("obfsParam")
        } else if (q.has("obfs")) {
            val rawObfs = q.value("obfs")
            if (!rawObfs.equals("xplus", ignoreCase = true) && !rawObfs.equals("none", ignoreCase = true)) {
                obfs = rawObfs
            }
        }
        if (q.has("upmbps")) up_mbps = parseMbps(q.value("upmbps"))
        else if (q.has("up")) up_mbps = parseMbps(q.value("up"))
        if (q.has("downmbps")) down_mbps = parseMbps(q.value("downmbps"))
        else if (q.has("down")) down_mbps = parseMbps(q.value("down"))
        val rawPorts = q.value("mport").ifEmpty { q.value("ports") }
        if (rawPorts.isNotEmpty()) {
            server_ports = parsePortList(rawPorts)
        } else if (url.invalidPortOnly && url.rawPort.isNotEmpty()) {
            val parsedRanges = parseAuthorityPortRanges(url.rawPort)
            if (parsedRanges.isNotEmpty()) {
                server_ports = parsedRanges
            }
        }
        if (q.has("hop_interval")) hop_interval = q.value("hop_interval").trim()
        if (q.has("network")) network = q.value("network").trim()

        tls.parseFromLink(url)
        tls.enabled = true
        if (q.has("pinSHA256")) {
            tls.certificate_sha256 = certificatePinsFromHex(QtStrings.splitSkipEmpty(q.valueFully("pinSHA256"), ","))
        }
        quic.parseFromLink(url)
        if (serverPort == 0 && server_ports.isEmpty()) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "hysteria") return false
        baseParseFromClash(proxy)
        val authStr = proxy.string("auth-str").ifEmpty { proxy.string("auth_str") }
        val authB64 = proxy.string("auth")
        when {
            authStr.isNotEmpty() -> {
                auth_type = "STRING"
                auth = authStr
            }
            authB64.isNotEmpty() -> {
                auth_type = "BASE64"
                auth = authB64
            }
        }
        obfs = proxy.string("obfs")
        up_mbps = parseMbps(proxy.string("up"))
        down_mbps = parseMbps(proxy.string("down"))
        val ports = proxy.string("ports")
        if (ports.isNotEmpty()) server_ports = parsePortList(ports)
        val hop = proxy.string("hop-interval").ifEmpty { proxy.string("hop_interval") }
        if (hop.isNotEmpty()) hop_interval = normalizeDurationText(hop)
        tls.parseFromClash(proxy, readPin = true)
        tls.enabled = true
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "hysteria") return false
        super.parseFromJson(obj)
        if (obj.contains("server_ports")) server_ports = jsonStringList(obj["server_ports"], "server_ports")
        if (obj.contains("hop_interval")) hop_interval = obj.string("hop_interval")
        if (obj.contains("up_mbps")) up_mbps = obj.int("up_mbps")
        else if (obj.contains("up")) up_mbps = parseMbps(obj.string("up"))
        if (obj.contains("down_mbps")) down_mbps = obj.int("down_mbps")
        else if (obj.contains("down")) down_mbps = parseMbps(obj.string("down"))
        if (obj.contains("obfs")) obfs = obj.string("obfs")
        if (obj.contains("auth_str") && obj.string("auth_str").isNotEmpty()) {
            auth_type = "STRING"
            auth = obj.string("auth_str")
        } else if (obj.contains("auth") && obj.string("auth").isNotEmpty()) {
            auth_type = "BASE64"
            auth = obj.string("auth")
        }
        if (obj.contains("network")) network = obj.string("network")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        quic.parseFromJson(obj)
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("hysteria")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        url.addQueryItem("protocol", "udp")
        if (auth.isNotEmpty()) {
            if (auth_type == "BASE64") url.addQueryItem("auth_base64", auth)
            else url.addQueryItem("auth", auth)
        }
        if (obfs.isNotEmpty()) {
            url.addQueryItem("obfs", "xplus")
            url.addQueryItem("obfsParam", obfs)
        }
        if (up_mbps > 0) url.addQueryItem("upmbps", up_mbps.toString())
        if (down_mbps > 0) url.addQueryItem("downmbps", down_mbps.toString())
        if (server_ports.isNotEmpty()) url.addQueryItem("mport", server_ports.joinToString(",") { it.replace(':', '-') })
        if (hop_interval.isNotEmpty()) url.addQueryItem("hop_interval", hop_interval)
        if (network.isNotEmpty()) url.addQueryItem("network", network)
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(quic.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "hysteria"
        obj.merge(baseExportToJson())
        if (server_ports.isNotEmpty()) obj["server_ports"] = JsonValues.stringArray(server_ports)
        if (hop_interval.isNotEmpty()) obj["hop_interval"] = hop_interval
        if (up_mbps > 0) obj["up_mbps"] = up_mbps
        if (down_mbps > 0) obj["down_mbps"] = down_mbps
        if (obfs.isNotEmpty()) obj["obfs"] = obfs
        if (auth.isNotEmpty()) {
            if (auth_type == "BASE64") obj["auth"] = auth
            else obj["auth_str"] = auth
        }
        if (network.isNotEmpty()) obj["network"] = network
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.exportToJson())
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "hysteria"
        obj.merge(baseBuild(ctx))
        if (server_ports.isNotEmpty()) obj["server_ports"] = JsonValues.stringArray(server_ports)
        if (hop_interval.isNotEmpty()) obj["hop_interval"] = hop_interval
        // sing-box hysteria v1 requires non-zero up_mbps and down_mbps
        obj["up_mbps"] = if (up_mbps > 0) up_mbps else DEFAULT_V1_UP_MBPS
        obj["down_mbps"] = if (down_mbps > 0) down_mbps else DEFAULT_V1_DOWN_MBPS
        if (obfs.isNotEmpty()) obj["obfs"] = obfs
        if (auth.isNotEmpty()) {
            if (auth_type == "BASE64") obj["auth"] = auth
            else obj["auth_str"] = auth
        }
        if (network.isNotEmpty()) obj["network"] = network
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.build(ctx))
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "hop_interval", Validation.duration(hop_interval), hop_interval)
        if (auth_type == "BASE64" && auth.isNotEmpty()) {
            if (Validation.base64(auth).isNotEmpty()) {
                issues.addIssue(Severity.Error, "auth", vtr(R.string.validation_hysteria_auth_base64))
            }
        }
        if (auth_type.isEmpty() && auth.isNotEmpty()) {
            issues.addIssue(Severity.Warning, "auth_type", vtr(R.string.validation_hysteria_auth_type))
        }
    }

    companion object {
        const val DEFAULT_V1_UP_MBPS = 10
        const val DEFAULT_V1_DOWN_MBPS = 50

        internal fun parseMbps(raw: String): Int {
            val s = raw.trim()
            if (s.isEmpty()) return 0
            val match = Regex("^([0-9]+)\\s*([a-zA-Z/]*)").find(s) ?: return 0
            val value = match.groupValues[1].toIntOrNull() ?: return 0
            val unit = match.groupValues[2].lowercase()
            return when (unit) {
                "", "mbps", "m" -> value
                "gbps", "g" -> value * 1000
                "kbps", "k" -> (value / 1000).coerceAtLeast(if (value > 0) 1 else 0)
                "mb/s", "mbps/s", "mbyte", "mbytes" -> value * 8
                else -> value
            }
        }

        internal fun parsePortList(raw: String): MutableList<String> {
            val out = ArrayList<String>()
            for (token in raw.split(',', '\n')) {
                val t = token.trim()
                if (t.isEmpty()) continue
                out.add(t.replace('-', ':'))
            }
            return out
        }

        internal fun parseAuthorityPortRanges(raw: String): MutableList<String> {
            val out = ArrayList<String>()
            for (token in raw.split(',')) {
                val t = token.trim()
                if (t.isEmpty()) return ArrayList()
                val dash = t.indexOf('-')
                if (dash >= 0) {
                    val start = t.substring(0, dash).toIntOrNull() ?: return ArrayList()
                    val end = t.substring(dash + 1).toIntOrNull() ?: return ArrayList()
                    if (start !in 1..65535 || end !in 1..65535 || start > end) return ArrayList()
                    out.add("$start:$end")
                } else {
                    val single = t.toIntOrNull() ?: return ArrayList()
                    if (single !in 1..65535) return ArrayList()
                    out.add("$single:$single")
                }
            }
            return out
        }

        internal fun normalizeDurationText(raw: String): String {
            val t = raw.trim()
            if (t.isEmpty()) return ""
            return if (t.all { it in '0'..'9' }) "${t}s" else t
        }
    }
}
