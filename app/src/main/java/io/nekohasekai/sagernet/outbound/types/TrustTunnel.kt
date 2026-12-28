package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.common.TLS_UNSAFE_FINGERPRINT
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vplural
import io.nekohasekai.sagernet.validation.vtr

/** Valid TrustTunnel QUIC congestion controls in v4war-core (`sing-box.json`). */
val trustTunnelCongestionControls = listOf("", "bbr", "cubic", "reno")

val trustTunnelNetworks = listOf("", "tcp", "udp")

object TrustTunnelChecks {
    @JvmStatic
    fun trustTunnelCredentials(username: String, password: String): String {
        if (username.isNotBlank() && password.isNotEmpty()) return ""
        return vtr(R.string.validation_trusttunnel_credentials)
    }
}

/** TrustTunnel outbound aligned with `v4war-sing-box/option/trusttunnel.go` (`TrustTunnelOutboundOptions`). */
class TrustTunnel : Outbound("trusttunnel") {
    @JvmField var username: String = ""
    @JvmField var password: String = ""
    /** "", "tcp", or "udp". */
    @JvmField var network: String = ""
    @JvmField var quic: Boolean = false
    /** "", "bbr", "cubic", or "reno". */
    @JvmField var congestion_control: String = ""
    @JvmField var health_check: Boolean = false
    @JvmField var idle_timeout: String = ""
    @JvmField var tls: Tls = Tls()

    override fun hasTls(): Boolean = true
    override fun mustTls(): Boolean = true
    override fun dropsReality(): Boolean = quic
    override fun getTls(): Tls = tls

    /**
     * Deep link `tt://?<base64url TLV payload>` (DEEP_LINK.md in TrustTunnel/TrustTunnel).
     * Unsupported legacy fields (`0x0B` client_random, `0x0F` client_random_auth_key) are skipped cleanly;
     * if `0x03` custom_sni is present while `0x01` SNI is absent, it fills `tls.server_name`.
     */
    fun parseFromDeepLink(payload: String): Boolean {
        val data = Base64Strict.decodeLenient(payload, urlSafe = true)
        if (data.isEmpty()) return false
        var haveAddress = false
        var extraAddresses = 0
        var customSni = ""
        val cursor = ByteCursor(data)
        while (cursor.pos < data.size) {
            val tag = cursor.readVarInt() ?: return false
            val length = cursor.readVarInt() ?: return false
            if (length > cursor.remaining.toLong()) return false
            val value = data.copyOfRange(cursor.pos, cursor.pos + length.toInt())
            cursor.pos += length.toInt()
            val text = String(value, Charsets.UTF_8)
            val flag = value.isNotEmpty() && value[0].toInt() != 0
            when (tag) {
                0x00L -> {
                    val version = ByteCursor(value).readVarInt()
                    if (version == null || version > 2) return false
                }
                0x01L -> tls.server_name = text
                0x02L -> {
                    if (haveAddress) {
                        extraAddresses++
                    } else {
                        val address = LinkParser.parse("tt://$text")
                        if (!address.isValid || address.host.isEmpty()) return false
                        server = address.host
                        serverPort = address.port(443)
                        haveAddress = true
                    }
                }
                0x03L -> customSni = text.trim()
                0x05L -> username = text
                0x06L -> password = text
                0x07L -> tls.insecure = flag
                0x08L -> {
                    tls.certificate = derChainToPem(value)
                    if (tls.certificate.isEmpty()) return false
                }
                0x09L -> quic = value.isNotEmpty() && value[0].toInt() == 2
                0x0AL -> if (flag) tls.saveFragmentState(1)
                0x0CL -> name = text
                0x0EL -> if (!text.startsWith("https://")) return false
            }
        }
        if (tls.server_name.isEmpty() && customSni.isNotEmpty()) tls.server_name = customSni
        if (extraAddresses > 0) {
            ParseDiag.warn("address", vplural(R.plurals.validation_trusttunnel_extra_addresses, extraAddresses))
        }
        tls.enabled = true
        return haveAddress && tls.server_name.isNotEmpty() && username.isNotEmpty() && password.isNotEmpty()
    }

    /** A `tt://` link without a host but with a query is the TLV deep link; otherwise standard URL. */
    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        if (url.host.isEmpty()) {
            val payload = rawQuery(link)
            if (payload != null) return parseFromDeepLink(payload)
        }
        val q = url.query
        super.parseFromLink(url)
        username = url.userName
        password = url.password

        if (q.has("health_check")) {
            val raw = q.value("health_check").trim().lowercase()
            health_check = raw == "true" || raw == "1"
        }
        if (q.has("quic")) {
            val raw = q.value("quic").trim().lowercase()
            quic = raw.isEmpty() || raw == "true" || raw == "1"
        }
        if (q.has("congestion_control")) {
            quic = true
            congestion_control = importCongestion(q.value("congestion_control"))
        } else if (q.has("quic_congestion_control")) {
            quic = true
            congestion_control = importCongestion(q.value("quic_congestion_control"))
        }
        if (q.has("network")) network = importNetwork(q.value("network"))
        if (q.has("idle_timeout")) idle_timeout = q.value("idle_timeout").trim()

        tls.parseFromLink(url)
        if (tls.server_name.isEmpty() && q.has("custom_sni")) {
            tls.server_name = q.value("custom_sni").trim()
        }
        tls.enabled = true

        if (serverPort == 0) serverPort = 443
        return !(username.isEmpty() || password.isEmpty() || server.isEmpty())
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "trusttunnel") return false
        super.parseFromJson(obj)
        if (obj.contains("username")) username = obj.string("username")
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("network")) {
            network = if (obj.isArray("network")) {
                importNetwork(obj.array("network").strings().joinToString(","))
            } else {
                importNetwork(obj.string("network"))
            }
        }
        if (obj.contains("health_check")) health_check = obj.bool("health_check")
        if (obj.contains("quic")) quic = obj.bool("quic")
        if (obj.contains("quic_congestion_control")) {
            congestion_control = importCongestion(obj.string("quic_congestion_control"))
        }
        if (obj.contains("idle_timeout")) idle_timeout = obj.string("idle_timeout").trim()
        if (obj.contains("tls")) tls.parseFromJson(obj.obj("tls"))
        tls.enabled = true
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("tt")
        if (username.isNotEmpty()) url.setUserName(username)
        if (password.isNotEmpty()) url.setPassword(password)
        url.host = server
        url.port = serverPort
        if (name.isNotEmpty()) url.fragment = name

        if (network.isNotEmpty()) url.addQueryItem("network", network)
        if (health_check) url.addQueryItem("health_check", "true")
        if (quic) url.addQueryItem("congestion_control", canonicalCongestion(congestion_control).ifEmpty { "bbr" })
        if (idle_timeout.isNotEmpty()) url.addQueryItem("idle_timeout", idle_timeout)

        url.addQueryItems(tls.exportToLink())
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    override fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["type"] = "trusttunnel"
        obj.merge(baseExportToJson())
        writeFields(obj, congestion_control)
        if (tls.enabled) obj["tls"] = tls.exportToJson()
        return obj
    }

    override fun build(ctx: BuildContext): BuildResult {
        val obj = JsonObject()
        obj["type"] = "trusttunnel"
        val base = baseBuild(ctx)
        // TrustTunnelOutboundOptions sets `additionalProperties: false` and carries fragment inside `tls`.
        base.remove("tls_fragment")
        obj.merge(base)
        writeFields(obj, canonicalCongestion(congestion_control))
        tls.enabled = true
        val tlsObject = tls.build(ctx)
        val unsafeFingerprint = tls.utls.fingerPrint.trim().equals(TLS_UNSAFE_FINGERPRINT, ignoreCase = true)
        if (quic) {
            tlsObject.remove("utls")
            tlsObject.remove("reality")
        } else if (!tlsObject.contains("utls") && !unsafeFingerprint) {
            tlsObject["utls"] = jsonObjectOf("enabled" to true, "fingerprint" to "chrome")
        }
        obj["tls"] = tlsObject
        return BuildResult(obj)
    }

    private fun writeFields(obj: JsonObject, congestion: String) {
        if (username.isNotEmpty()) obj["username"] = username
        if (password.isNotEmpty()) obj["password"] = password
        if (network in VALID_NETWORKS) obj["network"] = network
        if (health_check) obj["health_check"] = health_check
        if (quic) {
            obj["quic"] = true
            val normalized = if (congestion in VALID_CONGESTIONS) congestion else ""
            if (normalized.isNotEmpty()) obj["quic_congestion_control"] = normalized
        }
        if (idle_timeout.isNotEmpty()) obj["idle_timeout"] = idle_timeout
    }

    override fun displayType(): String = "TrustTunnel"

    override fun security(): SecurityInfo = securityFromTls(if (quic) "QUIC" else "")

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "username", TrustTunnelChecks.trustTunnelCredentials(username, password))
        issues.addIssue(Severity.Error, "network", Validation.oneOf(network, trustTunnelNetworks), network)
        if (quic && congestion_control.isNotEmpty()) {
            issues.addIssue(
                Severity.Error,
                "quic_congestion_control",
                Validation.oneOf(congestion_control.trim().lowercase(), trustTunnelCongestionControls),
                congestion_control,
            )
        }
        issues.addIssue(Severity.Error, "idle_timeout", Validation.duration(idle_timeout), idle_timeout)
    }

    private class ByteCursor(private val data: ByteArray) {
        var pos = 0
        val remaining: Int get() = data.size - pos

        fun readVarInt(): Long? {
            if (pos >= data.size) return null
            val first = data[pos].toInt() and 0xFF
            val length = 1 shl (first shr 6)
            if (pos + length > data.size) return null
            var value = (first and 0x3F).toLong()
            for (i in 1 until length) value = (value shl 8) or (data[pos + i].toLong() and 0xFF)
            pos += length
            return value
        }
    }

    companion object {
        @JvmField val VALID_CONGESTIONS = listOf("bbr", "cubic", "reno")
        @JvmField val VALID_NETWORKS = listOf("tcp", "udp")

        private fun canonicalCongestion(value: String): String {
            val normalized = value.trim().lowercase().replace(' ', '_')
            return if (normalized in VALID_CONGESTIONS) normalized else if (normalized.isEmpty()) "" else "bbr"
        }

        private fun importCongestion(value: String): String {
            val raw = value.trim().lowercase().replace(' ', '_')
            if (raw.isEmpty()) return ""
            val message = Validation.oneOf(raw, trustTunnelCongestionControls)
            if (!ParseDiag.active() || acceptOptional("quic_congestion_control", message, raw)) {
                return if (raw in VALID_CONGESTIONS) raw else "bbr"
            }
            return ""
        }

        private fun importNetwork(raw: String): String {
            val items = Validation.items(raw.trim().lowercase(), Validation.Split.Comma)
            if (items.all { it == "tcp" || it == "udp" }) {
                return if ("tcp" in items && "udp" in items) "" else items.firstOrNull() ?: ""
            }
            return ""
        }

        private fun rawQuery(link: String): String? {
            val hash = link.indexOf('#')
            val head = if (hash >= 0) link.substring(0, hash) else link
            val question = head.indexOf('?')
            return if (question >= 0) head.substring(question + 1) else null
        }

        private fun derChainToPem(chain: ByteArray): MutableList<String> {
            val lines = ArrayList<String>()
            var pos = 0
            while (pos + 2 <= chain.size && (chain[pos].toInt() and 0xFF) == 0x30) {
                var headerLength = 2
                var length = chain[pos + 1].toLong() and 0xFF
                if ((length and 0x80L) != 0L) {
                    val lengthBytes = (length and 0x7FL).toInt()
                    if (lengthBytes == 0 || lengthBytes > 4 || pos + 2 + lengthBytes > chain.size) return ArrayList()
                    length = 0
                    for (i in 0 until lengthBytes) length = (length shl 8) or (chain[pos + 2 + i].toLong() and 0xFF)
                    headerLength += lengthBytes
                }
                val total = headerLength.toLong() + length
                if (pos + total > chain.size) return ArrayList()
                lines.add("-----BEGIN CERTIFICATE-----")
                val encoded = Base64Strict.encode(chain.copyOfRange(pos, pos + total.toInt()))
                var i = 0
                while (i < encoded.length) {
                    lines.add(encoded.substring(i, minOf(i + 64, encoded.length)))
                    i += 64
                }
                lines.add("-----END CERTIFICATE-----")
                pos += total.toInt()
            }
            return if (pos == chain.size) lines else ArrayList()
        }
    }
}
