package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.common.DualCoreBuilder
import io.nekohasekai.sagernet.outbound.common.Multiplex
import io.nekohasekai.sagernet.outbound.common.TLS_UNSAFE_FINGERPRINT
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.common.Transport
import io.nekohasekai.sagernet.outbound.common.XrayStreamSetting
import io.nekohasekai.sagernet.outbound.common.normalizeXrayNetwork
import io.nekohasekai.sagernet.outbound.common.tlsForTransport
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.vPacketEncoding
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** vlessFlows (vless.h / xrayVless.h). */
val vlessFlows = listOf("xtls-rprx-vision", "xtls-rprx-vision-udp443")

private fun vlessImportFlow(raw: String): String {
    val value = raw.trim().lowercase()
    return if (value == "none") "" else value
}

private fun vlessImportPacketEncoding(raw: String): String {
    val value = raw.trim()
    if (value == "none") return ""
    if (value in vPacketEncoding) return value
    ParseDiag.warn("packet_encoding", vtr(R.string.validation_vmess_packet_encoding_unknown), value)
    return ""
}

private fun dropUnusableVlessFlow(v: Vless, ctx: BuildContext = BuildContext.DEFAULT) {
    if (v.flow == "xtls-rprx-vision-udp443") return
    val allowUdp443 = v.effectiveCore(ctx) == CoreType.XRAY
    val encrypted = Vless.isVlessEncrypted(v.encryption)
    if (!acceptOptional("flow", VlessChecks.vlessFlow(v.flow, v.tls.enabled, v.transport.type, allowUdp443, encrypted), v.flow)) {
        v.flow = ""
    }
}

/** The Checks of vless.h. */
object VlessChecks {
    /**
     * Validates VLESS [flow]. `xtls-rprx-vision-udp443` is Xray-only; `xtls-rprx-vision` requires TLS/REALITY or VLESS Encryption
     * over raw/TCP.
     */
    @JvmStatic
    @JvmOverloads
    fun vlessFlow(
        flow: String,
        tlsEnabled: Boolean,
        transportType: String,
        allowUdp443: Boolean = false,
        encrypted: Boolean = false,
    ): String {
        if (flow.isEmpty()) return ""
        val validTransport = transportType.isEmpty() || transportType == "tcp" || transportType == "raw"
        if (flow == "xtls-rprx-vision-udp443") {
            if (!allowUdp443) return vtr(R.string.validation_vless_flow_udp443)
            if (!(tlsEnabled || encrypted) || !validTransport) {
                return vtr(R.string.validation_vless_flow_vision)
            }
            return ""
        }
        if (flow != "xtls-rprx-vision") return Validation.oneOf(flow, listOf("xtls-rprx-vision"))
        if (!(tlsEnabled || encrypted) || !validTransport) {
            return vtr(R.string.validation_vless_flow_vision)
        }
        return ""
    }
}

/** Unified VLESS outbound supporting both sing-box and Xray-core (merging former `xrayvless`). */
class Vless : Outbound("vless") {
    @JvmField var uuid: String = ""
    @JvmField var flow: String = ""
    @JvmField var encryption: String = "none"
    @JvmField var tls: Tls = Tls()
    @JvmField var packet_encoding: String = "xudp"
    @JvmField var multiplex: Multiplex = Multiplex()
    @JvmField var transport: Transport = Transport()

    override fun supportsCoreType(): Boolean = true
    override fun effectiveCore(ctx: BuildContext): CoreType = DualCoreBuilder.resolveCore(this, ctx)
    override fun isXray(): Boolean = effectiveCore(BuildContext.DEFAULT) == CoreType.XRAY
    override fun hasTls(): Boolean = true
    override fun hasMux(): Boolean = true
    override fun hasTransport(): Boolean = true
    override fun getTls(): Tls = tls
    override fun getMux(): Multiplex = multiplex
    override fun getTransport(): Transport = transport

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid) return false
        val q = url.query
        super.parseFromLink(url)
        uuid = url.userName
        if (serverPort == 0) serverPort = 443
        flow = vlessImportFlow(q.value("flow"))
        encryption = q.value("encryption").trim().ifEmpty { "none" }
        transport.parseFromLink(url)
        tls.parseFromLink(url)
        tls.nameFromLinkHost(server, transport.linkHost(q), true).let { if (it.isNotEmpty()) tls.server_name = it }
        val packetEncoding = q.value("packetEncoding")
        packet_encoding = if (packetEncoding.isEmpty()) "xudp" else vlessImportPacketEncoding(packetEncoding)
        multiplex.parseFromLink(url)
        dropUnusableVlessFlow(this)
        return !(uuid.isEmpty() || server.isEmpty())
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "vless") return false
        baseParseFromClash(proxy)
        uuid = proxy.string("uuid")
        val clashFlow = proxy.string("flow")
        if (clashFlow.isNotEmpty()) flow = vlessImportFlow(clashFlow)
        val enc = proxy.string("encryption").trim()
        if (enc.isNotEmpty()) encryption = enc
        packet_encoding = vlessImportPacketEncoding(proxy.string("packet-encoding"))
        tls.parseFromClash(node, clashTlsOn(proxy))
        transport.parseFromClash(proxy)
        multiplex.parseFromClash(proxy)
        dropUnusableVlessFlow(this)
        return true
    }

    /**
     * Parses sing-box `type == "vless"`, legacy `type == "xrayvless"`, or normalized Xray `protocol == "vless"` JSON.
     */
    override fun parseFromJson(obj: JsonObject): Boolean {
        val t = obj.string("type")
        val isLegacyXray = t == "xrayvless"
        val isXrayProtocol = obj.string("protocol").equals("vless", ignoreCase = true)
        if (obj.isEmpty() || (t != "vless" && !isLegacyXray && !isXrayProtocol)) return false

        val src = if (isXrayProtocol && !obj.contains("server")) normalizeForParse(obj) ?: return false else obj
        super.parseFromJson(src)
        if (isLegacyXray && !src.contains("core_type")) coreType = CoreType.XRAY.value
        if (src.contains("uuid")) uuid = src.string("uuid")
        if (src.contains("flow")) flow = src.string("flow")
        if (src.contains("encryption")) encryption = src.string("encryption").ifEmpty { "none" }
        if (src.contains("packet_encoding")) packet_encoding = src.string("packet_encoding")
        if (src.contains("tls")) tls.parseFromJson(src.obj("tls"))
        if (src.contains("transport")) transport.parseFromJson(src.obj("transport"))
        if (src.contains("multiplex")) multiplex.parseFromJson(src.obj("multiplex"))
        if (src.contains("streamSettings")) parseXrayStreamSettings(src.obj("streamSettings"))
        if (ParseDiag.active()) {
            flow = vlessImportFlow(flow)
            packet_encoding = vlessImportPacketEncoding(packet_encoding)
            dropUnusableVlessFlow(this)
        }
        return true
    }

    private fun parseXrayStreamSettings(streamObj: JsonObject) {
        val stream = XrayStreamSetting()
        if (!stream.parseFromJson(streamObj)) return
        if (stream.finalmask.isNotEmpty()) transport.finalmask = stream.finalmask.copy()
        when (val net = normalizeXrayNetwork(stream.network)) {
            "raw", "", "tcp" -> transport.type = "raw"
            "ws" -> {
                transport.type = "ws"
                transport.path = stream.ws.path
                transport.host = stream.ws.host
                transport.max_early_data = stream.ws.ed
                transport.headers = ArrayList(stream.ws.headers)
            }
            "httpupgrade" -> {
                transport.type = "httpupgrade"
                transport.path = stream.httpupgrade.path
                transport.host = stream.httpupgrade.host
                transport.headers = ArrayList(stream.httpupgrade.headers)
            }
            "grpc" -> {
                transport.type = "grpc"
                transport.service_name = stream.grpc.serviceName
            }
            "xhttp" -> {
                transport.type = "xhttp"
                transport.xhttp = stream.xhttp
                transport.host = stream.xhttp.host
                transport.path = stream.xhttp.path
            }
            "kcp" -> {
                transport.type = "kcp"
                transport.kcp = stream.kcp
            }
            "xdrive" -> {
                transport.type = "xdrive"
                transport.xdrive = stream.xdrive
            }
            else -> transport.type = net
        }
        when (stream.security.lowercase()) {
            "tls" -> {
                tls.enabled = true
                tls.server_name = stream.tls.serverName
                tls.insecure = stream.tls.allowInsecure
                tls.alpn = ArrayList(stream.tls.alpn)
                if (stream.tls.fingerprint.isNotEmpty() && stream.tls.fingerprint != TLS_UNSAFE_FINGERPRINT) {
                    tls.utls.enabled = true
                    tls.utls.fingerPrint = stream.tls.fingerprint
                }
            }
            "reality" -> {
                tls.enabled = true
                tls.server_name = stream.reality.serverName
                tls.reality.enabled = true
                tls.reality.public_key = stream.reality.password
                tls.reality.short_id = stream.reality.shortId
                if (stream.reality.fingerprint.isNotEmpty()) {
                    tls.utls.enabled = true
                    tls.utls.fingerPrint = stream.reality.fingerprint
                }
            }
        }
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("vless")
        if (uuid.isNotEmpty()) url.setUserName(uuid)
        url.host = server
        url.port = serverPort
        if (name.isNotEmpty()) url.fragment = name
        url.addQueryItem("encryption", encryption.ifEmpty { "none" })
        if (flow.isNotEmpty()) url.addQueryItem("flow", flow)
        url.addQueryItems(tls.exportToLink())
        // Without a name parseFromLink would take the host, while this profile uses the server address.
        if (tls.nameFromLinkHost(server, transport.sentHost(), true).isNotEmpty()) url.addQueryItem("sni", server)
        url.addQueryItems(transport.exportToLink(tls.enabled))
        url.addQueryItems(multiplex.exportToLink())
        url.addQueryItem("packetEncoding", packet_encoding.ifEmpty { "none" })
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "vless"
        obj.merge(baseExportToJson())
        if (uuid.isNotEmpty()) obj["uuid"] = uuid
        if (flow.isNotEmpty()) obj["flow"] = flow
        if (encryption.isNotEmpty() && encryption != "none") obj["encryption"] = encryption
        obj["packet_encoding"] = packet_encoding
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        val transportObj = transport.exportToJson()
        if (transportObj.isNotEmpty()) obj["transport"] = transportObj
        val muxObj = multiplex.exportToJson()
        if (muxObj.isNotEmpty()) obj["multiplex"] = muxObj
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "vless"
        obj.merge(baseBuild(ctx))
        if (uuid.isNotEmpty()) obj["uuid"] = uuid
        if (flow.isNotEmpty()) obj["flow"] = flow
        if (encryption.isNotEmpty() && encryption != "none") obj["encryption"] = encryption
        obj["packet_encoding"] = packet_encoding
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsForTransport(tlsObj, transport.type)
        val transportObj = transport.build(ctx)
        if (transportObj.isNotEmpty()) obj["transport"] = transportObj
        val muxObj = multiplex.build(ctx)
        if (muxObj.isNotEmpty()) obj["multiplex"] = muxObj
        return BuildResult(obj)
    }

    override fun buildXray(ctx: BuildContext): BuildResult {
        val user = jsonObjectOf(
            "id" to uuid,
            "encryption" to encryption.ifEmpty { "none" },
        )
        if (flow.isNotEmpty()) user["flow"] = flow
        val vnext = jsonObjectOf("address" to server, "port" to serverPort, "users" to JsonArray.of(user))
        val settings = jsonObjectOf("vnext" to JsonArray.of(vnext))
        return DualCoreBuilder.buildOutbound("vless", settings, transport, tls, multiplex, dial, ctx, flow)
    }

    override fun displayType(): String = "VLESS"

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "uuid", Validation.required(uuid))
        issues.addIssue(Severity.Error, "encryption", validateVlessEncryption(encryption))
        val allowUdp443 = effectiveCore(ctx) == CoreType.XRAY
        val encrypted = isVlessEncrypted(encryption)
        issues.addIssue(Severity.Error, "flow", VlessChecks.vlessFlow(flow, tls.enabled, transport.type, allowUdp443, encrypted), flow)
        issues.addIssue(Severity.Error, "packet_encoding", Validation.oneOf(packet_encoding, vPacketEncoding), packet_encoding)
    }

    override fun security(): SecurityInfo {
        val info = super.security()
        if (info.level == SecurityLevel.None && isVlessEncrypted(encryption)) {
            return info.copy(label = "Encrypted", level = SecurityLevel.Secure)
        }
        return info
    }

    companion object {
        @JvmStatic
        fun isVlessEncrypted(encryption: String): Boolean {
            val trimmed = encryption.trim()
            return trimmed.isNotEmpty() && !trimmed.equals("none", ignoreCase = true)
        }

        @JvmStatic
        fun validateVlessEncryption(encryption: String): String {
            val trimmed = encryption.trim()
            if (trimmed.isEmpty() || trimmed.equals("none", ignoreCase = true)) return ""
            val parts = trimmed.split('.')
            if (parts.size < 4 || parts[0] != "mlkem768x25519plus") return vtr(R.string.validation_xray_vless_encryption_format)
            if (parts[1] != "native" && parts[1] != "xorpub" && parts[1] != "random") return vtr(R.string.validation_xray_vless_encryption_mode)
            if (parts[2] != "1rtt" && parts[2] != "0rtt") return vtr(R.string.validation_xray_vless_encryption_rtt)
            for (i in 3 until parts.size) {
                if (parts[i].length < 20) continue
                if (Validation.base64Key(parts[i], 32, true, false).isEmpty() || Validation.base64Key(parts[i], 1184, true, false).isEmpty()) continue
                return vtr(R.string.validation_xray_vless_encryption_key)
            }
            return ""
        }

        /** Normalizes an Xray `protocol == "vless"` outbound JSON object into [Vless.parseFromJson] shape. */
        @JvmStatic
        fun normalizeForParse(out: JsonObject): JsonObject? {
            if (!out.string("protocol").equals("vless", ignoreCase = true)) return null
            val settings = out.obj("settings")
            val peer = if (settings.contains("address")) settings else {
                settings.array("vnext").firstOrNull() as? JsonObject ?: return null
            }
            val user = if (peer.contains("users")) {
                peer.array("users").firstOrNull() as? JsonObject ?: JsonObject()
            } else {
                peer
            }
            val normalized = JsonObject()
            normalized["type"] = "vless"
            normalized["core_type"] = CoreType.XRAY.value
            val tag = out.string("tag")
            if (tag.isNotEmpty()) normalized["tag"] = tag
            normalized["server"] = peer.string("address")
            normalized["server_port"] = peer.int("port")
            normalized["uuid"] = user.string("id")
            val enc = user.string("encryption")
            if (enc.isNotEmpty()) normalized["encryption"] = enc
            val flow = user.string("flow")
            if (flow.isNotEmpty()) normalized["flow"] = flow
            if (out.contains("streamSettings")) normalized["streamSettings"] = out.obj("streamSettings")
            return normalized
        }
    }
}
