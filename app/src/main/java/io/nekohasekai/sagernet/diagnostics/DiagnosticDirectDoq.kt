package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.link.Hosts
import org.json.JSONArray
import org.json.JSONObject

/** Native ResolveDomains explicitly selects dns-direct. This private box has exactly one DNS transport, QUIC. */
internal object DiagnosticDirectDoq {
    const val SERVER_NAME = "dns.adguard-dns.com"
    const val SERVER_IP = "94.140.14.14"
    const val PORT = 853
    const val MAX_ANSWERS = 128

    fun config(): String {
        val base = JSONObject(DiagnosticDirectConfig.generate().config)
        val server = JSONObject().put("type", "quic").put("tag", "dns-direct")
            .put("server", SERVER_IP).put("server_port", PORT)
            .put("tls", JSONObject().put("enabled", true).put("server_name", SERVER_NAME).put("insecure", false))
        base.put("dns", JSONObject().put("servers", JSONArray().put(server))
            .put("final", "dns-direct").put("disable_cache", true))
        base.getJSONObject("route").getJSONObject("default_domain_resolver").put("strategy", "ipv4_only")
        base.put("log", JSONObject().put("disabled", true))
        base.remove("experimental")
        return base.toString()
    }

    fun response(domain: String, failed: Boolean, addresses: List<String>): DiagnosticProbeResult {
        fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, message, true)
        if (domain != DiagnosticProbeTargets.VPN_DNS_HOST || addresses.size > MAX_ANSWERS || addresses.any { !Hosts.isIpAddress(it) }) {
            return result(DiagnosticStatus.INCONCLUSIVE, "Unexpected native DoQ lookup result")
        }
        if (failed) return result(DiagnosticStatus.INCONCLUSIVE, "Isolated native DoQ lookup did not complete successfully")
        if (addresses.isEmpty()) return result(DiagnosticStatus.WARN, "DoQ lookup returned no addresses")
        return result(DiagnosticStatus.PASS, "Isolated Direct DoQ lookup returned ${addresses.size} addresses (single QUIC resolver, not VPN or leak proof)")
    }
}
