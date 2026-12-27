package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticDnsProbeTest {
    @Test fun requiresSuccessfulAAnswer() {
        assertEquals(DiagnosticStatus.PASS, DiagnosticDnsVerdict.response(0, 1).status)
        assertEquals(DiagnosticStatus.FAIL, DiagnosticDnsVerdict.response(0, 0).status)
        assertEquals(DiagnosticStatus.FAIL, DiagnosticDnsVerdict.response(3, 1).status)
        assertTrue(DiagnosticDnsVerdict.response(0, 1).trafficAttempted)
    }

    @Test fun consentAndEvidenceKeepDnsSeparateFromTrafficVerification() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "vpn-dns-a" }
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = DiagnosticStatus.BLOCKED
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = DiagnosticStatus.BLOCKED
            override fun checkVpnDnsA(): DiagnosticProbeResult {
                calls++
                return DiagnosticDnsVerdict.response(0, 2)
            }
        }
        assertTrue(scenario.requiresLiveTraffic)
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
        assertEquals(0, calls)
        val steps = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true)
        assertEquals(1, calls)
        assertEquals(DiagnosticEvidence.DNS_RESOLUTION, steps.single().evidence)
        val result = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, ""), scenario, scenario.id)
        val json = JSONObject(DiagnosticReport(0, 1, "test", 30, "arm64-v8a", listOf(result)).toJson())
        assertTrue(json.getBoolean("dns_resolution_attempted"))
        assertTrue(json.getBoolean("dns_resolution_verified"))
        assertFalse(json.getBoolean("vpn_traffic_verified"))
        assertFalse(json.getBoolean("external_traffic_verified"))
    }

    @Test fun aaaaAbsenceIsWarningNotIPv6Failure() {
        assertEquals(DiagnosticStatus.PASS, DiagnosticDnsVerdict.responseAaaa(0, 1).status)
        assertEquals(DiagnosticStatus.WARN, DiagnosticDnsVerdict.responseAaaa(0, 0).status)
        assertEquals(DiagnosticStatus.FAIL, DiagnosticDnsVerdict.responseAaaa(2, 0).status)
        assertTrue(DiagnosticDnsVerdict.responseAaaa(0, 0).trafficAttempted)
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "vpn-dns-aaaa" }
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected check")
            override fun checkVpnDnsAaaa() = DiagnosticDnsVerdict.responseAaaa(0, 0)
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
        assertEquals(DiagnosticStatus.WARN, result.status)
        assertEquals(DiagnosticEvidence.DNS_RESOLUTION, result.evidence)
    }

    @Test fun importedDnsTrafficIsNotPermitted() {
        val text = """{"schema_version":1,"id":"dns","name":"DNS","category":"DNS","steps":[{"action":"assert_vpn_dns_a","key":"current","value":true}]}"""
        assertTrue(runCatching { DiagnosticScenarioParser.parse(text) }.isFailure)
    }
}
