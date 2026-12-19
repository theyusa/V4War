package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.common.QuicFields
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** TUIC v5 outbound aligned with v4war-sing-box/option/tuic.go (`TUICOutboundOptions`). */
class Tuic : Outbound("tuic") {
    @JvmField var uuid: String = ""
    @JvmField var password: String = ""
    /** "", "cubic", "new_reno", or "bbr". */
    @JvmField var congestion_control: String = ""
    /** "", "native", or "quic". */
    @JvmField var udp_relay_mode: String = ""
    @JvmField var udp_over_stream: Boolean = false
    @JvmField var zero_rtt_handshake: Boolean = false
    @JvmField var heartbeat: String = ""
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
    override fun displayType(): String = "TUIC"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        val (parsedUuid, parsedPassword) = url.userInfoPair()
        uuid = parsedUuid
        password = parsedPassword
        val q = url.query
        if (q.has("congestion_control")) congestion_control = q.value("congestion_control").trim().lowercase()
        if (q.has("udp_relay_mode")) udp_relay_mode = q.value("udp_relay_mode").trim().lowercase()
        if (q.has("udp_over_stream")) {
            udp_over_stream = q.value("udp_over_stream") == "true" || q.value("udp_over_stream") == "1"
        }
        if (q.has("zero_rtt_handshake")) {
            zero_rtt_handshake = q.value("zero_rtt_handshake") == "true" || q.value("zero_rtt_handshake") == "1"
        } else if (q.has("reduce_rtt")) {
            zero_rtt_handshake = q.value("reduce_rtt") == "true" || q.value("reduce_rtt") == "1"
        }
        if (q.has("heartbeat")) heartbeat = q.value("heartbeat").trim()
        if (q.has("network")) network = q.value("network").trim()

        tls.parseFromLink(url)
        tls.enabled = true
        quic.parseFromLink(url)
        if (serverPort == 0) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "tuic") return false
        baseParseFromClash(proxy)
        uuid = proxy.string("uuid")
        password = proxy.string("password")
        val cc = proxy.string("congestion-controller").ifEmpty { proxy.string("congestion_control") }.trim().lowercase()
        if (cc.isNotEmpty()) congestion_control = cc
        val mode = proxy.string("udp-relay-mode").ifEmpty { proxy.string("udp_relay_mode") }.trim().lowercase()
        if (mode.isNotEmpty()) udp_relay_mode = mode
        udp_over_stream = proxy.bool("udp-over-stream") || proxy.bool("udp_over_stream")
        zero_rtt_handshake = proxy.bool("reduce-rtt") || proxy.bool("zero_rtt_handshake")
        val hb = proxy.string("heartbeat-interval").ifEmpty { proxy.string("heartbeat") }.trim()
        if (hb.isNotEmpty()) {
            heartbeat = if (hb.all { it in '0'..'9' }) "${hb}ms" else hb
        }
        tls.parseFromClash(proxy, readPin = true)
        if (proxy.bool("disable-sni")) tls.disable_sni = true
        tls.enabled = true
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "tuic") return false
        super.parseFromJson(obj)
        if (obj.contains("uuid")) uuid = obj.string("uuid")
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("congestion_control")) congestion_control = obj.string("congestion_control").trim().lowercase()
        if (obj.contains("udp_relay_mode")) udp_relay_mode = obj.string("udp_relay_mode").trim().lowercase()
        if (obj.contains("udp_over_stream")) udp_over_stream = obj.bool("udp_over_stream")
        if (obj.contains("zero_rtt_handshake")) zero_rtt_handshake = obj.bool("zero_rtt_handshake")
        if (obj.contains("heartbeat")) heartbeat = obj.string("heartbeat")
        if (obj.contains("network")) network = obj.string("network")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        quic.parseFromJson(obj)
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("tuic")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        if (uuid.isNotEmpty()) url.setUserName(uuid)
        if (password.isNotEmpty()) url.setPassword(password)
        if (congestion_control.isNotEmpty()) url.addQueryItem("congestion_control", congestion_control)
        if (udp_relay_mode.isNotEmpty()) url.addQueryItem("udp_relay_mode", udp_relay_mode)
        if (udp_over_stream) url.addQueryItem("udp_over_stream", "true")
        if (zero_rtt_handshake) url.addQueryItem("reduce_rtt", "1")
        if (heartbeat.isNotEmpty()) url.addQueryItem("heartbeat", heartbeat)
        if (network.isNotEmpty()) url.addQueryItem("network", network)
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(quic.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "tuic"
        obj.merge(baseExportToJson())
        if (uuid.isNotEmpty()) obj["uuid"] = uuid
        if (password.isNotEmpty()) obj["password"] = password
        if (congestion_control.isNotEmpty()) obj["congestion_control"] = congestion_control
        if (udp_relay_mode.isNotEmpty()) obj["udp_relay_mode"] = udp_relay_mode
        if (udp_over_stream) obj["udp_over_stream"] = true
        if (zero_rtt_handshake) obj["zero_rtt_handshake"] = true
        if (heartbeat.isNotEmpty()) obj["heartbeat"] = heartbeat
        if (network.isNotEmpty()) obj["network"] = network
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.exportToJson())
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "tuic"
        obj.merge(baseBuild(ctx))
        if (uuid.isNotEmpty()) obj["uuid"] = uuid
        if (password.isNotEmpty()) obj["password"] = password
        if (congestion_control.isNotEmpty()) obj["congestion_control"] = congestion_control
        if (udp_relay_mode.isNotEmpty()) obj["udp_relay_mode"] = udp_relay_mode
        if (udp_over_stream) obj["udp_over_stream"] = true
        if (zero_rtt_handshake) obj["zero_rtt_handshake"] = true
        if (heartbeat.isNotEmpty()) obj["heartbeat"] = heartbeat
        if (network.isNotEmpty()) obj["network"] = network
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        obj.merge(quic.build(ctx))
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (uuid.isBlank()) {
            issues.addIssue(Severity.Error, "uuid", vtr(R.string.validation_tuic_v4))
        }
        issues.addIssue(Severity.Error, "heartbeat", Validation.duration(heartbeat), heartbeat)
    }
}
