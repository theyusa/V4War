package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.common.DualCoreBuilder
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.addIssue

/**
 * Outbound backed by an installed external protocol plugin APK. The plugin native binary runs on a loopback SOCKS5
 * listener managed by [PluginProcessGuard], and both `sing-box` and `Xray-core` dial that local SOCKS5 port.
 */
class PluginOutbound : Outbound("plugin") {

    @JvmField var protocolType: String = ""
    @JvmField var linkUri: String = ""
    @JvmField var pluginPackage: String = ""
    @JvmField var localPort: Int = 0
    @JvmField var extraConfig: JsonObject = JsonObject()

    override fun supportsCoreType(): Boolean = true
    override fun effectiveCore(ctx: BuildContext): CoreType = DualCoreBuilder.resolveCore(this, ctx)
    override fun isXray(): Boolean = effectiveCore(BuildContext.DEFAULT) == CoreType.XRAY

    fun resolvedListenPort(): Int {
        if (localPort in 1..65535) return localPort
        return PluginProcessGuard.portFor(this)
    }

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        val rawScheme = extractScheme(link)
        linkUri = link.trim()
        if (protocolType.isEmpty()) {
            protocolType = rawScheme
        }
        if (url.isValid) {
            super.parseFromLink(url)
            if (server.isNotEmpty()) return linkUri.isNotEmpty()
        }
        val lowerProto = protocolType.trim().lowercase()
        if (lowerProto in LOCAL_DAEMON_PROTOCOLS && linkUri.isNotEmpty()) {
            if (name.isEmpty()) name = SUPPORTED_LABELS[lowerProto] ?: lowerProto.uppercase()
            return true
        }
        return false
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "plugin") return false
        super.parseFromJson(obj)
        if (obj.contains("protocol_type")) protocolType = obj.string("protocol_type")
        if (obj.contains("link_uri")) linkUri = obj.string("link_uri")
        if (obj.contains("plugin_package")) pluginPackage = obj.string("plugin_package")
        if (obj.contains("local_port")) localPort = obj.int("local_port")
        if (obj.contains("extra_config") && obj.isObject("extra_config")) extraConfig = obj.obj("extra_config")
        return true
    }

    override fun exportToLink(): String = linkUri

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "plugin"
        obj.merge(baseExportToJson())
        if (protocolType.isNotEmpty()) obj["protocol_type"] = protocolType
        if (linkUri.isNotEmpty()) obj["link_uri"] = linkUri
        if (pluginPackage.isNotEmpty()) obj["plugin_package"] = pluginPackage
        if (localPort in 1..65535) obj["local_port"] = localPort
        if (extraConfig.isNotEmpty()) obj["extra_config"] = extraConfig
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val pluginError = missingPluginError()
        if (pluginError.isNotEmpty()) return BuildResult(JsonObject(), pluginError)
        val port = resolvedListenPort()
        val obj = jsonObjectOf(
            "type" to "socks",
            "server" to LOOPBACK_HOST,
            "server_port" to port,
        )
        return BuildResult(obj)
    }

    override fun buildXray(ctx: BuildContext): BuildResult {
        val pluginError = missingPluginError()
        if (pluginError.isNotEmpty()) return BuildResult(JsonObject(), pluginError)
        val port = resolvedListenPort()
        val settings = jsonObjectOf(
            "servers" to JsonArray.of(
                jsonObjectOf("address" to LOOPBACK_HOST, "port" to port),
            ),
        )
        return DualCoreBuilder.buildOutbound("socks", settings, null, null, null, dial, ctx)
    }

    override fun displayType(): String = protocolType.ifEmpty { "Plugin" }.uppercase()

    override fun serverAddressOptional(): Boolean =
        linkUri.isNotEmpty() || protocolType.trim().lowercase() in LOCAL_DAEMON_PROTOCOLS

    override fun serverPortOptional(): Boolean =
        linkUri.isNotEmpty() || protocolType.trim().lowercase() in LOCAL_DAEMON_PROTOCOLS

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        val err = missingPluginError()
        if (err.isNotEmpty()) issues.addIssue(Severity.Error, "protocol_type", err)
    }

    private fun missingPluginError(): String {
        if (PluginManager.findByProtocolOrNull(protocolType) != null) return ""
        val label = protocolType.ifEmpty { "Unknown protocol" }
        return "$label requires an installed protocol plugin."
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"

        @JvmField
        val LOCAL_DAEMON_PROTOCOLS: Set<String> = setOf(
            "tor", "dnstt", "dnst", "slipnet", "slipnet-enc", "slipnet-bundle-enc", "masterdns", "stormdns",
        )

        private val SUPPORTED_LABELS = mapOf(
            "tor" to "Tor",
            "dnstt" to "DNSTT",
            "dnst" to "DNSTT",
            "slipnet" to "SlipNet",
            "slipnet-enc" to "SlipNet",
            "slipnet-bundle-enc" to "SlipNet",
            "masterdns" to "MasterDNS",
            "stormdns" to "MasterDNS",
        )

        private fun extractScheme(link: String): String {
            val idx = link.indexOf("://")
            return if (idx > 0) link.substring(0, idx).trim().lowercase() else ""
        }
    }
}
