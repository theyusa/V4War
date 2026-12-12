package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue

/** AnyTLS outbound aligned with v4war-sing-box/option/anytls.go (`AnyTLSOutboundOptions`). */
class AnyTls : Outbound("anytls") {
    @JvmField var password: String = ""
    @JvmField var idle_session_check_interval: String = ""
    @JvmField var idle_session_timeout: String = ""
    @JvmField var min_idle_session: Int = 0
    @JvmField var client_metadata: String = ""
    @JvmField var tls: Tls = Tls().apply { enabled = true }

    override fun hasTls(): Boolean = true
    override fun mustTls(): Boolean = true
    override fun getTls(): Tls = tls
    override fun displayType(): String = "AnyTLS"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        password = when {
            url.password.isNotEmpty() -> "${url.userName}:${url.password}"
            else -> url.userName
        }
        val q = url.query
        if (q.has("idle_session_check_interval")) {
            idle_session_check_interval = q.value("idle_session_check_interval").trim()
        }
        if (q.has("idle_session_timeout")) {
            idle_session_timeout = q.value("idle_session_timeout").trim()
        }
        if (q.has("min_idle_session")) {
            min_idle_session = QtStrings.toInt(q.value("min_idle_session"))
        }
        if (q.has("client_metadata")) {
            client_metadata = q.value("client_metadata")
        }
        tls.parseFromLink(url)
        tls.enabled = true
        if (serverPort == 0) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "anytls") return false
        baseParseFromClash(proxy)
        password = proxy.string("password")
        val checkInterval = proxy.string("idle-session-check-interval").ifEmpty { proxy.string("idle_session_check_interval") }
        if (checkInterval.isNotEmpty()) idle_session_check_interval = Hysteria.normalizeDurationText(checkInterval)
        val timeout = proxy.string("idle-session-timeout").ifEmpty { proxy.string("idle_session_timeout") }
        if (timeout.isNotEmpty()) idle_session_timeout = Hysteria.normalizeDurationText(timeout)
        val minIdle = proxy.int("min-idle-session").let { if (it > 0) it else proxy.int("min_idle_session") }
        if (minIdle > 0) min_idle_session = minIdle
        tls.parseFromClash(proxy, readPin = true)
        tls.enabled = true
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "anytls") return false
        super.parseFromJson(obj)
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("idle_session_check_interval")) idle_session_check_interval = obj.string("idle_session_check_interval")
        if (obj.contains("idle_session_timeout")) idle_session_timeout = obj.string("idle_session_timeout")
        if (obj.contains("min_idle_session")) min_idle_session = obj.int("min_idle_session")
        if (obj.contains("client_metadata")) client_metadata = obj.string("client_metadata")
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("anytls")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        if (password.isNotEmpty()) url.setUserName(password)
        if (idle_session_check_interval.isNotEmpty()) url.addQueryItem("idle_session_check_interval", idle_session_check_interval)
        if (idle_session_timeout.isNotEmpty()) url.addQueryItem("idle_session_timeout", idle_session_timeout)
        if (min_idle_session > 0) url.addQueryItem("min_idle_session", min_idle_session.toString())
        if (client_metadata.isNotEmpty()) url.addQueryItem("client_metadata", client_metadata)
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "anytls"
        obj.merge(baseExportToJson())
        if (password.isNotEmpty()) obj["password"] = password
        if (idle_session_check_interval.isNotEmpty()) obj["idle_session_check_interval"] = idle_session_check_interval
        if (idle_session_timeout.isNotEmpty()) obj["idle_session_timeout"] = idle_session_timeout
        if (min_idle_session > 0) obj["min_idle_session"] = min_idle_session
        if (client_metadata.isNotEmpty()) obj["client_metadata"] = client_metadata
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "anytls"
        obj.merge(baseBuild(ctx))
        if (password.isNotEmpty()) obj["password"] = password
        if (idle_session_check_interval.isNotEmpty()) obj["idle_session_check_interval"] = idle_session_check_interval
        if (idle_session_timeout.isNotEmpty()) obj["idle_session_timeout"] = idle_session_timeout
        if (min_idle_session > 0) obj["min_idle_session"] = min_idle_session
        if (client_metadata.isNotEmpty()) obj["client_metadata"] = client_metadata
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "password", Validation.required(password))
        issues.addIssue(Severity.Error, "idle_session_check_interval", Validation.duration(idle_session_check_interval), idle_session_check_interval)
        issues.addIssue(Severity.Error, "idle_session_timeout", Validation.duration(idle_session_timeout), idle_session_timeout)
    }
}
