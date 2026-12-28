package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.common.DualCoreBuilder
import io.nekohasekai.sagernet.outbound.common.Multiplex
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.common.Transport
import io.nekohasekai.sagernet.outbound.common.tlsForTransport
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** Trojan (include/configs/outbounds/trojan.h, src/configs/outbounds/trojan.cpp). */
class Trojan : Outbound("trojan") {
    @JvmField var password: String = ""
    @JvmField var tls: Tls = Tls()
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

    /** Trojan::ParseFromLink (trojan.cpp): port 443 by default, TLS is not forced on, always true for a parsable URL. */
    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid) return false
        super.parseFromLink(url)
        password = if (url.password.isNotEmpty()) "${url.userName}:${url.password}" else url.userName
        if (serverPort == 0) serverPort = 443
        tls.parseFromLink(url)
        if (!tls.enabled && url.query.value("security").trim().isEmpty()) {
            ParseDiag.warn("security", vtr(R.string.validation_trojan_no_tls))
        }
        transport.parseFromLink(url)
        tls.nameFromLinkHost(server, transport.linkHost(url.query), true).let { if (it.isNotEmpty()) tls.server_name = it }
        multiplex.parseFromLink(url)
        return true
    }

    /** Trojan::ParseFromClash (trojan.cpp). */
    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "trojan") return false
        baseParseFromClash(proxy)
        password = proxy.string("password")
        tls.parseFromClash(proxy)
        tls.enabled = true
        transport.parseFromClash(proxy)
        multiplex.parseFromClash(proxy)
        return true
    }

    /** Trojan::ParseFromJson (trojan.cpp). */
    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "trojan") return false
        super.parseFromJson(obj)
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        if (obj.contains("transport")) transport.parseFromJson(obj.obj("transport"))
        if (obj.contains("multiplex")) multiplex.parseFromJson(obj.obj("multiplex"))
        return true
    }

    /** Trojan::ExportToLink (trojan.cpp): an explicit multiplex Off goes out as mux=false. */
    override fun exportToLink(): String {
        val url = LinkBuilder("trojan")
        url.host = server
        url.port = serverPort
        if (name.isNotEmpty()) url.fragment = name
        // a password missing from the link or JSON is a null QString on the desktop, which adds no user-info
        if (password.isNotEmpty()) url.setUserName(password)
        if (tls.enabled) url.addQueryItems(tls.exportToLink())
        // Without a name parseFromLink would take the host, while this profile uses the server address.
        if (tls.nameFromLinkHost(server, transport.sentHost(), true).isNotEmpty()) url.addQueryItem("sni", server)
        if (transport.type.isNotEmpty()) url.addQueryItems(transport.exportToLink(tls.enabled))
        url.addQueryItems(multiplex.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    /** Trojan::ExportToJson (trojan.cpp). */
    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "trojan"
        obj.merge(baseExportToJson())
        if (password.isNotEmpty()) obj["password"] = password
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        val transportObj = transport.exportToJson()
        if (transportObj.isNotEmpty()) obj["transport"] = transportObj
        val muxObj = multiplex.exportToJson()
        if (muxObj.isNotEmpty()) obj["multiplex"] = muxObj
        return obj
    }

    /** Trojan::Build (trojan.cpp): the quic transport drops uTLS ([tlsForTransport]). */
    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "trojan"
        obj.merge(baseBuild(ctx))
        if (password.isNotEmpty()) obj["password"] = password
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsForTransport(tlsObj, transport.type)
        val transportObj = transport.build(ctx)
        if (transportObj.isNotEmpty()) obj["transport"] = transportObj
        val muxObj = multiplex.build(ctx)
        if (muxObj.isNotEmpty()) obj["multiplex"] = muxObj
        return BuildResult(obj)
    }

    override fun buildXray(ctx: BuildContext): BuildResult {
        val entry = jsonObjectOf("address" to server, "port" to serverPort, "password" to password)
        val settings = jsonObjectOf("servers" to JsonArray.of(entry))
        return DualCoreBuilder.buildOutbound("trojan", settings, transport, tls, multiplex, dial, ctx)
    }

    /** Trojan::DisplayType (trojan.cpp). */
    override fun displayType(): String = "Trojan"

    /** Trojan::Validate (trojan.cpp). */
    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "password", Validation.required(password))
    }
}
