package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** ShadowTLS outbound aligned with v4war-sing-box/option/shadowtls.go (`ShadowTLSOutboundOptions`). */
class ShadowTls : Outbound("shadowtls") {
    @JvmField var version: Int = 3
    @JvmField var password: String = ""
    @JvmField var tls: Tls = Tls().apply { enabled = true }

    override fun hasTls(): Boolean = true
    override fun mustTls(): Boolean = true
    override fun getTls(): Tls = tls
    override fun displayType(): String = "ShadowTLS"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        val q = url.query
        if (q.has("version")) {
            val v = QtStrings.toInt(q.value("version"))
            if (v in 1..3) version = v
        }
        val rawUser = url.userName
        val decodedJson = if (rawUser.isNotEmpty() && url.password.isEmpty()) {
            val decoded = Base64Strict.decodeToString(rawUser)
            if (decoded.trimStart().startsWith("{")) JsonInput.parseObject(decoded) else JsonObject()
        } else {
            JsonObject()
        }
        if (decodedJson.isNotEmpty()) {
            if (decodedJson.contains("version")) {
                val v = decodedJson.int("version")
                if (v in 1..3) version = v
            }
            if (decodedJson.contains("password")) password = decodedJson.string("password")
            if (decodedJson.contains("host")) tls.server_name = decodedJson.string("host")
            if (decodedJson.contains("sni")) tls.server_name = decodedJson.string("sni")
        } else {
            password = when {
                url.password.isNotEmpty() -> "${url.userName}:${url.password}"
                else -> url.userName
            }
        }
        tls.parseFromLink(url)
        tls.enabled = true
        if (serverPort == 0) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "shadowtls") return false
        baseParseFromClash(proxy)
        val v = proxy.int("version")
        if (v in 1..3) version = v
        password = proxy.string("password")
        tls.parseFromClash(proxy, readPin = true)
        tls.enabled = true
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "shadowtls") return false
        super.parseFromJson(obj)
        if (obj.contains("version")) {
            val v = obj.int("version")
            if (v in 1..3) version = v
        }
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("shadowtls")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        if (password.isNotEmpty()) url.setUserName(password)
        url.addQueryItem("version", version.toString())
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "shadowtls"
        obj.merge(baseExportToJson())
        obj["version"] = version
        if (password.isNotEmpty()) obj["password"] = password
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "shadowtls"
        obj.merge(baseBuild(ctx))
        obj["version"] = version
        if (password.isNotEmpty()) obj["password"] = password
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (version !in 1..3) {
            issues.addIssue(Severity.Error, "version", vtr(R.string.validation_shadowtls_version), version.toString())
        }
        if (version >= 2 && password.isEmpty()) {
            issues.addIssue(Severity.Error, "password", vtr(R.string.validation_shadowtls_password))
        }
    }
}
