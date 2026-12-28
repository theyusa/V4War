package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Family
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.jsonStringList
import io.nekohasekai.sagernet.validation.vtr

/** MASQUE (RFC 9484 CONNECT-IP) outbound aligned with v4war-sing-box/option/masque_lx.go (`MASQUEOutboundOptions`). */
class Masque : Outbound("masque") {
    /** "", "cloudflare", or "standard". */
    @JvmField var profile: String = ""
    /** "", "auto", "h3", or "h2". */
    @JvmField var vhttp: String = ""
    @JvmField var private_key: String = ""
    @JvmField var public_key: String = ""
    @JvmField var ip: String = ""
    @JvmField var ipv6: String = ""
    @JvmField var uri: String = ""
    @JvmField var mtu: Int = 1280
    @JvmField var idle_timeout: String = ""
    @JvmField var keep_alive_period: String = ""
    /** "", "tcp", or "udp". */
    @JvmField var network_list: String = ""
    @JvmField var tls: Tls = Tls()

    init {
        serverPort = 443
        tls.enabled = true
        tls.server_name = DEFAULT_CLOUDFLARE_SNI
        tls.utls.supported = true
    }

    override fun hasTls(): Boolean = true
    override fun mustTls(): Boolean = true
    override fun dropsReality(): Boolean = true
    override fun getTls(): Tls = tls
    override fun serverPortOptional(): Boolean = true
    override fun displayType(): String = "MASQUE"

    override fun isEndpoint(): Boolean = true

    /** The peer key pins the Cloudflare endpoint certificate; standard profile falls back to TLS status. */
    override fun security(): SecurityInfo =
        if (profile != "standard" && public_key.isNotEmpty() && !tls.insecure) SecurityInfo("TLS", "", SecurityLevel.Secure) else securityFromTls("")

    override fun exportIdentity(): JsonObject {
        val obj = super.exportIdentity()
        obj["private_key"] = private_key
        return obj
    }

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        val q = url.query
        if (q.has("profile")) profile = q.value("profile").trim().lowercase()
        if (q.has("vhttp")) vhttp = q.value("vhttp").trim().lowercase()
        if (q.has("private_key")) private_key = q.value("private_key").trim()
        val pub = when {
            q.has("public_key") -> q.value("public_key")
            q.has("peer_public_key") -> q.value("peer_public_key")
            else -> ""
        }.trim()
        if (pub.isNotEmpty()) public_key = pub
        if (q.has("ip")) ip = q.value("ip").trim()
        if (q.has("ipv6")) ipv6 = q.value("ipv6").trim()
        val addrParam = when {
            q.has("address") -> q.value("address")
            q.has("local_address") -> q.value("local_address")
            else -> ""
        }
        if (addrParam.isNotEmpty()) assignAddresses(addrParam.split(','))
        if (q.has("uri")) uri = q.valueFully("uri").trim()
        if (q.has("mtu")) {
            val m = QtStrings.toInt(q.value("mtu"))
            if (m > 0) mtu = m
        }
        if (q.has("idle_timeout")) idle_timeout = q.value("idle_timeout").trim()
        if (q.has("keep_alive_period")) keep_alive_period = q.value("keep_alive_period").trim()
        if (q.has("network_list")) network_list = q.value("network_list").trim().lowercase()

        tls.parseFromLink(url)
        tls.enabled = true
        if (serverPort == 0) serverPort = 443
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "masque") return false
        baseParseFromClash(proxy)
        if (serverPort == 0) serverPort = 443
        private_key = proxy.string("private-key").ifEmpty { proxy.string("private_key") }.trim()
        public_key = proxy.string("public-key").ifEmpty { proxy.string("public_key") }.trim()
        val rawIp = proxy.string("ip").trim()
        if (rawIp.isNotEmpty()) ip = if ('/' in rawIp) rawIp else "$rawIp/32"
        val rawIpv6 = proxy.string("ipv6").trim()
        if (rawIpv6.isNotEmpty()) ipv6 = if ('/' in rawIpv6) rawIpv6 else "$rawIpv6/128"
        val clashMtu = proxy.int("mtu")
        if (clashMtu > 0) mtu = clashMtu
        val sni = proxy.string("sni").trim()
        if (sni.isNotEmpty()) tls.server_name = sni
        tls.insecure = proxy.bool("skip-cert-verify")
        tls.enabled = true
        vhttp = if (proxy.string("network").trim().equals("h2", ignoreCase = true)) "h2" else "h3"
        return private_key.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "masque") return false
        super.parseFromJson(obj)
        if (obj.contains("profile")) profile = obj.string("profile").trim().lowercase()
        if (obj.contains("vhttp")) {
            vhttp = obj.string("vhttp").trim().lowercase()
        } else if (obj.contains("http_version")) {
            vhttp = when (obj.int("http_version")) {
                2 -> "h2"
                3 -> "h3"
                0 -> "auto"
                else -> vhttp
            }
        }
        if (obj.contains("private_key")) private_key = obj.string("private_key").trim()
        if (obj.contains("public_key")) {
            public_key = obj.string("public_key").trim()
        } else if (obj.contains("peer_public_key")) {
            public_key = obj.string("peer_public_key").trim()
        }
        if (obj.contains("ip")) ip = obj.string("ip").trim()
        if (obj.contains("ipv6")) ipv6 = obj.string("ipv6").trim()
        if (obj.contains("address")) {
            assignAddresses(jsonStringList(obj["address"], "address"))
        }
        if (obj.contains("uri")) uri = obj.string("uri").trim()
        if (obj.contains("mtu")) mtu = obj.int("mtu")
        if (obj.contains("idle_timeout")) idle_timeout = obj.string("idle_timeout").trim()
        if (obj.contains("keep_alive_period")) keep_alive_period = obj.string("keep_alive_period").trim()
        if (obj.contains("network_list")) {
            network_list = if (obj.isArray("network_list")) {
                val list = obj.array("network_list").strings().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
                if (list.size == 1) list.first() else ""
            } else {
                obj.string("network_list").trim().lowercase()
            }
        }
        if (obj.contains("tls")) {
            val tlsObject = obj.obj("tls")
            tls.parseFromJson(tlsObject)
            // Absent server_name in JSON means fall back to server address, not WARP's constructor default.
            if (!tlsObject.contains("server_name") && !obj.contains("sni")) tls.server_name = ""
        }
        // Fold deprecated flat MASQUE TLS fields into `tls`
        if (obj.contains("sni") && tls.server_name.isEmpty()) tls.server_name = obj.string("sni").trim()
        if (obj.contains("skip_cert_verify") && obj.bool("skip_cert_verify")) tls.insecure = true
        if (obj.contains("fragment") && obj.bool("fragment")) {
            tls.fragment = true
            tls.fragment_unspecified = false
        }
        if (obj.contains("fragment_fallback_delay") && tls.fragment_fallback_delay.isEmpty()) {
            tls.fragment_fallback_delay = obj.string("fragment_fallback_delay").trim()
        }
        if (obj.contains("record_fragment") && obj.bool("record_fragment")) tls.record_fragment = true
        tls.enabled = true
        return true
    }

    private fun assignAddresses(rawList: List<String>) {
        for (raw in rawList) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            if (part.contains(':')) {
                if (ipv6.isEmpty()) ipv6 = part
            } else {
                if (ip.isEmpty()) ip = part
            }
        }
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("masque")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 443
        if (name.isNotEmpty()) url.fragment = name
        if (profile.isNotEmpty()) url.addQueryItem("profile", profile)
        if (vhttp.isNotEmpty()) url.addQueryItem("vhttp", vhttp)
        if (private_key.isNotEmpty()) url.addQueryItem("private_key", private_key)
        if (public_key.isNotEmpty()) url.addQueryItem("public_key", public_key)
        if (ip.isNotEmpty()) url.addQueryItem("ip", ip)
        if (ipv6.isNotEmpty()) url.addQueryItem("ipv6", ipv6)
        if (uri.isNotEmpty()) url.addQueryItem("uri", uri)
        if (mtu > 0) url.addQueryItem("mtu", mtu.toString())
        if (idle_timeout.isNotEmpty()) url.addQueryItem("idle_timeout", idle_timeout)
        if (keep_alive_period.isNotEmpty()) url.addQueryItem("keep_alive_period", keep_alive_period)
        if (network_list.isNotEmpty()) url.addQueryItem("network_list", network_list)
        tls.enabled = true
        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "masque"
        obj.merge(baseExportToJson())
        if (profile.isNotEmpty()) obj["profile"] = profile
        if (vhttp.isNotEmpty()) obj["vhttp"] = vhttp
        if (private_key.isNotEmpty()) obj["private_key"] = private_key
        if (public_key.isNotEmpty()) obj["public_key"] = public_key
        if (ip.isNotEmpty()) obj["ip"] = ip
        if (ipv6.isNotEmpty()) obj["ipv6"] = ipv6
        if (uri.isNotEmpty()) obj["uri"] = uri
        if (mtu > 0) obj["mtu"] = mtu
        if (idle_timeout.isNotEmpty()) obj["idle_timeout"] = idle_timeout
        if (keep_alive_period.isNotEmpty()) obj["keep_alive_period"] = keep_alive_period
        if (network_list.isNotEmpty()) obj["network_list"] = network_list
        tls.enabled = true
        val tlsObj = tls.exportToJson()
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        if (profile != "standard") return buildCloudflareEndpoint(ctx)
        if (vhttp == "h2") return BuildResult(JsonObject(), "${displayTypeAndName()}: standard MASQUE requires HTTP/3")
        if (network_list.isNotBlank() && network_list !in VALID_NETWORK_LISTS) return BuildResult(JsonObject(), "${displayTypeAndName()}: invalid network_list")
        val addresses = MasqueClient.hostPrefixed(listOf(ip, ipv6))
        if (addresses.isEmpty()) return BuildResult(JsonObject(), "${displayTypeAndName()}: at least one local address is required")
        val target = runCatching { java.net.URI(uri) }.getOrNull()
        if (target == null || !target.scheme.equals("https", ignoreCase = true) || target.host.isNullOrBlank() || target.rawUserInfo != null || target.rawFragment != null) {
            return BuildResult(JsonObject(), "${displayTypeAndName()}: valid HTTPS URI is required")
        }
        val obj = JsonObject()
        obj["type"] = "masque-client"
        val base = baseBuild(ctx)
        base.remove("tls_fragment")
        obj.merge(base)
        obj["profile"] = "standard"
        obj["version"] = 3
        obj["disable_version_fallback"] = true
        val headers = JsonObject()
        headers["Host"] = target.rawAuthority
        obj["headers"] = headers
        obj["path"] = target.rawPath.orEmpty().ifEmpty { "/" } + (target.rawQuery?.let { "?$it" } ?: "")
        obj["address"] = io.nekohasekai.sagernet.outbound.json.JsonValues.stringArray(addresses)
        if (network_list.isNotBlank()) obj["network_list"] = network_list
        if (private_key.isNotEmpty()) obj["private_key"] = private_key
        if (public_key.isNotEmpty()) obj["public_key"] = public_key
        if (mtu > 0) obj["mtu"] = mtu
        if (idle_timeout.isNotBlank()) obj["tunnel_idle_timeout"] = idle_timeout
        if (keep_alive_period.isNotEmpty()) obj["keep_alive_period"] = keep_alive_period
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        tlsObj.remove("reality")
        tlsObj.remove("utls")
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return BuildResult(obj)
    }

    private fun buildCloudflareEndpoint(ctx: BuildContext): BuildResult {
        if (private_key.isBlank() || public_key.isBlank()) {
            return BuildResult(JsonObject(), "${displayTypeAndName()}: private_key and public_key are required")
        }
        val addresses = MasqueClient.hostPrefixed(listOf(ip, ipv6))
        if (addresses.isEmpty()) {
            return BuildResult(JsonObject(), "${displayTypeAndName()}: at least one local address is required")
        }
        val target = if (uri.isNotBlank()) runCatching { java.net.URI(uri) }.getOrNull() else null
        if (uri.isNotBlank() && (target == null || !target.scheme.equals("https", ignoreCase = true) || target.host.isNullOrBlank() || target.rawUserInfo != null || target.rawFragment != null)) {
            return BuildResult(JsonObject(), "${displayTypeAndName()}: valid HTTPS URI is required")
        }
        if (network_list.isNotBlank() && network_list !in VALID_NETWORK_LISTS) return BuildResult(JsonObject(), "${displayTypeAndName()}: invalid network_list")
        val obj = JsonObject()
        obj["type"] = "masque-client"
        val base = baseBuild(ctx)
        base.remove("tls_fragment")
        obj.merge(base)
        obj["profile"] = "cloudflare"
        if (target != null) {
            val headers = JsonObject()
            headers["Host"] = target.rawAuthority
            obj["headers"] = headers
            obj["path"] = target.rawPath.orEmpty().ifEmpty { "/" } + (target.rawQuery?.let { "?$it" } ?: "")
        }
        if (idle_timeout.isNotBlank()) obj["tunnel_idle_timeout"] = idle_timeout
        obj["private_key"] = private_key
        obj["public_key"] = public_key
        obj["address"] = io.nekohasekai.sagernet.outbound.json.JsonValues.stringArray(addresses)
        if (network_list.isNotBlank()) obj["network_list"] = network_list
        obj["version"] = if (vhttp == "h2") 2 else 3
        if (vhttp == "h2" || vhttp == "h3") {
            obj["disable_version_fallback"] = true
        }
        if (mtu > 0) obj["mtu"] = mtu
        if (keep_alive_period.isNotEmpty()) obj["keep_alive_period"] = keep_alive_period
        tls.enabled = true
        val tlsObj = tls.build(ctx)
        tlsObj.remove("reality")
        if (vhttp != "h2") tlsObj.remove("utls")
        if (tlsObj.isNotEmpty()) obj["tls"] = tlsObj
        return BuildResult(obj)
    }

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (profile.isNotEmpty()) {
            issues.addIssue(Severity.Error, "profile", Validation.oneOf(profile, VALID_PROFILES), profile)
        }
        if (vhttp.isNotEmpty()) {
            issues.addIssue(Severity.Error, "vhttp", Validation.oneOf(vhttp, VALID_VHTTP), vhttp)
        }
        val isStandard = profile == "standard"
        if (isStandard) {
            issues.addIssue(Severity.Error, "uri", Validation.url(uri, listOf("https"), Empty.Required), uri)
            if (vhttp == "h2") {
                issues.addIssue(Severity.Error, "vhttp", vtr(R.string.validation_masque_standard_no_h2), vhttp)
            }
        } else {
            issues.addIssue(Severity.Error, "private_key", validateKey(private_key))
            issues.addIssue(Severity.Error, "public_key", validateKey(public_key))
        }
        if (ip.isBlank() && ipv6.isBlank()) {
            issues.addIssue(Severity.Error, "ip", vtr(R.string.validation_masque_address_required))
        } else {
            if (ip.isNotBlank()) {
                issues.addIssue(Severity.Error, "ip", Validation.cidr(ip, Family.V4, allowBareIp = true), ip)
            }
            if (ipv6.isNotBlank()) {
                issues.addIssue(Severity.Error, "ipv6", Validation.cidr(ipv6, Family.V6, allowBareIp = true), ipv6)
            }
        }
        if (mtu < 0 || mtu > 65535) {
            issues.addIssue(Severity.Error, "mtu", Validation.int(mtu.toString(), 0, 65535), mtu.toString())
        } else if (mtu > MAX_H2_MTU && (vhttp == "h2" || (!isStandard && (vhttp.isEmpty() || vhttp == "auto")))) {
            issues.addIssue(Severity.Error, "mtu", vtr(R.string.validation_masque_h2_mtu, MAX_H2_MTU.toString()), mtu.toString())
        }
        issues.addIssue(Severity.Error, "idle_timeout", Validation.duration(idle_timeout), idle_timeout)
        issues.addIssue(
            Severity.Error,
            "keep_alive_period",
            Validation.duration(keep_alive_period, Validation.DurationRule(allowNegative = true)),
            keep_alive_period,
        )
        if (network_list.isNotEmpty()) {
            issues.addIssue(Severity.Error, "network_list", Validation.oneOf(network_list, VALID_NETWORK_LISTS), network_list)
        }
    }

    private fun validateKey(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return vtr(R.string.validation_required)
        val b64Err = Validation.base64(trimmed, Empty.Required)
        if (b64Err.isNotEmpty() || trimmed.length % 4 != 0) {
            return vtr(R.string.validation_masque_key)
        }
        return ""
    }

    companion object {
        const val DEFAULT_CLOUDFLARE_SNI = "consumer-masque.cloudflareclient.com"
        const val MAX_H2_MTU = 16000
        @JvmField val VALID_PROFILES = listOf("cloudflare", "standard")
        @JvmField val VALID_VHTTP = listOf("auto", "h3", "h2")
        @JvmField val VALID_NETWORK_LISTS = listOf("tcp", "udp")
    }
}
