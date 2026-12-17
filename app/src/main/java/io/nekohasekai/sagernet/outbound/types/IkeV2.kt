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
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/**
 * Native L3 IKEv2 / IPsec client endpoint aligned with `v4war-sing-box` (`option.IKEv2ClientEndpointOptions`)
 * and `assets/schema/sing-box.json` (`type: "ikev2-client"`).
 */
class IkeV2 : Outbound("ikev2") {

    init {
        serverPort = DEFAULT_PORT
    }

    // Endpoint & transport
    @JvmField var transport: String = ""
    @JvmField var nat_traversal_port: Int = 0
    @JvmField var tcp_fallback: Boolean = false
    @JvmField var tcp_fallback_port: Int = 0
    @JvmField var local_id: String = ""
    @JvmField var remote_id: String = ""
    @JvmField var system: Boolean = false
    @JvmField var interface_name: String = ""
    @JvmField var mtu: Int = 0
    @JvmField var udp_mapping: String = ""
    @JvmField var udp_filtering: String = ""
    @JvmField var udp_nat_max: Long = 0L
    @JvmField var on_demand: Boolean = false

    // Auth & certificates
    @JvmField var username: String = ""
    @JvmField var password: String = ""
    @JvmField var pre_shared_key: String = ""
    @JvmField var certificate: MutableList<String> = ArrayList()
    @JvmField var certificate_path: String = ""
    @JvmField var client_certificate: MutableList<String> = ArrayList()
    @JvmField var client_certificate_path: String = ""
    @JvmField var client_key: MutableList<String> = ArrayList()
    @JvmField var client_key_path: String = ""

    // EAP-TLS sub-object (`IKEv2ClientEAPTLSOptions`)
    @JvmField var eap_tls_identity: String = ""
    @JvmField var eap_tls_server_name: String = ""
    @JvmField var eap_tls_certificate: MutableList<String> = ArrayList()
    @JvmField var eap_tls_certificate_path: String = ""
    @JvmField var eap_tls_client_certificate: MutableList<String> = ArrayList()
    @JvmField var eap_tls_client_certificate_path: String = ""
    @JvmField var eap_tls_client_key: MutableList<String> = ArrayList()
    @JvmField var eap_tls_client_key_path: String = ""

    // Protocol proposals & timers
    @JvmField var ike_proposals: MutableList<String> = ArrayList()
    @JvmField var esp_proposals: MutableList<String> = ArrayList()
    @JvmField var post_quantum: String = ""
    @JvmField var dpd_interval: String = ""
    @JvmField var ike_lifetime: String = ""
    @JvmField var child_lifetime: String = ""
    @JvmField var udp_timeout: String = ""

    override fun isEndpoint(): Boolean = true
    override fun hasServerEndpoint(): Boolean = true
    override fun displayType(): String = "IKEv2"

    override fun security(): SecurityInfo =
        SecurityInfo("IPsec / IKEv2", transport.uppercase().replace('_', '-'), SecurityLevel.Secure)

    override fun supportsCredentialStrip(): Boolean = true
    override fun stripCredentials() {
        password = ""
        pre_shared_key = ""
        client_key = ArrayList()
        client_key_path = ""
        eap_tls_client_key = ArrayList()
        eap_tls_client_key_path = ""
    }

    override fun stripForeignState(issues: MutableList<Issue>) {
        super.stripForeignState(issues)
        certificate_path = ""
        client_certificate_path = ""
        client_key_path = ""
        eap_tls_certificate_path = ""
        eap_tls_client_certificate_path = ""
        eap_tls_client_key_path = ""
    }

    override fun parseFromLink(link: String): Boolean {
        val trimmed = link.trim()
        if (!trimmed.startsWith("ikev2://", ignoreCase = true)) return false
        val url = LinkParser.parse(trimmed)
        if (!url.isValid && !url.invalidPortOnly) return false

        url.fragment?.let { name = it }
        server = Hosts.toAceHost(url.host)
        serverPort = url.port(DEFAULT_PORT).let { if (it > 0) it else DEFAULT_PORT }
        dial.parseFromLink(url)

        val q = url.query
        username = q.valueFully("username").ifEmpty { url.userName }
        password = q.valueFully("password").ifEmpty { url.password }
        pre_shared_key = q.valueFully("psk").ifEmpty { q.valueFully("pre_shared_key") }
        transport = q.value("transport").trim().lowercase()
        nat_traversal_port = q.value("natt_port").trim().toIntOrNull()?.takeIf { it in 0..65535 }
            ?: q.value("nat_traversal_port").trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
        tcp_fallback = parseBoolParam(q.value("tcp_fallback"))
        tcp_fallback_port = q.value("tcp_fallback_port").trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
        local_id = q.valueFully("local_id")
        remote_id = q.valueFully("remote_id")
        mtu = q.value("mtu").trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
        post_quantum = q.value("post_quantum").trim().lowercase().ifEmpty { q.value("pq").trim().lowercase() }
        ike_proposals = splitCsvOrLines(q.valueFully("ike_proposals"))
        esp_proposals = splitCsvOrLines(q.valueFully("esp_proposals"))
        dpd_interval = q.valueFully("dpd_interval")
        ike_lifetime = q.valueFully("ike_lifetime")
        child_lifetime = q.valueFully("child_lifetime")
        udp_timeout = q.valueFully("udp_timeout")
        on_demand = parseBoolParam(q.value("on_demand"))
        system = parseBoolParam(q.value("system"))
        interface_name = q.valueFully("interface_name").ifEmpty { q.valueFully("name") }
        udp_mapping = q.value("udp_mapping").trim().lowercase()
        udp_filtering = q.value("udp_filtering").trim().lowercase()
        udp_nat_max = q.value("udp_nat_max").trim().toLongOrNull()?.takeIf { it >= 0L } ?: 0L

        val ca = q.valueFully("certificate")
        if (ca.isNotEmpty()) certificate = splitLines(ca)
        val clientCert = q.valueFully("client_certificate")
        if (clientCert.isNotEmpty()) client_certificate = splitLines(clientCert)
        val clientKey = q.valueFully("client_key")
        if (clientKey.isNotEmpty()) client_key = splitLines(clientKey)

        eap_tls_identity = q.valueFully("eap_tls_identity")
        eap_tls_server_name = q.valueFully("eap_tls_server_name")
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        val rawType = obj.string("type")
        if (obj.isEmpty() || (rawType != "ikev2-client" && rawType != "ikev2")) return false
        super.parseFromJson(obj)
        if (serverPort <= 0) serverPort = DEFAULT_PORT

        if (obj.contains("transport")) transport = obj.string("transport").trim().lowercase()
        if (obj.contains("nat_traversal_port")) nat_traversal_port = obj.int("nat_traversal_port")
        if (obj.contains("tcp_fallback")) tcp_fallback = obj.bool("tcp_fallback")
        if (obj.contains("tcp_fallback_port")) tcp_fallback_port = obj.int("tcp_fallback_port")
        if (obj.contains("local_id")) local_id = obj.string("local_id")
        if (obj.contains("remote_id")) remote_id = obj.string("remote_id")
        if (obj.contains("system")) system = obj.bool("system")
        if (obj.contains("name")) interface_name = obj.string("name")
        if (obj.contains("mtu")) mtu = obj.int("mtu")
        if (obj.contains("udp_mapping")) udp_mapping = obj.string("udp_mapping").trim().lowercase()
        if (obj.contains("udp_filtering")) udp_filtering = obj.string("udp_filtering").trim().lowercase()
        if (obj.contains("udp_nat_max")) udp_nat_max = obj.integer("udp_nat_max")
        if (obj.contains("on_demand")) on_demand = obj.bool("on_demand")

        if (obj.contains("username")) username = obj.string("username")
        if (obj.contains("password")) password = obj.string("password")
        if (obj.contains("pre_shared_key")) pre_shared_key = obj.string("pre_shared_key")
        if (obj.contains("certificate")) certificate = VpnFileImport.listable(obj, "certificate")
        if (obj.contains("certificate_path")) certificate_path = obj.string("certificate_path")
        if (obj.contains("client_certificate")) client_certificate = VpnFileImport.listable(obj, "client_certificate")
        if (obj.contains("client_certificate_path")) client_certificate_path = obj.string("client_certificate_path")
        if (obj.contains("client_key")) client_key = VpnFileImport.listable(obj, "client_key")
        if (obj.contains("client_key_path")) client_key_path = obj.string("client_key_path")

        if (obj.isObject("eap_tls")) {
            val eap = obj.obj("eap_tls")
            if (eap.contains("identity")) eap_tls_identity = eap.string("identity")
            if (eap.contains("server_name")) eap_tls_server_name = eap.string("server_name")
            if (eap.contains("certificate")) eap_tls_certificate = VpnFileImport.listable(eap, "certificate")
            if (eap.contains("certificate_path")) eap_tls_certificate_path = eap.string("certificate_path")
            if (eap.contains("client_certificate")) eap_tls_client_certificate = VpnFileImport.listable(eap, "client_certificate")
            if (eap.contains("client_certificate_path")) eap_tls_client_certificate_path = eap.string("client_certificate_path")
            if (eap.contains("client_key")) eap_tls_client_key = VpnFileImport.listable(eap, "client_key")
            if (eap.contains("client_key_path")) eap_tls_client_key_path = eap.string("client_key_path")
        }

        if (obj.contains("ike_proposals")) ike_proposals = parseListOrCsv(obj["ike_proposals"])
        if (obj.contains("esp_proposals")) esp_proposals = parseListOrCsv(obj["esp_proposals"])
        if (obj.contains("post_quantum")) post_quantum = obj.string("post_quantum").trim().lowercase()
        if (obj.contains("dpd_interval")) dpd_interval = obj.variantString("dpd_interval")
        if (obj.contains("ike_lifetime")) ike_lifetime = obj.variantString("ike_lifetime")
        if (obj.contains("child_lifetime")) child_lifetime = obj.variantString("child_lifetime")
        if (obj.contains("udp_timeout")) udp_timeout = obj.variantString("udp_timeout")
        return true
    }

    override fun exportToLink(): String {
        val url = LinkBuilder("ikev2")
        if (username.isNotEmpty()) url.setUserName(username)
        if (password.isNotEmpty()) url.setPassword(password)
        url.host = server
        if (serverPort > 0) url.port = serverPort
        if (name.isNotEmpty()) url.fragment = name
        if (pre_shared_key.isNotEmpty()) url.addQueryItem("pre_shared_key", pre_shared_key)
        if (transport.isNotEmpty()) url.addQueryItem("transport", transport)
        if (nat_traversal_port > 0) url.addQueryItem("nat_traversal_port", nat_traversal_port.toString())
        if (tcp_fallback) url.addQueryItem("tcp_fallback", "1")
        if (tcp_fallback_port > 0) url.addQueryItem("tcp_fallback_port", tcp_fallback_port.toString())
        if (local_id.isNotEmpty()) url.addQueryItem("local_id", local_id)
        if (remote_id.isNotEmpty()) url.addQueryItem("remote_id", remote_id)
        if (mtu > 0) url.addQueryItem("mtu", mtu.toString())
        if (post_quantum.isNotEmpty()) url.addQueryItem("post_quantum", post_quantum)
        if (ike_proposals.isNotEmpty()) url.addQueryItem("ike_proposals", ike_proposals.joinToString(","))
        if (esp_proposals.isNotEmpty()) url.addQueryItem("esp_proposals", esp_proposals.joinToString(","))
        if (dpd_interval.isNotEmpty()) url.addQueryItem("dpd_interval", dpd_interval)
        if (ike_lifetime.isNotEmpty()) url.addQueryItem("ike_lifetime", ike_lifetime)
        if (child_lifetime.isNotEmpty()) url.addQueryItem("child_lifetime", child_lifetime)
        if (udp_timeout.isNotEmpty()) url.addQueryItem("udp_timeout", udp_timeout)
        if (on_demand) url.addQueryItem("on_demand", "1")
        if (system) url.addQueryItem("system", "1")
        if (interface_name.isNotEmpty()) url.addQueryItem("interface_name", interface_name)
        if (udp_mapping.isNotEmpty()) url.addQueryItem("udp_mapping", udp_mapping)
        if (udp_filtering.isNotEmpty()) url.addQueryItem("udp_filtering", udp_filtering)
        if (udp_nat_max > 0) url.addQueryItem("udp_nat_max", udp_nat_max.toString())
        if (eap_tls_identity.isNotEmpty()) url.addQueryItem("eap_tls_identity", eap_tls_identity)
        if (eap_tls_server_name.isNotEmpty()) url.addQueryItem("eap_tls_server_name", eap_tls_server_name)
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    private fun hasEapTls(): Boolean =
        eap_tls_identity.isNotEmpty() ||
            eap_tls_server_name.isNotEmpty() ||
            eap_tls_certificate.isNotEmpty() ||
            eap_tls_certificate_path.isNotEmpty() ||
            eap_tls_client_certificate.isNotEmpty() ||
            eap_tls_client_certificate_path.isNotEmpty() ||
            eap_tls_client_key.isNotEmpty() ||
            eap_tls_client_key_path.isNotEmpty()

    private fun buildEndpointObject(includeTag: Boolean, ctx: BuildContext?): JsonObject {
        val obj = JsonObject()
        obj["type"] = "ikev2-client"
        if (includeTag && name.isNotEmpty()) obj["tag"] = name
        if (ctx != null) obj.merge(dial.build(ctx)) else obj.merge(dial.exportToJson())

        if (server.isNotEmpty()) obj["server"] = server
        if (serverPort > 0) obj["server_port"] = serverPort
        if (system) obj["system"] = true
        if (interface_name.isNotEmpty()) obj["name"] = interface_name
        if (mtu > 0) obj["mtu"] = mtu
        if (udp_mapping.isNotEmpty()) obj["udp_mapping"] = udp_mapping
        if (udp_filtering.isNotEmpty()) obj["udp_filtering"] = udp_filtering
        if (udp_nat_max > 0) obj["udp_nat_max"] = udp_nat_max

        if (ike_proposals.isNotEmpty()) obj["ike_proposals"] = JsonValues.stringArray(ike_proposals)
        if (esp_proposals.isNotEmpty()) obj["esp_proposals"] = JsonValues.stringArray(esp_proposals)
        if (post_quantum.isNotEmpty()) obj["post_quantum"] = post_quantum
        if (dpd_interval.isNotEmpty()) obj["dpd_interval"] = dpd_interval
        if (ike_lifetime.isNotEmpty()) obj["ike_lifetime"] = ike_lifetime
        if (child_lifetime.isNotEmpty()) obj["child_lifetime"] = child_lifetime

        if (transport.isNotEmpty()) obj["transport"] = transport
        if (nat_traversal_port > 0) obj["nat_traversal_port"] = nat_traversal_port
        if (tcp_fallback) obj["tcp_fallback"] = true
        if (tcp_fallback_port > 0) obj["tcp_fallback_port"] = tcp_fallback_port
        if (local_id.isNotEmpty()) obj["local_id"] = local_id
        if (remote_id.isNotEmpty()) obj["remote_id"] = remote_id

        if (certificate_path.isNotEmpty()) {
            obj["certificate_path"] = certificate_path
        } else if (certificate.isNotEmpty()) {
            obj["certificate"] = JsonValues.stringArray(certificate)
        }
        if (pre_shared_key.isNotEmpty()) obj["pre_shared_key"] = pre_shared_key
        if (username.isNotEmpty()) obj["username"] = username
        if (password.isNotEmpty()) obj["password"] = password
        if (client_certificate_path.isNotEmpty()) {
            obj["client_certificate_path"] = client_certificate_path
        } else if (client_certificate.isNotEmpty()) {
            obj["client_certificate"] = JsonValues.stringArray(client_certificate)
        }
        if (client_key_path.isNotEmpty()) {
            obj["client_key_path"] = client_key_path
        } else if (client_key.isNotEmpty()) {
            obj["client_key"] = JsonValues.stringArray(client_key)
        }

        if (hasEapTls()) {
            val eap = JsonObject()
            if (eap_tls_identity.isNotEmpty()) eap["identity"] = eap_tls_identity
            if (eap_tls_server_name.isNotEmpty()) eap["server_name"] = eap_tls_server_name
            if (eap_tls_certificate_path.isNotEmpty()) {
                eap["certificate_path"] = eap_tls_certificate_path
            } else if (eap_tls_certificate.isNotEmpty()) {
                eap["certificate"] = JsonValues.stringArray(eap_tls_certificate)
            }
            if (eap_tls_client_certificate_path.isNotEmpty()) {
                eap["client_certificate_path"] = eap_tls_client_certificate_path
            } else if (eap_tls_client_certificate.isNotEmpty()) {
                eap["client_certificate"] = JsonValues.stringArray(eap_tls_client_certificate)
            }
            if (eap_tls_client_key_path.isNotEmpty()) {
                eap["client_key_path"] = eap_tls_client_key_path
            } else if (eap_tls_client_key.isNotEmpty()) {
                eap["client_key"] = JsonValues.stringArray(eap_tls_client_key)
            }
            obj["eap_tls"] = eap
        }

        if (udp_timeout.isNotEmpty()) obj["udp_timeout"] = udp_timeout
        if (on_demand) obj["on_demand"] = true
        return obj
    }

    override fun exportToJson(): JsonObject = buildEndpointObject(includeTag = true, ctx = null)

    override fun build(ctx: BuildContext): BuildResult = BuildResult(buildEndpointObject(includeTag = false, ctx = ctx))

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        issues.addIssue(Severity.Error, "transport", Validation.oneOf(transport, TRANSPORTS), transport)
        issues.addIssue(Severity.Error, "post_quantum", Validation.oneOf(post_quantum, POST_QUANTUM_MODES), post_quantum)
        issues.addIssue(Severity.Error, "udp_mapping", Validation.oneOf(udp_mapping, UDP_NAT_BEHAVIORS), udp_mapping)
        issues.addIssue(Severity.Error, "udp_filtering", Validation.oneOf(udp_filtering, UDP_NAT_BEHAVIORS), udp_filtering)

        if (nat_traversal_port != 0) {
            issues.addIssue(Severity.Error, "nat_traversal_port", Validation.port(nat_traversal_port.toString()), nat_traversal_port.toString())
        }
        if (tcp_fallback_port != 0) {
            issues.addIssue(Severity.Error, "tcp_fallback_port", Validation.port(tcp_fallback_port.toString()), tcp_fallback_port.toString())
        }
        if (mtu != 0) {
            issues.addIssue(Severity.Error, "mtu", Validation.int(mtu.toString(), 0, 65535), mtu.toString())
        }

        issues.addIssue(Severity.Error, "dpd_interval", Validation.duration(dpd_interval), dpd_interval)
        issues.addIssue(Severity.Error, "ike_lifetime", Validation.duration(ike_lifetime), ike_lifetime)
        issues.addIssue(Severity.Error, "child_lifetime", Validation.duration(child_lifetime), child_lifetime)
        issues.addIssue(Severity.Error, "udp_timeout", Validation.duration(udp_timeout), udp_timeout)

        val certPairErr = OpenConnectChecks.openConnectCertificatePair(
            client_certificate, client_certificate_path, client_key, client_key_path,
        )
        if (certPairErr.isNotEmpty()) issues.addIssue(Severity.Error, "client_certificate", certPairErr)

        val eapCertPairErr = OpenConnectChecks.openConnectCertificatePair(
            eap_tls_client_certificate, eap_tls_client_certificate_path, eap_tls_client_key, eap_tls_client_key_path,
        )
        if (eapCertPairErr.isNotEmpty()) issues.addIssue(Severity.Error, "eap_tls.client_certificate", eapCertPairErr)

        val hasCertPair = (client_certificate.isNotEmpty() || client_certificate_path.isNotBlank()) &&
            (client_key.isNotEmpty() || client_key_path.isNotBlank())
        val hasEapTlsPair = (eap_tls_client_certificate.isNotEmpty() || eap_tls_client_certificate_path.isNotBlank()) &&
            (eap_tls_client_key.isNotEmpty() || eap_tls_client_key_path.isNotBlank())
        val hasPsk = pre_shared_key.isNotEmpty()
        val hasUser = username.isNotEmpty()

        if (!hasPsk && !hasUser && !hasCertPair && !hasEapTlsPair) {
            issues.addIssue(Severity.Error, "pre_shared_key", vtr(R.string.validation_ikev2_auth_missing))
        }
    }

    companion object {
        const val DEFAULT_PORT = 500
        val TRANSPORTS = listOf("udp", "udp_encapsulation", "tcp")
        val POST_QUANTUM_MODES = listOf("preferred", "required")
        val UDP_NAT_BEHAVIORS = listOf("endpoint_independent", "address_dependent", "address_and_port_dependent")

        private fun parseBoolParam(raw: String): Boolean {
            val t = raw.trim().lowercase()
            return t == "1" || t == "true" || t == "yes" || t == "on"
        }

        private fun splitCsvOrLines(raw: String): MutableList<String> =
            raw.split(',', '\n').map { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }

        private fun splitLines(raw: String): MutableList<String> =
            QtStrings.splitSkipEmpty(raw, "\n")

        private fun parseListOrCsv(value: Any?): MutableList<String> = when (value) {
            is String -> splitCsvOrLines(value)
            is JsonArray -> value.strings().map { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }
            else -> ArrayList()
        }
    }
}
