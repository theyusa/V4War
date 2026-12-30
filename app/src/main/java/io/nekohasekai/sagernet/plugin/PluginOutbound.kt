package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.common.DualCoreBuilder
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkCodec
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

    fun canonicalProtocol(): String = PluginProtocolSchema.canonicalProtocolType(protocolType)

    fun isTor(): Boolean = canonicalProtocol() == "tor"

    /**
     * Whether this plugin's loopback SOCKS5 bridge supports RFC 1928 UDP ASSOCIATE (or UDP-over-TCP).
     * TCP-only plugins (`tor`, `dnstt`, `masterdns`, `slipnet`, and `naive` without `uot`) must declare
     * `"network": "tcp"` so sing-box does not dial UDP or send UDP DNS through them (`code=7`).
     */
    private fun mergedExtraWithDefaults(proto: String): JsonObject {
        val merged = JsonObject()
        val defaultRaw = PluginPreferences.defaultExtraConfig(proto)
        if (defaultRaw.isNotBlank()) {
            JsonInput.parseObjectOrNull(defaultRaw)?.let { merged.merge(it) }
        }
        if (extraConfig.isNotEmpty()) {
            merged.merge(extraConfig)
        }
        return merged
    }

    fun supportsUdp(): Boolean = when (canonicalProtocol()) {
        "juicity", "mieru" -> true
        "naive" -> {
            if (extraConfig.contains("uot")) {
                extraConfig.bool("uot")
            } else {
                val query = if (linkUri.isNotEmpty()) LinkParser.parse(linkUri).query else null
                if (query != null && query.has("uot")) {
                    val v = query.value("uot")
                    v == "1" || v.equals("true", ignoreCase = true)
                } else {
                    val merged = mergedExtraWithDefaults("naive")
                    merged.contains("uot") && merged.bool("uot")
                }
            }
        }
        else -> false
    }

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        val rawScheme = extractScheme(link)
        linkUri = link.trim()
        val hashIdx = linkUri.indexOf('#')
        val fragmentName = if (hashIdx >= 0) LinkCodec.decodeFully(linkUri.substring(hashIdx + 1)).trim() else ""

        if (rawScheme == "dnst") {
            val resolved = resolveDnstTarget(linkUri)
            if (resolved != null) {
                protocolType = resolved.first
                PluginManager.findByProtocolOrNull(protocolType)?.let { pluginPackage = it.packageName }
                if (server.isEmpty() && resolved.second.isNotEmpty()) server = resolved.second
                if (name.isEmpty()) {
                    name = fragmentName.ifEmpty {
                        resolved.third.ifEmpty { SUPPORTED_LABELS[protocolType] ?: protocolType.uppercase() }
                    }
                }
                return true
            }
        }

        if (protocolType.isEmpty()) {
            protocolType = rawScheme
        }
        if (url.isValid) {
            super.parseFromLink(url)
            if (server.isNotEmpty()) return linkUri.isNotEmpty()
        }

        // Opaque base64 mieru://<ClientConfig> links carry no '@' before '#'.
        if (rawScheme == "mieru" && !linkUri.substringBefore('#').contains('@') && linkUri.length > 8) {
            if (name.isEmpty()) name = fragmentName.ifEmpty { "Mieru" }
            return true
        }

        val canonical = PluginProtocolSchema.canonicalProtocolType(protocolType)
        val lowerProto = protocolType.trim().lowercase()
        if ((lowerProto in LOCAL_DAEMON_PROTOCOLS || canonical in LOCAL_DAEMON_PROTOCOLS) && linkUri.isNotEmpty()) {
            if (name.isEmpty()) {
                name = fragmentName.ifEmpty { SUPPORTED_LABELS[lowerProto] ?: SUPPORTED_LABELS[canonical] ?: lowerProto.uppercase() }
            }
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

    /** Imports Clash `type: naive` entries as a NaiveProxy plugin outbound. */
    override fun parseFromClash(obj: JsonObject): Boolean {
        val proxy = io.nekohasekai.sagernet.outbound.import.ClashProxy(obj)
        if (!proxy.type.equals("naive", ignoreCase = true)) return false
        val host = proxy.string("server").trim()
        val port = proxy.int("port")
        if (host.isEmpty() || port !in 1..65535) return false

        protocolType = "naive"
        PluginManager.findByProtocolOrNull("naive")?.let { pluginPackage = it.packageName }
        name = proxy.string("name").trim().ifEmpty { host }
        server = host
        serverPort = port

        val user = proxy.string("username")
        val pass = proxy.string("password")
        val rawProto = proxy.string("protocol").trim().lowercase()
        val scheme = if (rawProto == "quic") "naive+quic" else "naive+https"
        val sni = proxy.string("sni").ifEmpty { proxy.string("servername") }.trim()
        val uot = proxy.bool("udp-over-tcp") || proxy.bool("uot")
        val insecureConcurrency = proxy.int("insecure-concurrency")

        fun encodePart(value: String): String =
            java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        val sb = StringBuilder(scheme).append("://")
        if (user.isNotEmpty() || pass.isNotEmpty()) {
            sb.append(encodePart(user))
            if (pass.isNotEmpty()) sb.append(':').append(encodePart(pass))
            sb.append('@')
        }
        sb.append(Hosts.displayAddress(Hosts.toAceHost(host), port))
        val query = ArrayList<String>()
        if (sni.isNotEmpty()) query.add("sni=${encodePart(sni)}")
        if (uot) query.add("uot=1")
        if (insecureConcurrency > 0) query.add("insecure-concurrency=$insecureConcurrency")
        if (query.isNotEmpty()) sb.append('?').append(query.joinToString("&"))
        if (name.isNotEmpty()) sb.append('#').append(encodePart(name))
        linkUri = sb.toString()

        if (uot) extraConfig["uot"] = true
        if (sni.isNotEmpty()) extraConfig["sni"] = sni
        if (insecureConcurrency > 0) extraConfig["insecure_concurrency"] = insecureConcurrency
        return true
    }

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

    private fun socksCredentials(): Pair<String, String>? {
        val proto = canonicalProtocol()
        if (proto != "dnstt" && proto != "slipnet") return null
        val merged = mergedExtraWithDefaults(proto)
        val user = merged.string("socks_username").trim()
        return if (user.isEmpty()) null else user to merged.string("socks_password")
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
        socksCredentials()?.let { (user, pass) ->
            obj["username"] = user
            if (pass.isNotEmpty()) obj["password"] = pass
        }
        if (!supportsUdp()) {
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
        val server = jsonObjectOf("address" to LOOPBACK_HOST, "port" to port)
        socksCredentials()?.let { (user, pass) ->
            server["users"] = JsonArray.of(jsonObjectOf("user" to user, "pass" to pass))
        }
        val settings = jsonObjectOf("servers" to JsonArray.of(server))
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
                extraConfig.string("transport").trim().uppercase().ifEmpty {
                    LinkParser.parse(linkUri).query.items
                        .filter { it.first.equals("transport", true) || it.first.equals("protocol", true) }
                        .map { it.second.trim().uppercase() }
                        .filter { it == "TCP" || it == "UDP" }
                        .distinct().joinToString("/")
                },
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
        if (canonicalProtocol() == "mieru") MieruOptions.validate(linkUri, extraConfig, issues)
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

        internal data class DnstTarget(val first: String, val second: String, val third: String)

        /** Resolves `dnst://` readable or base64-JSON links to (canonicalProtocol, domain, tag). */
        internal fun resolveDnstTarget(link: String): DnstTarget? {
            if (!link.startsWith("dnst://", ignoreCase = true)) return null
            var rest = link.substring(7).trim()
            val hashIdx = rest.indexOf('#')
            val fragment = if (hashIdx >= 0) LinkCodec.decodeFully(rest.substring(hashIdx + 1)).trim() else ""
            if (hashIdx >= 0) rest = rest.substring(0, hashIdx)
            val qIdx = rest.indexOf('?')
            if (qIdx >= 0) rest = rest.substring(0, qIdx)

            if (rest.contains('/')) {
                val parts = rest.split('/')
                val domain = LinkCodec.decodeFully(parts.getOrElse(0) { "" }).trim()
                val rawTransport = LinkCodec.decodeFully(parts.getOrElse(1) { "" }).trim().lowercase()
                val canonical = mapDnstTransport(rawTransport) ?: return null
                return DnstTarget(canonical, domain, fragment)
            }

            val b64 = rest.replace('\r', '\n').replace("\n", "").replace("\t", "")
                .replace(' ', '-').replace('+', '-').replace('/', '_').trimEnd('=')
            if (b64.isEmpty()) return null
            val padded = buildString {
                append(b64)
                while (length % 4 != 0) append('=')
            }
            val bytes = Base64Strict.decode(padded, urlSafe = true) ?: return null
            val root = JsonInput.parseObjectOrNull(String(bytes, Charsets.UTF_8)) ?: return null
            val transport = root.obj("transport")
            val rawTransport = transport.string("type").trim().lowercase()
            val canonical = mapDnstTransport(rawTransport) ?: return null
            val domain = transport.string("domain").trim()
            val tag = root.string("tag").trim().ifEmpty { fragment }
            return DnstTarget(canonical, domain, tag)
        }

        private fun mapDnstTransport(rawTransport: String): String? = when (rawTransport) {
            "dnstt", "vaydns" -> "dnstt"
            "masterdns", "stormdns" -> "masterdns"
            "slipstream", "slipnet" -> "slipnet"
            else -> null
        }
    }
}
