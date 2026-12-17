package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.common.DualCoreBuilder
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.Hosts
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

    override fun isLocalSocksPlugin(): Boolean = true
    override fun supportsCoreType(): Boolean = true
    override fun effectiveCore(ctx: BuildContext): CoreType = DualCoreBuilder.resolveCore(this, ctx)
    override fun isXray(): Boolean = effectiveCore(BuildContext.DEFAULT) == CoreType.XRAY

    fun resolvedListenPort(): Int = PluginProcessGuard.portFor(this)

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
        if (PluginProtocolSchema.canonicalProtocolType(protocolType) == "tor") {
            obj["network"] = "tcp"
            obj["tcp_keep_alive"] = "30s"
            obj["tcp_keep_alive_interval"] = "15s"
        }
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

    override fun displayAddress(): String {
        val canonical = PluginProtocolSchema.canonicalProtocolType(protocolType)
        if (canonical == "tor") {
            val bridgeCount = countTorBridges()
            return if (bridgeCount > 0) "Tor · Bridges ($bridgeCount)" else "Dynamic (Onion)"
        }
        val parsed = if (linkUri.isNotEmpty()) LinkParser.parse(linkUri) else null
        val host = server.trim().ifEmpty {
            parsed?.host?.takeIf { it.isNotEmpty() }.orEmpty().ifEmpty {
                extraConfig.string("domain").trim().ifEmpty {
                    extraConfig.string("resolver").trim().ifEmpty {
                        if (extraConfig.isArray("resolvers")) {
                            val arr = extraConfig.array("resolvers")
                            if (arr.size > 0) (arr[0] as? String)?.trim().orEmpty() else ""
                        } else {
                            ""
                        }
                    }
                }
            }
        }
        if (host.isEmpty()) return ""
        val port = serverPort.takeIf { it in 1..65535 }
            ?: parsed?.port(0)?.takeIf { it in 1..65535 }
            ?: 0
        return if (port > 0) Hosts.displayAddress(host, port) else host
    }

    override fun security(): SecurityInfo {
        val canonical = PluginProtocolSchema.canonicalProtocolType(protocolType)
        return when (canonical) {
            "tor" -> SecurityInfo("Onion", "", SecurityLevel.Secure)
            "juicity" -> {
                val insecure = if (extraConfig.contains("allow_insecure")) {
                    extraConfig.bool("allow_insecure")
                } else {
                    LinkParser.parse(linkUri).query.value("allow_insecure").let { it == "1" || it.equals("true", true) }
                }
                SecurityInfo(
                    if (insecure) "Insecure" else "TLS",
                    "QUIC",
                    if (insecure) SecurityLevel.Weak else SecurityLevel.Secure,
                )
            }
            "naive" -> SecurityInfo(
                "TLS",
                if (linkUri.startsWith("naive+quic", ignoreCase = true)) "QUIC" else "HTTP/2",
                SecurityLevel.Secure,
            )
            "mieru" -> SecurityInfo(
                "Encrypted",
                extraConfig.string("transport").ifBlank { "TCP" }.uppercase(),
                SecurityLevel.Secure,
            )
            "dnstt", "masterdns", "slipnet" -> SecurityInfo(
                "DNS Tunnel",
                extraConfig.string("transport").uppercase(),
                SecurityLevel.Secure,
            )
            else -> SecurityInfo()
        }
    }

    private fun countTorBridges(): Int {
        var count = 0
        if (extraConfig.contains("bridges")) {
            if (extraConfig.isArray("bridges")) {
                val arr = extraConfig.array("bridges")
                for (i in 0 until arr.size) {
                    if ((arr[i] as? String)?.isNotBlank() == true) count++
                }
            } else {
                count += extraConfig.string("bridges").lineSequence().count { it.isNotBlank() }
            }
        }
        if (linkUri.isNotEmpty()) {
            count += LinkParser.parse(linkUri).query.items.count { (k, v) -> k == "bridge" && v.isNotBlank() }
        }
        return count
    }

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
