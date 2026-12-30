package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.common.XrayChecks
import io.nekohasekai.sagernet.outbound.common.normalizeXrayNetwork
import io.nekohasekai.sagernet.outbound.common.xrayNetworks
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.LinkQuery
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.plugin.PluginOutbound
import io.nekohasekai.sagernet.validation.vtr
import java.util.concurrent.ConcurrentHashMap

/**
 * NewOutboundByType (src/configs/common/OutboundFactory.cpp:33-65), the link scheme table and link dispatch of
 * src/configs/sub/SubscriptionParser.cpp:48-67 / 510-559, and useXrayVless (src/configs/common/utils.cpp:50-72).
 *
 * Extension point for the per-type work packages: a new type lives in one file,
 * `io.nekohasekai.sagernet.outbound.types.<ClassName>` with a public no-argument constructor, where ClassName is
 * the entry of [CONVENTION_CLASSES] for its factory string. [newByType] finds it by name, so the factory itself
 * never changes; [register] can override any entry explicitly (an app initialiser may do that to avoid reflection
 * once every type exists). Release builds shrink with R8, so a keep rule for that package is required.
 */
object OutboundFactory {

    /** Const.hpp:70-74 Xray::XrayVlessPreference; the default is SettingsRepo.h:303. */
    enum class XrayVlessPreference { XhttpOnly, XhttpAndReality, AllVLESS }

    @JvmField
    val DEFAULT_XRAY_VLESS_PREFERENCE: XrayVlessPreference = XrayVlessPreference.XhttpAndReality

    /** Every kept built-in factory string (plus `plugin` for external protocol plugins). */
    @JvmField
    val ALL_TYPES: List<String> = listOf(
        "socks", "http", "shadowsocks", "chain", "autoselector", "vmess", "trojan", "vless",
        "hysteria", "hysteria2", "tuic", "anytls", "trusttunnel", "masque", "masque-client",
        "shadowtls", "ssh", "snell", "wireguard", "tailscale", "ikev2", "openvpn", "openconnect",
        "custom", "direct", "plugin", "byedpi",
    )

    /** Maps legacy `xrayvless` rows to `vless` and endpoint JSON types (`openvpn-client`, `ikev2-client`). */
    private val TYPE_ALIASES = mapOf("xrayvless" to "vless", "openvpn-client" to "openvpn", "ikev2-client" to "ikev2")

    /** Desktop-only (extracore); always an [InvalidOutbound]. */
    @JvmField
    val UNSUPPORTED_TYPES: Set<String> = setOf("extracore")

    /** Factory string to the class expected in io.nekohasekai.sagernet.outbound.types. */
    @JvmField
    val CONVENTION_CLASSES: Map<String, String> = mapOf(
        "http" to "Http", "vmess" to "Vmess", "trojan" to "Trojan", "vless" to "Vless",
        "hysteria" to "Hysteria", "hysteria2" to "Hysteria2", "tuic" to "Tuic", "anytls" to "AnyTls", "trusttunnel" to "TrustTunnel", "masque" to "Masque", "masque-client" to "MasqueClient",
        "shadowtls" to "ShadowTls", "ssh" to "Ssh", "snell" to "Snell", "wireguard" to "WireGuard", "tailscale" to "Tailscale",
        "ikev2" to "IkeV2", "openvpn" to "OpenVpn", "openconnect" to "OpenConnect",
        "custom" to "Custom", "direct" to "Direct", "chain" to "Chain",
        "byedpi" to "ByeDpi",
        "autoselector" to "AutoSelector",
    )

    /** Schemes for external-plugin protocols that require an installable protocol plugin APK unless one is installed. */
    @JvmField
    val PLUGIN_REQUIRED_SCHEMES: Map<String, String> = mapOf(
        "naive" to "NaiveProxy", "naive+https" to "NaiveProxy", "naive+quic" to "NaiveProxy",
        "juicity" to "Juicity",
        "mieru" to "Mieru", "mierus" to "Mieru",
        "dnst" to "DNSTT", "dnstt" to "DNSTT",
        "masterdns" to "MasterDNS", "stormdns" to "MasterDNS",
        "slipnet" to "SlipNet", "slipnet-enc" to "SlipNet", "slipnet-bundle-enc" to "SlipNet",
        "tor" to "Tor",
    )

    private const val TYPES_PACKAGE = "io.nekohasekai.sagernet.outbound.types."

    private val builtin: Map<String, () -> Outbound> = mapOf<String, () -> Outbound>(
        "socks" to { Socks() },
        "shadowsocks" to { Shadowsocks() },
        "plugin" to { PluginOutbound() },
    )

    private val registry = ConcurrentHashMap<String, () -> Outbound>()

    @JvmStatic
    fun register(type: String, constructor: () -> Outbound) {
        registry[canonicalType(type)] = constructor
    }

    @JvmStatic
    fun canonicalType(type: String): String = TYPE_ALIASES[type] ?: type

    /** NewOutboundByType: an [InvalidOutbound] (invalid=true) for unknown, unsupported or not yet ported types. */
    @JvmStatic
    fun newByType(type: String): Outbound {
        val canonical = canonicalType(type)
        registry[canonical]?.let { return it() }
        builtin[canonical]?.let { return it() }
        if (canonical !in UNSUPPORTED_TYPES) {
            CONVENTION_CLASSES[canonical]?.let { className -> instantiateByName(className)?.let { return it } }
        }
        return InvalidOutbound(canonical)
    }

    /** RefusedForeignType (OutboundFactory.cpp): the reason for types that must never come from links, subscriptions or shared route profiles. */
    @JvmStatic
    fun refusedForeignType(type: String): String = when (type) {
        "extracore" -> vtr(R.string.validation_refused_extracore)
        "chain" -> vtr(R.string.validation_refused_chain)
        "autoselector" -> vtr(R.string.validation_refused_autoselector)
        else -> ""
    }

    private fun instantiateByName(className: String): Outbound? = try {
        Class.forName(TYPES_PACKAGE + className).getDeclaredConstructor().newInstance() as? Outbound
    } catch (e: Throwable) {
        null
    }

    /** One row of kProtocols (SubscriptionParser.cpp:41-67). */
    class Protocol(
        @JvmField val type: String,
        @JvmField val schemes: List<String>,
        @JvmField val singbox: List<String>,
        @JvmField val clash: List<String>,
    )

    @JvmField
    val PROTOCOLS: List<Protocol> = listOf(
        Protocol("socks", listOf("socks5://", "socks4://", "socks4a://", "socks://"), listOf("socks"), listOf("socks5")),
        Protocol("shadowsocks", listOf("ss://"), listOf("shadowsocks"), listOf("ss")),
        Protocol("vmess", listOf("vmess://"), listOf("vmess"), listOf("vmess")),
        Protocol("vless", listOf("vless://"), listOf("vless"), listOf("vless")),
        Protocol("trojan", listOf("trojan://"), listOf("trojan"), listOf("trojan")),
        Protocol("hysteria", listOf("hysteria://"), listOf("hysteria"), listOf("hysteria")),
        Protocol("hysteria2", listOf("hysteria2://", "hy2://"), listOf("hysteria2"), listOf("hysteria2")),
        Protocol("tuic", listOf("tuic://"), listOf("tuic"), listOf("tuic")),
        Protocol("anytls", listOf("anytls://"), listOf("anytls"), listOf("anytls")),
        Protocol("http", listOf("http://", "https://"), listOf("http"), listOf("http")),
        Protocol("ssh", listOf("ssh://"), listOf("ssh"), listOf("ssh")),
        Protocol("shadowtls", listOf("shadowtls://"), listOf("shadowtls"), listOf("shadowtls")),
        Protocol("snell", listOf("snell://"), listOf("snell"), listOf("snell")),
        Protocol("masque-client", emptyList(), listOf("masque-client"), emptyList()),
        Protocol("masque", listOf("masque://"), listOf("masque"), listOf("masque")),
        Protocol("trusttunnel", listOf("tt://", "trusttunnel://"), listOf("trusttunnel"), emptyList()),
        Protocol("wireguard", listOf("wireguard://", "wg://", "awg://", "amneziawg://"), listOf("wireguard"), listOf("wireguard")),
        Protocol("tailscale", listOf("tailscale://"), listOf("tailscale"), emptyList()),
        Protocol("ikev2", listOf("ikev2://"), listOf("ikev2-client", "ikev2"), emptyList()),
        Protocol("openvpn", emptyList(), listOf("openvpn", "openvpn-client"), emptyList()),
        Protocol("openconnect", emptyList(), listOf("openconnect"), emptyList()),
        Protocol("byedpi", listOf("byedpi://"), listOf("byedpi"), emptyList()),
    )

    /** typeForScheme (SubscriptionParser.cpp:69-76): case-sensitive prefix match. */
    @JvmStatic
    fun typeForScheme(link: String): String? {
        if (link.startsWith("masque://") && io.nekohasekai.sagernet.outbound.types.MasqueClient.isGenericLink(link)) return "masque-client"
        for (p in PROTOCOLS) for (scheme in p.schemes) if (link.startsWith(scheme)) return p.type
        return null
    }

    /** typeForSingBox (SubscriptionParser.cpp:78-85): the factory string for a sing-box outbound `type`. */
    @JvmStatic
    fun typeForSingBox(type: String): String? {
        for (p in PROTOCOLS) for (name in p.singbox) if (type == name) return p.type
        return null
    }

    /** typeForClash (SubscriptionParser.cpp:87-94): the factory string for a Clash proxy `type`. */
    @JvmStatic
    fun typeForClash(type: String): String? {
        if (type.equals("naive", ignoreCase = true)) return "plugin"
        for (p in PROTOCOLS) for (name in p.clash) if (type == name) return p.type
        return null
    }

    /** linkEnablesTls (utils.cpp): the Tls.parseFromLink rule, a known security value, else an sni/peer unless security is explicitly off. */
    private fun linkEnablesTls(query: LinkQuery): Boolean {
        val security = query.value("security").trim().lowercase()
        if (security == "tls" || security == "true" || security == "1" || security == "reality") return true
        if (security == "none" || security == "false" || security == "0") return false
        // parseFromLink reads sni first and lets peer overwrite it.
        val serverName = if (query.has("peer")) query.value("peer") else query.value("sni")
        return serverName.isNotEmpty()
    }

    /** useXrayVless (utils.cpp): whether a vless:// link needs the Xray core. */
    @JvmStatic
    @JvmOverloads
    fun useXrayVless(link: String, preference: XrayVlessPreference = DEFAULT_XRAY_VLESS_PREFERENCE): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid) return false
        val query = url.query
        val transport = normalizeXrayNetwork(query.value("type"))
        val encryption = query.value("encryption")
        val security = query.value("security").trim().lowercase()
        val xrayOnly = query.has("fm") ||
            query.has("finalmask") ||
            transport == "kcp" ||
            transport == "xdrive" ||
            // sing-box has no counterpart to verifyPeerCertByName
            query.has("vcn") ||
            // sing-box rejects the CBC suites `cs` is used for; Xray accepts them with fp=unsafe
            query.has("cs") ||
            // sing-box VLESS takes only "" and xtls-rprx-vision
            query.value("flow").trim().lowercase() == "xtls-rprx-vision-udp443" ||
            (encryption.isNotEmpty() && encryption != "none") ||
            query.value("extra").isNotEmpty() ||
            // sing-box REALITY cannot verify the ML-DSA-65 signature
            (security == "reality" && query.value("pqv").isNotBlank())
        // Throne's Xray stream refuses any other network, which sing-box VLESS may still carry (http, quic), but it would drop the Xray-only values.
        if (transport.isNotEmpty() && transport !in xrayNetworks) return xrayOnly
        // Xray refuses REALITY over ws and httpupgrade, which sing-box carries.
        if (!xrayOnly && XrayChecks.xrayRealityNetwork(security, transport).isNotEmpty()) return false
        // sing-box's http transport speaks the raw HTTP header only in plaintext; TLS (which a bare sni also enables) turns it into h2
        val rawHttpOverTls = (transport.isEmpty() || transport == "raw") &&
            query.value("headerType") == "http" &&
            linkEnablesTls(query)
        return xrayOnly ||
            preference == XrayVlessPreference.AllVLESS ||
            rawHttpOverTls ||
            transport == "xhttp" ||
            (security == "reality" && preference == XrayVlessPreference.XhttpAndReality)
    }

    /**
     * The type resolution of Parser::jsonLink (SubscriptionParser.cpp:550-559): an object with `protocol` is an
     * Xray outbound ("xray" + protocol), otherwise `type` with the hysteria2 alias. Null for an invalid type. The
     * data is parsed into the result; like the desktop, the parse result itself does not reject the profile.
     */
    @JvmStatic
    fun fromJson(data: JsonObject): Outbound? {
        val isXrayProtocol = data.contains("protocol") && data.string("type") != "masque-client"
        val proto = if (isXrayProtocol) data.string("protocol").lowercase() else ""
        if (isXrayProtocol && proto != "vless" && !data.contains("server") &&
            (data.contains("settings") || data.contains("streamSettings"))
        ) {
            return Custom.fromXrayOutbound(data)
        }
        val outbound = if (isXrayProtocol) {
            newByType(proto)
        } else {
            newByType(data.string("type"))
        }
        if (outbound.invalid) return null
        val input = if (isXrayProtocol && !data.contains("type")) {
            data.copy().apply { this["type"] = proto }
        } else {
            data
        }
        outbound.parseFromJson(input)
        if (isXrayProtocol && !data.contains("core_type")) {
            outbound.coreType = CoreType.XRAY.value
        }
        return outbound
    }

    /** Parser::jsonLink (SubscriptionParser.cpp:539-560): `throne://add/<base64 of ExportToJson>` or `json://#<base64url>`. */
    @JvmStatic
    fun parseJsonLink(link: String, throneAdd: Boolean): Outbound? {
        val url = LinkParser.parse(link)
        if (!url.isValid) return null
        var dataBytes = if (throneAdd) Base64Strict.decode(url.path.drop(1)) else Base64Strict.decode(url.fragment ?: "", urlSafe = true)
        // ExportJsonLink emits the url-safe alphabet, which the standard decoder rejects whenever '-' or '_' occurs
        if ((dataBytes == null || dataBytes.isEmpty()) && throneAdd) dataBytes = Base64Strict.decode(url.path.drop(1), urlSafe = true)
        if (dataBytes == null || dataBytes.isEmpty()) return null
        val data = JsonInput.parseObject(String(dataBytes, Charsets.UTF_8))
        if (data.isEmpty()) return null
        return fromJson(data)
    }

    /**
     * Parser::link (SubscriptionParser.cpp:510-537) for one subscription line: comments and short lines are skipped,
     * json:// and throne://add/ carry JSON, vless:// goes to xrayvless when [useXrayVless] says so, everything else
     * follows the scheme table. `vpn://` (desktop credential links) is not supported. Null when nothing was produced.
     */
    @JvmStatic
    @JvmOverloads
    fun parseLink(line: String, preference: XrayVlessPreference = DEFAULT_XRAY_VLESS_PREFERENCE): Outbound? {
        if (line.startsWith("//") || line.startsWith("#") || line.length < 2) return null
        if (line.startsWith("json://")) return parseJsonLink(line, false)
        if (line.startsWith("v4war://add/", ignoreCase = true) || line.startsWith("throne://add/", ignoreCase = true)) {
            return parseJsonLink(line, true)
        }
        if (line.startsWith("vpn://", ignoreCase = true)) return null
        val profileType = typeForScheme(line) ?: return null
        val outbound = newByType(profileType)
        if (!outbound.parseFromLink(line)) return null
        if (line.startsWith("vless://") && useXrayVless(line, preference)) {
            outbound.coreType = CoreType.XRAY.value
        }
        return outbound
    }
}
