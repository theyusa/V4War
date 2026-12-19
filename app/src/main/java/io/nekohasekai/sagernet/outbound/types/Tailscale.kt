package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.json.JsonArray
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

/**
 * Pure-Go Tailscale endpoint aligned with v4war-sing-box (`option.TailscaleEndpointOptions`)
 * and bundled `assets/schema/sing-box.json`.
 */
class Tailscale : Outbound("tailscale") {

    @JvmField var state_directory: String = ""
    @JvmField var auth_key: String = ""
    @JvmField var control_url: String = ""
    @JvmField var ephemeral: Boolean = false
    @JvmField var hostname: String = ""
    @JvmField var accept_routes: Boolean = false
    @JvmField var exit_node: String = ""
    @JvmField var exit_node_allow_lan_access: Boolean = false
    @JvmField var advertise_routes: MutableList<String> = ArrayList()
    @JvmField var advertise_exit_node: Boolean = false
    @JvmField var advertise_tags: MutableList<String> = ArrayList()
    @JvmField var listen_port: Int = 0
    @JvmField var relay_server_port: Int = 0
    @JvmField var relay_server_static_endpoints: MutableList<String> = ArrayList()
    @JvmField var system_interface: Boolean = false
    @JvmField var system_interface_name: String = ""
    @JvmField var system_interface_mtu: Long = 0L
    @JvmField var udp_timeout: String = ""
    @JvmField var taildrop_directory: String = ""
    @JvmField var disable_taildrop: Boolean = false

    override fun isEndpoint(): Boolean = true
    override fun hasServerEndpoint(): Boolean = false
    override fun displayType(): String = "Tailscale"

    override fun displayAddress(): String =
        exit_node.ifEmpty { hostname.ifEmpty { control_url.ifEmpty { "Tailscale" } } }

    override fun security(): SecurityInfo =
        SecurityInfo("WireGuard", "", SecurityLevel.Secure)

    override fun supportsCredentialStrip(): Boolean = true
    override fun stripCredentials() {
        auth_key = ""
    }

    override fun parseFromLink(link: String): Boolean {
        val trimmed = link.trim()
        if (!trimmed.startsWith("tailscale://", ignoreCase = true)) return false
        val url = LinkParser.parse(trimmed)
        if (!url.isValid && !url.invalidPortOnly) return false

        url.fragment?.let { name = it }
        dial.parseFromLink(url)

        val q = url.query
        hostname = q.valueFully("hostname").ifEmpty { url.host }
        auth_key = q.valueFully("auth_key").ifEmpty { url.userName }
        state_directory = q.valueFully("state_directory")
        control_url = q.valueFully("control_url")
        ephemeral = parseBoolParam(q.value("ephemeral"))
        accept_routes = parseBoolParam(q.value("accept_routes"))
        exit_node = q.valueFully("exit_node")
        exit_node_allow_lan_access = parseBoolParam(q.value("exit_node_allow_lan_access"))
        advertise_routes = splitCsv(q.valueFully("advertise_routes"))
        advertise_exit_node = parseBoolParam(q.value("advertise_exit_node"))
        advertise_tags = splitCsv(q.valueFully("advertise_tags"))
        listen_port = q.value("listen_port").trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
        relay_server_port = q.value("relay_server_port").trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
        relay_server_static_endpoints = splitCsv(q.valueFully("relay_server_static_endpoints"))
        system_interface = parseBoolParam(q.value("system_interface"))
        system_interface_name = q.valueFully("system_interface_name")
        system_interface_mtu = q.value("system_interface_mtu").trim().toLongOrNull()?.takeIf { it > 0L } ?: 0L
        udp_timeout = q.valueFully("udp_timeout")
        taildrop_directory = q.valueFully("taildrop_directory")
        disable_taildrop = parseBoolParam(q.value("disable_taildrop"))

        server = ""
        serverPort = 0
        return true
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "tailscale") return false
        super.parseFromJson(obj)
        server = ""
        serverPort = 0

        if (obj.contains("state_directory")) state_directory = obj.string("state_directory")
        if (obj.contains("auth_key")) auth_key = obj.string("auth_key")
        if (obj.contains("control_url")) control_url = obj.string("control_url")
        if (obj.contains("ephemeral")) ephemeral = obj.bool("ephemeral")
        if (obj.contains("hostname")) hostname = obj.string("hostname")
        if (obj.contains("accept_routes")) accept_routes = obj.bool("accept_routes")
        if (obj.contains("exit_node")) exit_node = obj.string("exit_node")
        if (obj.contains("exit_node_allow_lan_access")) exit_node_allow_lan_access = obj.bool("exit_node_allow_lan_access")
        if (obj.contains("advertise_routes")) advertise_routes = jsonStringList(obj["advertise_routes"], "advertise_routes")
        if (obj.contains("advertise_exit_node")) advertise_exit_node = obj.bool("advertise_exit_node")
        if (obj.contains("advertise_tags")) advertise_tags = parseStringOrList(obj["advertise_tags"], "advertise_tags")
        if (obj.contains("listen_port")) listen_port = obj.int("listen_port")
        if (obj.contains("relay_server_port")) relay_server_port = obj.int("relay_server_port")
        if (obj.contains("relay_server_static_endpoints")) {
            relay_server_static_endpoints = jsonStringList(obj["relay_server_static_endpoints"], "relay_server_static_endpoints")
        }
        if (obj.contains("system_interface")) system_interface = obj.bool("system_interface")
        if (obj.contains("system_interface_name")) system_interface_name = obj.string("system_interface_name")
        if (obj.contains("system_interface_mtu")) system_interface_mtu = obj.integer("system_interface_mtu")
        if (obj.contains("udp_timeout")) udp_timeout = obj.variantString("udp_timeout")
        if (obj.contains("taildrop_directory")) taildrop_directory = obj.string("taildrop_directory")
        if (obj.contains("disable_taildrop")) disable_taildrop = obj.bool("disable_taildrop")
        return true
    }

    override fun stripForeignState(issues: MutableList<Issue>) {
        super.stripForeignState(issues)
        state_directory = ""
        taildrop_directory = ""
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("tailscale")
        if (auth_key.isNotEmpty()) url.setUserName(auth_key)
        url.host = hostname
        if (name.isNotEmpty()) url.fragment = name
        if (state_directory.isNotEmpty()) url.addQueryItem("state_directory", state_directory)
        if (control_url.isNotEmpty()) url.addQueryItem("control_url", control_url)
        if (ephemeral) url.addQueryItem("ephemeral", "1")
        if (accept_routes) url.addQueryItem("accept_routes", "1")
        if (exit_node.isNotEmpty()) url.addQueryItem("exit_node", exit_node)
        if (exit_node_allow_lan_access) url.addQueryItem("exit_node_allow_lan_access", "1")
        if (advertise_routes.isNotEmpty()) url.addQueryItem("advertise_routes", advertise_routes.joinToString(","))
        if (advertise_exit_node) url.addQueryItem("advertise_exit_node", "1")
        if (advertise_tags.isNotEmpty()) url.addQueryItem("advertise_tags", advertise_tags.joinToString(","))
        if (listen_port > 0) url.addQueryItem("listen_port", listen_port.toString())
        if (relay_server_port > 0) url.addQueryItem("relay_server_port", relay_server_port.toString())
        if (relay_server_static_endpoints.isNotEmpty()) {
            url.addQueryItem("relay_server_static_endpoints", relay_server_static_endpoints.joinToString(","))
        }
        if (system_interface) url.addQueryItem("system_interface", "1")
        if (system_interface_name.isNotEmpty()) url.addQueryItem("system_interface_name", system_interface_name)
        if (system_interface_mtu > 0) url.addQueryItem("system_interface_mtu", system_interface_mtu.toString())
        if (udp_timeout.isNotEmpty()) url.addQueryItem("udp_timeout", udp_timeout)
        if (taildrop_directory.isNotEmpty()) url.addQueryItem("taildrop_directory", taildrop_directory)
        if (disable_taildrop) url.addQueryItem("disable_taildrop", "1")
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    private fun buildEndpointObject(includeTag: Boolean, ctx: BuildContext?): JsonObject {
        val obj = JsonObject()
        obj["type"] = "tailscale"
        if (includeTag && name.isNotEmpty()) obj["tag"] = name
        if (ctx != null) obj.merge(dial.build(ctx)) else obj.merge(dial.exportToJson())

        if (state_directory.isNotEmpty()) obj["state_directory"] = state_directory
        if (auth_key.isNotEmpty()) obj["auth_key"] = auth_key
        if (control_url.isNotEmpty()) obj["control_url"] = control_url
        if (ephemeral) obj["ephemeral"] = true
        if (hostname.isNotEmpty()) obj["hostname"] = hostname
        if (accept_routes) obj["accept_routes"] = true
        if (exit_node.isNotEmpty()) obj["exit_node"] = exit_node
        if (exit_node_allow_lan_access) obj["exit_node_allow_lan_access"] = true
        if (advertise_routes.isNotEmpty()) obj["advertise_routes"] = JsonValues.stringArray(advertise_routes)
        if (advertise_exit_node) obj["advertise_exit_node"] = true
        if (advertise_tags.isNotEmpty()) obj["advertise_tags"] = JsonValues.stringArray(advertise_tags)
        if (listen_port > 0) obj["listen_port"] = listen_port
        if (relay_server_port > 0) obj["relay_server_port"] = relay_server_port
        if (relay_server_static_endpoints.isNotEmpty()) {
            obj["relay_server_static_endpoints"] = JsonValues.stringArray(relay_server_static_endpoints)
        }
        if (system_interface) obj["system_interface"] = true
        if (system_interface_name.isNotEmpty()) obj["system_interface_name"] = system_interface_name
        if (system_interface_mtu > 0) obj["system_interface_mtu"] = system_interface_mtu
        if (udp_timeout.isNotEmpty()) obj["udp_timeout"] = udp_timeout
        if (taildrop_directory.isNotEmpty()) obj["taildrop_directory"] = taildrop_directory
        if (disable_taildrop) obj["disable_taildrop"] = true
        return obj
    }

    override fun exportToJson(): JsonObject = buildEndpointObject(includeTag = true, ctx = null)

    override fun build(ctx: BuildContext): BuildResult = BuildResult(buildEndpointObject(includeTag = false, ctx = ctx))

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        val trimmedControlUrl = control_url.trim()
        if (trimmedControlUrl.isNotEmpty() &&
            !trimmedControlUrl.startsWith("http://", ignoreCase = true) &&
            !trimmedControlUrl.startsWith("https://", ignoreCase = true)
        ) {
            issues.addIssue(Severity.Error, "control_url", vtr(R.string.validation_tailscale_control_url), trimmedControlUrl)
        }
        if (advertise_exit_node && exit_node.isNotBlank()) {
            issues.addIssue(Severity.Error, "exit_node", vtr(R.string.validation_tailscale_exit_both), exit_node)
        }
        for (route in advertise_routes) {
            val r = route.trim()
            if (r.isEmpty()) continue
            if (r == "0.0.0.0/0" || r == "::/0") {
                issues.addIssue(
                    Severity.Error,
                    "advertise_routes",
                    vtr(R.string.validation_tailscale_advertise_default_route, r),
                    r,
                )
            } else {
                issues.addIssue(Severity.Error, "advertise_routes", Validation.cidr(r), r)
            }
        }
        if (listen_port != 0) {
            issues.addIssue(Severity.Error, "listen_port", Validation.port(listen_port.toString()), listen_port.toString())
        }
        if (relay_server_port != 0) {
            issues.addIssue(
                Severity.Error,
                "relay_server_port",
                Validation.port(relay_server_port.toString()),
                relay_server_port.toString(),
            )
        }
        issues.addIssue(Severity.Error, "udp_timeout", Validation.duration(udp_timeout), udp_timeout)
    }

    companion object {
        private fun parseBoolParam(raw: String): Boolean {
            val t = raw.trim().lowercase()
            return t == "1" || t == "true" || t == "yes" || t == "on"
        }

        private fun splitCsv(raw: String): MutableList<String> =
            QtStrings.splitSkipEmpty(raw, ",").mapTo(ArrayList()) { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }

        private fun parseStringOrList(value: Any?, field: String): MutableList<String> = when (value) {
            is String -> splitCsv(value)
            is JsonArray -> jsonStringList(value, field)
            else -> ArrayList()
        }
    }
}
