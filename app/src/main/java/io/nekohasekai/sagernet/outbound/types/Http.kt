package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.addIssue

/** HTTP / HTTPS proxy outbound aligned with v4war-sing-box/option/simple.go (`HTTPOutboundOptions`). */
class Http : Outbound("http") {
    @JvmField var username: String = ""
    @JvmField var password: String = ""
    @JvmField var path: String = ""
    /** Alternating header name / value lines, matching Transport.headers UI format. */
    @JvmField var headers: MutableList<String> = ArrayList()
    @JvmField var tls: Tls = Tls()

    override fun hasTls(): Boolean = true
    override fun getTls(): Tls = tls
    override fun displayType(): String = if (tls.enabled) "HTTPS" else "HTTP"

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        username = url.userName
        password = url.password
        if (url.path.isNotEmpty() && url.path != "/") path = url.path
        val rawHeaders = url.query.valueFully("headers")
        if (rawHeaders.isNotEmpty()) {
            val parsed = ArrayList<String>()
            for (line in rawHeaders.split('\n')) {
                val sep = line.indexOf(':')
                if (sep <= 0) continue
                val k = line.substring(0, sep).trim()
                val v = line.substring(sep + 1).trim()
                if (k.isNotEmpty()) {
                    parsed.add(k)
                    parsed.add(v)
                }
            }
            if (parsed.isNotEmpty()) headers = parsed
        }
        val isHttps = url.scheme.equals("https", ignoreCase = true)
        tls.parseFromLink(url)
        if (isHttps) tls.enabled = true
        if (serverPort == 0) serverPort = if (tls.enabled) 443 else 80
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "http") return false
        baseParseFromClash(proxy)
        username = proxy.string("username")
        password = proxy.string("password")
        val hdrs = proxy.stringMap("headers")
        if (hdrs.isNotEmpty()) {
            headers = ArrayList<String>().apply {
                for ((k, v) in hdrs) {
                    add(k)
                    add(v)
                }
            }
        }
        tls.parseFromClash(proxy, readPin = proxy.bool("tls"))
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "http") return false
        super.parseFromJson(obj)
        if (obj.contains("username")) username = obj.string("username")
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("path")) path = obj.string("path")
        if (obj.isObject("headers")) {
            val hObj = obj.obj("headers")
            val parsed = ArrayList<String>()
            for (k in hObj.keys()) {
                val raw = hObj[k]
                val v = when (raw) {
                    is String -> raw
                    is JsonArray -> raw.firstOrNull()?.toString() ?: ""
                    else -> raw?.toString() ?: ""
                }
                if (k.isNotEmpty()) {
                    parsed.add(k)
                    parsed.add(v)
                }
            }
            headers = parsed
        }
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder(if (tls.enabled) "https" else "http")
        url.host = server
        url.port = if (serverPort > 0) serverPort else if (tls.enabled) 443 else 80
        if (name.isNotEmpty()) url.fragment = name
        if (username.isNotEmpty()) url.setUserName(username)
        if (password.isNotEmpty()) url.setPassword(password)
        if (path.isNotEmpty() && path != "/") url.path = path
        if (headers.isNotEmpty()) {
            val headerLines = ArrayList<String>()
            var i = 0
            while (i + 1 < headers.size) {
                val k = headers[i].trim()
                val v = headers[i + 1].trim()
                if (k.isNotEmpty()) headerLines.add("$k: $v")
                i += 2
            }
            if (headerLines.isNotEmpty()) url.addQueryItem("headers", headerLines.joinToString("\n"))
        }
        if (tls.enabled) url.addQueryItems(tls.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    private fun buildHeadersJson(): JsonObject {
        val hObj = JsonObject()
        var i = 0
        while (i + 1 < headers.size) {
            val k = headers[i].trim()
            val v = headers[i + 1].trim()
            if (k.isNotEmpty()) hObj[k] = v
            i += 2
        }
        return hObj
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "http"
        obj.merge(baseExportToJson())
        if (username.isNotEmpty()) obj["username"] = username
        if (password.isNotEmpty()) obj["password"] = password
        if (path.isNotEmpty()) obj["path"] = path
        val hObj = buildHeadersJson()
        if (hObj.isNotEmpty()) obj["headers"] = hObj
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "http"
        obj.merge(baseBuild(ctx))
        if (username.isNotEmpty()) obj["username"] = username
        if (password.isNotEmpty()) obj["password"] = password
        if (path.isNotEmpty()) obj["path"] = path
        val hObj = buildHeadersJson()
        if (hObj.isNotEmpty()) obj["headers"] = hObj
        val tlsObj = tls.build(ctx)
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (password.isNotEmpty() && username.isEmpty()) {
            issues.addIssue(Severity.Warning, "username", "HTTP password set without username")
        }
    }
}
