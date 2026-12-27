package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticHttp3VerdictTest {
    @Test fun negotiatedProtocolAndHttpStatusAreRequired() {
        fun status(code: Int, protocol: String) = DiagnosticHttp3Verdict.response(code, protocol).status
        assertEquals(DiagnosticStatus.PASS, status(204, "h3"))
        assertEquals(DiagnosticStatus.PASS, status(204, "h3-29"))
        assertEquals(DiagnosticStatus.WARN, status(204, "h2"))
        assertEquals(DiagnosticStatus.WARN, status(204, "http/1.1"))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(204, ""))
        assertEquals(DiagnosticStatus.FAIL, status(302, "h3"))
        assertEquals(DiagnosticStatus.FAIL, status(200, "h3"))
    }

    @Test fun consentAndFallbackEvidence() {
        val scenario = DiagnosticBuiltIns.liveScenarios().first { it.id == "vpn-http3" }
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected check")
            override fun checkVpnHttp3(): DiagnosticProbeResult {
                calls++
                return DiagnosticHttp3Verdict.response(204, "h2")
            }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
        assertEquals(0, calls)
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
        assertEquals(DiagnosticStatus.WARN, result.status)
        assertEquals(DiagnosticEvidence.VPN_TRAFFIC, result.evidence)
        assertTrue(result.trafficAttempted)
        assertEquals(1, calls)
    }
}
