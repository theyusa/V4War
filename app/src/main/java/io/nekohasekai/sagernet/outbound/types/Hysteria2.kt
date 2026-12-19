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

/** Hysteria2 outbound aligned with v4war-sing-box/option/hysteria2.go (`Hysteria2OutboundOptions`). */
class Hysteria2 : Outbound("hysteria2") {
    @JvmField var server_ports: MutableList<String> = ArrayList()
    @JvmField var hop_interval: String = ""
    @JvmField var hop_interval_max: String = ""
    @JvmField var up_mbps: Int = 0
    @JvmField var down_mbps: Int = 0
    /** "", "salamander", or "gecko". */
    @JvmField var obfs_type: String = ""
    @JvmField var obfs_password: String = ""
    @JvmField var min_packet_size: Int = 0
    @JvmField var max_packet_size: Int = 0
    @JvmField var password: String = ""
    @JvmField var network: String = ""
    /** "", "standard", "conservative", or "aggressive". */
    @JvmField var bbr_profile: String = ""
    @JvmField var brutal_debug: Boolean = false
    @JvmField var disable_chrome_parrot: Boolean = false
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
    override fun displayType(): String = "Hysteria2"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        password = when {
            url.password.isNotEmpty() -> "${url.userName}:${url.password}"
            else -> url.userName
        }
        val q = url.query
        if (q.has("obfs")) {
            val t = q.value("obfs").trim().lowercase()
            if (t == "salamander" || t == "gecko") obfs_type = t
        }
        if (q.has("obfs-password")) obfs_password = q.value("obfs-password")
        else if (q.has("obfs_password")) obfs_password = q.value("obfs_password")
        if (q.has("min_packet_size")) min_packet_size = QtStrings.toInt(q.value("min_packet_size"))
        if (q.has("max_packet_size")) max_packet_size = QtStrings.toInt(q.value("max_packet_size"))
        if (q.has("upmbps")) up_mbps = Hysteria.parseMbps(q.value("upmbps"))
        else if (q.has("up")) up_mbps = Hysteria.parseMbps(q.value("up"))
        if (q.has("downmbps")) down_mbps = Hysteria.parseMbps(q.value("downmbps"))
        else if (q.has("down")) down_mbps = Hysteria.parseMbps(q.value("down"))
        val rawPorts = q.value("mport").ifEmpty { q.value("ports") }
        if (rawPorts.isNotEmpty()) {
            server_ports = Hysteria.parsePortList(rawPorts)
        } else if (url.invalidPortOnly && url.rawPort.isNotEmpty()) {
            val parsedRanges = Hysteria.parseAuthorityPortRanges(url.rawPort)
            if (parsedRanges.isNotEmpty()) {
                server_ports = parsedRanges
            }
        }
        if (q.has("hop_interval")) hop_interval = q.value("hop_interval").trim()
        if (q.has("hop_interval_max")) hop_interval_max = q.value("hop_interval_max").trim()
        if (q.has("bbr_profile")) bbr_profile = q.value("bbr_profile").trim().lowercase()
        if (q.has("brutal_debug")) brutal_debug = q.value("brutal_debug") == "true" || q.value("brutal_debug") == "1"
        if (q.has("disable_chrome_parrot")) {
            disable_chrome_parrot = q.value("disable_chrome_parrot") == "true" || q.value("disable_chrome_parrot") == "1"
        }
        if (q.has("network")) network = q.value("network").trim()

        tls.parseFromLink(url)
        tls.enabled = true
        if (q.has("pinSHA256")) {
            val pins = QtStrings.splitSkipEmpty(q.valueFully("pinSHA256"), ",").map { it.replace("-", "") }
            tls.certificate_sha256 = certificatePinsFromHex(pins)
        }
        quic.parseFromLink(url)
        if (serverPort == 0 && server_ports.isEmpty()) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "hysteria2") return false
        baseParseFromClash(proxy)
        password = proxy.string("password")
        val obfsVal = proxy.string("obfs").trim().lowercase()
        if (obfsVal == "salamander" || obfsVal == "gecko") {
            obfs_type = obfsVal
            obfs_password = proxy.string("obfs-password").ifEmpty { proxy.string("obfs_password") }
        }
        up_mbps = Hysteria.parseMbps(proxy.string("up"))
        down_mbps = Hysteria.parseMbps(proxy.string("down"))
        val ports = proxy.string("ports")
        if (ports.isNotEmpty()) server_ports = Hysteria.parsePortList(ports)
        val hop = proxy.string("hop-interval").ifEmpty { proxy.string("hop_interval") }
        if (hop.isNotEmpty()) hop_interval = Hysteria.normalizeDurationText(hop)
        tls.parseFromClash(proxy, readPin = true)
        tls.enabled = true
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "hysteria2") return false
        super.parseFromJson(obj)
        if (obj.contains("server_ports")) server_ports = jsonStringList(obj["server_ports"], "server_ports")
        if (obj.contains("hop_interval")) hop_interval = obj.string("hop_interval")
        if (obj.contains("hop_interval_max")) hop_interval_max = obj.string("hop_interval_max")
        if (obj.contains("up_mbps")) up_mbps = obj.int("up_mbps")
        if (obj.contains("down_mbps")) down_mbps = obj.int("down_mbps")
        if (obj.isObject("obfs")) {
            val obfsObj = obj.obj("obfs")
            obfs_type = obfsObj.string("type").trim().lowercase()
            obfs_password = obfsObj.string("password")
            if (obfsObj.contains("min_packet_size")) min_packet_size = obfsObj.int("min_packet_size")
            if (obfsObj.contains("max_packet_size")) max_packet_size = obfsObj.int("max_packet_size")
        }
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("network")) network = obj.string("network")
        if (obj.contains("bbr_profile")) bbr_profile = obj.string("bbr_profile").trim().lowercase()
        if (obj.contains("brutal_debug")) brutal_debug = obj.bool("brutal_debug")
        if (obj.contains("disable_chrome_parrot")) disable_chrome_parrot = obj.bool("disable_chrome_parrot")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        quic.parseFromJson(obj)
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("hy2")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        if (password.isNotEmpty()) url.setUserName(password)
        if (obfs_type.isNotEmpty() && obfs_password.isNotEmpty()) {
            url.addQueryItem("obfs", obfs_type)
            url.addQueryItem("obfs-password", obfs_password)
            if (obfs_type == "gecko") {
                if (min_packet_size > 0) url.addQueryItem("min_packet_size", min_packet_size.toString())
                if (max_packet_size > 0) url.addQueryItem("max_packet_size", max_packet_size.toString())
            }
        }
        if (up_mbps > 0) url.addQueryItem("upmbps", up_mbps.toString())
        if (down_mbps > 0) url.addQueryItem("downmbps", down_mbps.toString())
        if (server_ports.isNotEmpty()) url.addQueryItem("mport", server_ports.joinToString(",") { it.replace(':', '-') })
        if (hop_interval.isNotEmpty()) url.addQueryItem("hop_interval", hop_interval)
        if (hop_interval_max.isNotEmpty()) url.addQueryItem("hop_interval_max", hop_interval_max)
        if (bbr_profile.isNotEmpty()) url.addQueryItem("bbr_profile", bbr_profile)
        if (brutal_debug) url.addQueryItem("brutal_debug", "true")
        if (disable_chrome_parrot) url.addQueryItem("disable_chrome_parrot", "true")
        if (network.isNotEmpty()) url.addQueryItem("network", network)
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(quic.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    private fun buildObfsJson(): JsonObject? {
        if (obfs_type.isEmpty() || obfs_password.isEmpty()) return null
        val obfsObj = JsonObject()
        obfsObj["type"] = obfs_type
        obfsObj["password"] = obfs_password
        if (obfs_type == "gecko") {
            if (min_packet_size > 0) obfsObj["min_packet_size"] = min_packet_size
            if (max_packet_size > 0) obfsObj["max_packet_size"] = max_packet_size
        }
        return obfsObj
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "hysteria2"
        obj.merge(baseExportToJson())
        if (server_ports.isNotEmpty()) obj["server_ports"] = JsonValues.stringArray(server_ports)
        if (hop_interval.isNotEmpty()) obj["hop_interval"] = hop_interval
        if (hop_interval_max.isNotEmpty()) obj["hop_interval_max"] = hop_interval_max
        if (up_mbps > 0) obj["up_mbps"] = up_mbps
        if (down_mbps > 0) obj["down_mbps"] = down_mbps
        buildObfsJson()?.let { obj["obfs"] = it }
        if (password.isNotEmpty()) obj["password"] = password
        if (network.isNotEmpty()) obj["network"] = network
        if (bbr_profile.isNotEmpty()) obj["bbr_profile"] = bbr_profile
        if (brutal_debug) obj["brutal_debug"] = true
        if (disable_chrome_parrot) obj["disable_chrome_parrot"] = true
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.exportToJson())
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "hysteria2"
        obj.merge(baseBuild(ctx))
        if (server_ports.isNotEmpty()) obj["server_ports"] = JsonValues.stringArray(server_ports)
        if (hop_interval.isNotEmpty()) obj["hop_interval"] = hop_interval
        if (hop_interval_max.isNotEmpty()) obj["hop_interval_max"] = hop_interval_max
        if (up_mbps > 0) obj["up_mbps"] = up_mbps
        if (down_mbps > 0) obj["down_mbps"] = down_mbps
        buildObfsJson()?.let { obj["obfs"] = it }
        if (password.isNotEmpty()) obj["password"] = password
        if (network.isNotEmpty()) obj["network"] = network
        if (bbr_profile.isNotEmpty()) obj["bbr_profile"] = bbr_profile
        if (brutal_debug) obj["brutal_debug"] = true
        if (disable_chrome_parrot) obj["disable_chrome_parrot"] = true
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.build(ctx))
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "hop_interval", Validation.duration(hop_interval), hop_interval)
        issues.addIssue(Severity.Error, "hop_interval_max", Validation.duration(hop_interval_max), hop_interval_max)
        if (obfs_type.isNotEmpty() && obfs_password.isEmpty()) {
            issues.addIssue(Severity.Warning, "obfs_password", vtr(R.string.validation_hysteria_obfs_password))
        }
        if (obfs_type == "gecko") {
            if (min_packet_size < 0 || min_packet_size > 2048 || max_packet_size < 0 || max_packet_size > 2048) {
                issues.addIssue(Severity.Error, "min_packet_size", vtr(R.string.validation_hysteria_gecko_range))
            } else {
                val effectiveMin = if (min_packet_size > 0) min_packet_size else 512
                val effectiveMax = if (max_packet_size > 0) max_packet_size else 1200
                if (effectiveMin > effectiveMax) {
                    issues.addIssue(Severity.Error, "min_packet_size", vtr(R.string.validation_hysteria_gecko_order))
                }
            }
        }
    }
}
