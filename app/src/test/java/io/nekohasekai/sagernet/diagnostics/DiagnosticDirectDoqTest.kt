package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticDirectDoqTest {
    @Test fun singleAuthenticatedQuicResolverCannotFallBackOrCache() {
        val config = JSONObject(DiagnosticDirectDoq.config())
        val dns = config.getJSONObject("dns")
        assertTrue(dns.getBoolean("disable_cache"))
        assertEquals("dns-direct", dns.getString("final"))
        val servers = dns.getJSONArray("servers")
        assertEquals(1, servers.length())
        val server = servers.getJSONObject(0)
        assertEquals("quic", server.getString("type"))
        assertEquals("dns-direct", server.getString("tag"))
        assertEquals(DiagnosticDirectDoq.SERVER_IP, server.getString("server"))
        assertEquals(853, server.getInt("server_port"))
        assertFalse(server.has("domain_resolver"))
        assertTrue(server.getJSONObject("tls").getBoolean("enabled"))
        assertFalse(server.getJSONObject("tls").getBoolean("insecure"))
        assertEquals(DiagnosticDirectDoq.SERVER_NAME, server.getJSONObject("tls").getString("server_name"))
        assertFalse(config.has("experimental"))
        assertEquals(0, config.getJSONArray("inbounds").length())
        assertEquals(0, config.getJSONArray("endpoints").length())
    }

    @Test fun resultRequiresMatchingSuccessfulLookupAndRedactsAddresses() {
        val host = DiagnosticProbeTargets.VPN_DNS_HOST
        val response = DiagnosticDirectDoq.response(host, false, listOf("192.0.2.12"))
        assertEquals(DiagnosticStatus.PASS, response.status)
        assertFalse(response.message.contains("192.0.2.12"))
        assertTrue(response.trafficAttempted)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDirectDoq.response(host, true, listOf("192.0.2.12")).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDirectDoq.response("example.com", false, listOf("192.0.2.12")).status)
        assertEquals(DiagnosticStatus.WARN, DiagnosticDirectDoq.response(host, false, emptyList()).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDirectDoq.response(host, false, listOf("not an IP")).status)
    }

    @Test fun consentAndReportSeparateDirectDoqFromVpnTraffic() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "direct-doq" }
        var calls = 0
        val checks = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected")
            override fun checkDirectDoq(): DiagnosticProbeResult {
                calls++
                return DiagnosticDirectDoq.response(DiagnosticProbeTargets.VPN_DNS_HOST, false, listOf("192.0.2.12"))
            }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = checks).single().status)
        assertEquals(0, calls)
        val steps = DiagnosticScenarioRunner.run(scenario, nativeChecks = checks, allowLiveTraffic = true)
        assertEquals(1, calls)
        assertEquals(DiagnosticEvidence.DNS_RESOLUTION, steps.single().evidence)
        val result = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, ""), scenario, scenario.id)
        val report = JSONObject(DiagnosticReport(0, 1, "app", 35, "test", listOf(result)).toJson())
        assertTrue(report.getBoolean("dns_resolution_verified"))
        assertFalse(report.getBoolean("vpn_traffic_verified"))
    }
}
