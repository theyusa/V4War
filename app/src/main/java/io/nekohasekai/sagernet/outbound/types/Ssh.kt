package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.jsonStringList

/** SSH outbound aligned with v4war-sing-box/option/ssh.go (`SSHOutboundOptions`). */
class Ssh : Outbound("ssh") {
    @JvmField var user: String = ""
    @JvmField var password: String = ""
    @JvmField var private_key: MutableList<String> = ArrayList()
    @JvmField var private_key_path: String = ""
    @JvmField var private_key_passphrase: String = ""
    @JvmField var host_key: MutableList<String> = ArrayList()
    @JvmField var host_key_algorithms: MutableList<String> = ArrayList()
    @JvmField var client_version: String = ""
    @JvmField var cipher: MutableList<String> = ArrayList()
    @JvmField var mac: MutableList<String> = ArrayList()
    @JvmField var kex_algorithm: MutableList<String> = ArrayList()

    override fun displayType(): String = "SSH"
    override fun security(): SecurityInfo = SecurityInfo("SSH", "", SecurityLevel.Secure)

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        user = url.userName
        password = url.password
        val q = url.query
        if (q.has("private_key")) {
            val raw = q.valueFully("private_key")
            val decoded = if (raw.contains("-----BEGIN")) raw else Base64Strict.decodeToString(raw).ifEmpty { raw }
            private_key = decoded.split('\n').map { it.trimEnd('\r') }.filterTo(ArrayList()) { it.isNotEmpty() }
        }
        if (q.has("private_key_path")) private_key_path = q.value("private_key_path")
        if (q.has("private_key_passphrase")) private_key_passphrase = q.value("private_key_passphrase")
        if (q.has("host_key")) {
            host_key = QtStrings.splitSkipEmpty(q.valueFully("host_key"), ",").mapTo(ArrayList()) { item ->
                val trimmed = item.trim()
                if (trimmed.contains(' ')) trimmed else Base64Strict.decodeToString(trimmed).ifEmpty { trimmed }
            }
        }
        if (q.has("host_key_algorithms")) {
            host_key_algorithms = QtStrings.splitSkipEmpty(q.value("host_key_algorithms"), ",")
        }
        if (q.has("client_version")) client_version = q.value("client_version")
        if (q.has("cipher")) cipher = QtStrings.splitSkipEmpty(q.value("cipher"), ",")
        if (q.has("mac")) mac = QtStrings.splitSkipEmpty(q.value("mac"), ",")
        if (q.has("kex_algorithm")) kex_algorithm = QtStrings.splitSkipEmpty(q.value("kex_algorithm"), ",")
        if (serverPort == 0) serverPort = 22
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "ssh") return false
        baseParseFromClash(proxy)
        user = proxy.string("username").ifEmpty { proxy.string("user") }
        password = proxy.string("password")
        val pk = proxy.string("private-key").ifEmpty { proxy.string("private_key") }
        if (pk.isNotEmpty()) {
            private_key = pk.split('\n').map { it.trimEnd('\r') }.filterTo(ArrayList()) { it.isNotEmpty() }
        }
        private_key_passphrase = proxy.string("private-key-passphrase").ifEmpty { proxy.string("private_key_passphrase") }
        host_key = ArrayList(proxy.strings("host-key").ifEmpty { proxy.strings("host_key") })
        host_key_algorithms = ArrayList(proxy.strings("host-key-algorithms").ifEmpty { proxy.strings("host_key_algorithms") })
        client_version = proxy.string("client-version").ifEmpty { proxy.string("client_version") }
        if (serverPort == 0) serverPort = 22
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "ssh") return false
        super.parseFromJson(obj)
        if (obj.contains("user")) user = obj.string("user")
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("private_key")) private_key = jsonStringList(obj["private_key"], "private_key")
        if (obj.contains("private_key_path")) private_key_path = obj.string("private_key_path")
        if (obj.contains("private_key_passphrase")) private_key_passphrase = obj.string("private_key_passphrase")
        if (obj.contains("host_key")) host_key = jsonStringList(obj["host_key"], "host_key")
        if (obj.contains("host_key_algorithms")) host_key_algorithms = jsonStringList(obj["host_key_algorithms"], "host_key_algorithms")
        if (obj.contains("client_version")) client_version = obj.string("client_version")
        if (obj.contains("cipher")) cipher = jsonStringList(obj["cipher"], "cipher")
        if (obj.contains("mac")) mac = jsonStringList(obj["mac"], "mac")
        if (obj.contains("kex_algorithm")) kex_algorithm = jsonStringList(obj["kex_algorithm"], "kex_algorithm")
        return true
    }

    override fun stripForeignState(issues: MutableList<Issue>) {
        super.stripForeignState(issues)
        private_key_path = ""
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("ssh")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 22
        if (name.isNotEmpty()) url.fragment = name
        if (user.isNotEmpty()) url.setUserName(user)
        if (password.isNotEmpty()) url.setPassword(password)
        if (private_key.isNotEmpty()) {
            url.addQueryItem("private_key", Base64Strict.encode(private_key.joinToString("\n"), urlSafe = true, padding = false))
        }
        if (private_key_passphrase.isNotEmpty()) url.addQueryItem("private_key_passphrase", private_key_passphrase)
        if (host_key.isNotEmpty()) {
            url.addQueryItem("host_key", host_key.joinToString(",") { Base64Strict.encode(it, urlSafe = true, padding = false) })
        }
        if (host_key_algorithms.isNotEmpty()) url.addQueryItem("host_key_algorithms", host_key_algorithms.joinToString(","))
        if (client_version.isNotEmpty()) url.addQueryItem("client_version", client_version)
        if (cipher.isNotEmpty()) url.addQueryItem("cipher", cipher.joinToString(","))
        if (mac.isNotEmpty()) url.addQueryItem("mac", mac.joinToString(","))
        if (kex_algorithm.isNotEmpty()) url.addQueryItem("kex_algorithm", kex_algorithm.joinToString(","))
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "ssh"
        obj.merge(baseExportToJson())
        if (user.isNotEmpty()) obj["user"] = user
        if (password.isNotEmpty()) obj["password"] = password
        if (private_key.isNotEmpty()) obj["private_key"] = JsonValues.stringArray(private_key)
        if (private_key_path.isNotEmpty()) obj["private_key_path"] = private_key_path
        if (private_key_passphrase.isNotEmpty()) obj["private_key_passphrase"] = private_key_passphrase
        if (host_key.isNotEmpty()) obj["host_key"] = JsonValues.stringArray(host_key)
        if (host_key_algorithms.isNotEmpty()) obj["host_key_algorithms"] = JsonValues.stringArray(host_key_algorithms)
        if (client_version.isNotEmpty()) obj["client_version"] = client_version
        if (cipher.isNotEmpty()) obj["cipher"] = JsonValues.stringArray(cipher)
        if (mac.isNotEmpty()) obj["mac"] = JsonValues.stringArray(mac)
        if (kex_algorithm.isNotEmpty()) obj["kex_algorithm"] = JsonValues.stringArray(kex_algorithm)
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "ssh"
        obj.merge(baseBuild(ctx))
        if (user.isNotEmpty()) obj["user"] = user
        if (password.isNotEmpty()) obj["password"] = password
        if (private_key.isNotEmpty()) obj["private_key"] = JsonValues.stringArray(private_key)
        if (private_key_path.isNotEmpty()) obj["private_key_path"] = private_key_path
        if (private_key_passphrase.isNotEmpty()) obj["private_key_passphrase"] = private_key_passphrase
        if (host_key.isNotEmpty()) obj["host_key"] = JsonValues.stringArray(host_key)
        if (host_key_algorithms.isNotEmpty()) obj["host_key_algorithms"] = JsonValues.stringArray(host_key_algorithms)
        if (client_version.isNotEmpty()) obj["client_version"] = client_version
        if (cipher.isNotEmpty()) obj["cipher"] = JsonValues.stringArray(cipher)
        if (mac.isNotEmpty()) obj["mac"] = JsonValues.stringArray(mac)
        if (kex_algorithm.isNotEmpty()) obj["kex_algorithm"] = JsonValues.stringArray(kex_algorithm)
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (password.isEmpty() && private_key.isEmpty() && private_key_path.isEmpty()) {
            issues.addIssue(Severity.Warning, "password", "SSH profile has no password or private key configured")
        }
    }
}
