package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.ParsedLink
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.jsonStringList

/** xrayTLS (xrayStreamSetting.h, xrayStreamSetting.cpp). No insecure flag is modelled. */
class XrayTls {
    @JvmField var serverName: String = ""
    @JvmField var pinnedPeerCertSha256: String = ""
    @JvmField var verifyPeerCertByName: String = ""
    @JvmField var alpn: MutableList<String> = ArrayList()
    @JvmField var fingerprint: String = ""
    /** Colon separated, as Xray takes it. */
    @JvmField var cipherSuites: String = ""
    /** Base64 ECHConfigList, or "<query domain>+<DoH url>" for Xray to fetch it itself. */
    @JvmField var echConfigList: String = ""
    /** Only stored; the global xray_use_system_ca also turns it on at build time ([useXraySystemCA]). */
    @JvmField var useSystemCA: Boolean = false
    /** Skip TLS certificate verification (restored in patched theyusa/xray-core). */
    @JvmField var allowInsecure: Boolean = false

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayTLS::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("sni")) serverName = q.value("sni")
        if (q.has("peer")) serverName = q.value("peer")
        if (q.has("server_name")) serverName = q.value("server_name")
        if (q.has("pcs")) pinnedPeerCertSha256 = q.valueFully("pcs")
        else if (q.has("pinSHA256")) pinnedPeerCertSha256 = q.valueFully("pinSHA256")
        if (q.has("vcn")) verifyPeerCertByName = q.valueFully("vcn")
        if (q.has("alpn")) alpn = QtStrings.splitList(q.valueFully("alpn"))
        if (q.has("fp")) fingerprint = xrayKnownFingerprint(q.value("fp"), false, "fp")
        if (q.has("cs")) cipherSuites = splitCipherSuites(q.valueFully("cs")).joinToString(":")
        if (q.has("ech")) echConfigList = q.valueFully("ech").trim()
        for (key in listOf("allowInsecure", "allow_insecure", "insecure", "skip-cert-verify", "skip_cert_verify")) {
            if (q.has(key)) {
                allowInsecure = q.value(key).let { it == "1" || it.equals("true", ignoreCase = true) }
            }
        }
        return true
    }

    /** xrayTLS::ParseFromJson: also the DB loader, so only an import normalises or drops values. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("serverName")) serverName = obj.string("serverName").trim()
        if (obj.contains("pinnedPeerCertSha256")) pinnedPeerCertSha256 = obj.string("pinnedPeerCertSha256")
        if (obj.contains("verifyPeerCertByName")) verifyPeerCertByName = obj.string("verifyPeerCertByName")
        val importing = ParseDiag.active()
        if (obj.contains("alpn")) {
            alpn = jsonStringList(obj["alpn"], "tlsSettings.alpn")
            // Xray's StringList also takes one comma-separated string.
            if (importing) alpn = QtStrings.splitList(alpn.joinToString(","))
        }
        if (obj.contains("fingerprint")) {
            val value = obj.string("fingerprint")
            fingerprint = if (importing) xrayKnownFingerprint(value, false, "tlsSettings.fingerprint") else value
        }
        if (obj.contains("cipherSuites")) cipherSuites = obj.string("cipherSuites")
        if (obj.contains("echConfigList")) echConfigList = obj.string("echConfigList")
        if (obj.contains("useSystemCA")) useSystemCA = obj.bool("useSystemCA")
        if (obj.contains("allowInsecure")) allowInsecure = obj.bool("allowInsecure")
        return true
    }

    /** xrayTLS::ParseFromClash. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        serverName = proxy.string("servername").ifEmpty { proxy.string("sni") }.ifEmpty { proxy.string("server") }
        for (item in proxy.strings("alpn")) {
            val protocol = item.trim()
            if (protocol.isNotEmpty()) alpn.add(protocol)
        }
        // mihomo's fingerprint is the certificate pin in hex, which validate checks as for pcs; client-fingerprint is the uTLS hello.
        val pin = proxy.string("fingerprint")
        if (pin.isNotEmpty()) pinnedPeerCertSha256 = pin.trim()
        // Xray's "unsafe" is Go's own TLS, which mihomo's "none" asks for; an empty fingerprint would mean Chrome.
        val clientFingerprint = proxy.string("client-fingerprint")
        allowInsecure = proxy.bool("skip-cert-verify") || proxy.bool("allow-insecure") || proxy.bool("insecure")
        if (isClashNoFingerprint(clientFingerprint)) {
            fingerprint = TLS_UNSAFE_FINGERPRINT
        } else if (clientFingerprint.isNotEmpty()) {
            fingerprint = xrayKnownFingerprint(clientFingerprint, false, "client-fingerprint")
        }
        return true
    }

    /** xrayTLS::ExportToLink: sni is always written. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        q.add("sni" to serverName)
        if (pinnedPeerCertSha256.isNotEmpty()) q.add("pcs" to pinnedPeerCertSha256)
        if (verifyPeerCertByName.isNotEmpty()) q.add("vcn" to verifyPeerCertByName)
        if (alpn.isNotEmpty()) q.add("alpn" to alpn.joinToString(","))
        if (fingerprint.isNotEmpty()) q.add("fp" to fingerprint)
        if (cipherSuites.isNotEmpty()) q.add("cs" to cipherSuites)
        if (echConfigList.isNotEmpty()) q.add("ech" to echConfigList)
        if (allowInsecure) q.add("allowInsecure" to "1")
        return q
    }

    /** xrayTLS::ExportToJson: serverName is always written. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["serverName"] = Hosts.toAceHost(serverName)
        if (pinnedPeerCertSha256.isNotEmpty()) obj["pinnedPeerCertSha256"] = pinnedPeerCertSha256
        if (verifyPeerCertByName.isNotEmpty()) obj["verifyPeerCertByName"] = verifyPeerCertByName
        if (alpn.isNotEmpty()) obj["alpn"] = JsonValues.stringArray(alpn)
        if (fingerprint.isNotEmpty()) obj["fingerprint"] = fingerprint
        if (cipherSuites.isNotEmpty()) obj["cipherSuites"] = cipherSuites
        if (echConfigList.isNotEmpty()) obj["echConfigList"] = echConfigList
        if (useSystemCA) obj["useSystemCA"] = true
        if (allowInsecure) obj["allowInsecure"] = true
        return obj
    }

    /** xrayTLS::Build. */
    fun build(ctx: BuildContext): JsonObject {
        val obj = exportToJson()
        if (ctx.utlsFingerprint.isNotEmpty() && (ctx.forceUtlsFingerprint || fingerprint.isEmpty())) {
            obj["fingerprint"] = ctx.utlsFingerprint
        }
        if (allowInsecure || ctx.skipCert) obj["allowInsecure"] = true
        return obj
    }
}

/** xrayReality (xrayStreamSetting.h, xrayStreamSetting.cpp). `password` is the public key. */
class XrayReality {
    @JvmField var serverName: String = ""
    @JvmField var fingerprint: String = ""
    @JvmField var password: String = ""
    @JvmField var shortId: String = ""
    @JvmField var spiderX: String = ""
    /** The server's ML-DSA-65 public key ("pqv" in links), which signs the REALITY certificate. */
    @JvmField var mldsa65Verify: String = ""

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayReality::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("sni")) serverName = q.value("sni")
        if (q.has("peer")) serverName = q.value("peer")
        if (q.has("pbk")) password = importRealityPublicKey(q.value("pbk"), "pbk")
        if (q.has("fp")) fingerprint = xrayKnownFingerprint(q.value("fp"), true, "fp")
        if (q.has("sid")) shortId = q.value("sid").trim()
        if (q.has("spx")) {
            val value = q.valueFully("spx")
            if (acceptOptional("spx", XrayChecks.xraySpiderX(value), value)) spiderX = value
        }
        if (q.has("pqv")) mldsa65Verify = q.valueFully("pqv").trim()
        return true
    }

    /** xrayReality::ParseFromJson: also the DB loader, so only an import drops or reports values. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("serverName")) serverName = obj.string("serverName").trim()
        if (obj.contains("fingerprint")) {
            val value = obj.string("fingerprint")
            fingerprint = if (ParseDiag.active()) xrayKnownFingerprint(value, true, "realitySettings.fingerprint") else value
        }
        // Xray reads publicKey, the older name, when password is empty.
        if (obj.contains("password") || obj.contains("publicKey")) {
            val field = if (obj.string("password").trim().isEmpty()) "publicKey" else "password"
            val key = obj.string(field)
            password = if (ParseDiag.active()) importRealityPublicKey(key, "realitySettings.$field") else key.trim()
        }
        if (obj.contains("shortId")) shortId = obj.string("shortId").trim()
        if (obj.contains("spiderX")) {
            val value = obj.string("spiderX")
            if (!ParseDiag.active() || acceptOptional("realitySettings.spiderX", XrayChecks.xraySpiderX(value), value)) spiderX = value
        }
        if (obj.contains("mldsa65Verify")) mldsa65Verify = obj.string("mldsa65Verify").trim()
        return true
    }

    /** xrayReality::ParseFromClash. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        serverName = proxy.string("servername").ifEmpty { proxy.string("sni") }.ifEmpty { proxy.string("server") }
        // REALITY needs uTLS, so mihomo's "none" leaves Xray's default.
        val clientFingerprint = proxy.string("client-fingerprint")
        if (clientFingerprint.isNotEmpty() && !isClashNoFingerprint(clientFingerprint)) {
            fingerprint = xrayKnownFingerprint(clientFingerprint, true, "client-fingerprint")
        }
        val opts = proxy.obj("reality-opts")
        val publicKey = opts.string("public-key")
        if (publicKey.isNotEmpty()) password = importRealityPublicKey(publicKey, "reality-opts.public-key")
        val id = opts.string("short-id")
        if (id.isNotEmpty()) shortId = id.trim()
        return true
    }

    /** xrayReality::ExportToLink. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        q.add("sni" to serverName)
        if (fingerprint.isNotEmpty()) q.add("fp" to fingerprint)
        if (password.isNotEmpty()) q.add("pbk" to password)
        if (shortId.isNotEmpty()) q.add("sid" to shortId)
        if (spiderX.isNotEmpty()) q.add("spx" to spiderX)
        if (mldsa65Verify.isNotEmpty()) q.add("pqv" to mldsa65Verify)
        return q
    }

    /** xrayReality::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["serverName"] = Hosts.toAceHost(serverName)
        if (fingerprint.isNotEmpty()) obj["fingerprint"] = fingerprint
        if (password.isNotEmpty()) obj["password"] = password
        if (shortId.isNotEmpty()) obj["shortId"] = shortId
        if (spiderX.isNotEmpty()) obj["spiderX"] = spiderX
        if (mldsa65Verify.isNotEmpty()) obj["mldsa65Verify"] = mldsa65Verify
        return obj
    }

    /** xrayReality::Build: REALITY needs a uTLS hello and fails on "unsafe"; Xray's own default (chrome) takes over. */
    fun build(ctx: BuildContext): JsonObject {
        val obj = exportToJson()
        if (ctx.utlsFingerprint.isNotEmpty() && (ctx.forceUtlsFingerprint || fingerprint.isEmpty())) {
            obj["fingerprint"] = ctx.utlsFingerprint
        }
        if (obj.string("fingerprint").lowercase() == TLS_UNSAFE_FINGERPRINT) obj.remove("fingerprint")
        return obj
    }
}
