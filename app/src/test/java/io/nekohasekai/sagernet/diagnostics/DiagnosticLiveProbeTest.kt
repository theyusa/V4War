package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticLiveProbeTest {
    private val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "vpn-https" }

    private class Backend(var probe: DiagnosticProbeResult) : DiagnosticNativeChecks {
        var calls = 0
        override fun checkConfig(config: JSONObject) = error("Unexpected config check")
        override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected route check")
        override fun checkVpnHttps(): DiagnosticProbeResult { calls++; return probe }
    }

    @Test fun liveProbeRequiresConsentAndIsNotPartOfDefaultIsolatedRegistry() {
        val backend = Backend(DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTP 204", true))
        assertTrue(scenario.requiresLiveTraffic)
        assertFalse((DiagnosticBuiltIns.scenarios() + DiagnosticBuiltIns.nativeScenarios()).any { it.requiresLiveTraffic })
        val blocked = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single()
        assertEquals(DiagnosticStatus.BLOCKED, blocked.status)
        assertFalse(blocked.trafficAttempted)
        assertEquals(0, backend.calls)
        val cancelled = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true, shouldStop = { true }).single()
        assertEquals(DiagnosticStatus.CANCELLED, cancelled.status)
        assertEquals(0, backend.calls)
    }

    @Test fun livePassRequiresAttemptEvidence() {
        val backend = Backend(DiagnosticProbeResult(DiagnosticStatus.PASS, "No evidence"))
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
        assertEquals(DiagnosticStatus.INCONCLUSIVE, result.status)
        assertFalse(result.trafficAttempted)
        backend.probe = DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTP 204", true)
        val pass = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
        assertEquals(DiagnosticStatus.PASS, pass.status)
        assertTrue(pass.trafficAttempted)
        assertEquals(DiagnosticEvidence.VPN_TRAFFIC, pass.evidence)
    }

    @Test fun cancellationDuringSynchronousLiveProbeCannotBecomePass() {
        val backend = Backend(DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTP 204", true))
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true, shouldStop = { backend.calls > 0 }).single()
        assertEquals(1, backend.calls)
        assertEquals(DiagnosticStatus.CANCELLED, result.status)
        assertTrue(result.trafficAttempted)
    }

    @Test fun liveCannotBeCombinedWithIsolatedOverlay() {
        val mixed = scenario.copy(steps = listOf(DiagnosticStep.SetBoolean(DiagnosticBooleanSetting.FAKE_IP, true), DiagnosticStep.AssertVpnHttps))
        assertTrue(runCatching { DiagnosticScenarioRunner.run(mixed, allowLiveTraffic = true) }.isFailure)
    }

    @Test fun customJsonCannotEnableLiveProbe() {
        val text = """{"schema_version":1,"id":"live","name":"Live","category":"VPN","steps":[{"action":"assert_vpn_https","key":"default","value":true}]}"""
        assertTrue(runCatching { DiagnosticScenarioParser.parse(text) }.isFailure)
    }

    @Test fun reportSeparatesAttemptFromVerifiedTraffic() {
        for (verdict in listOf(DiagnosticStatus.PASS, DiagnosticStatus.INCONCLUSIVE)) {
            val steps = DiagnosticScenarioRunner.run(scenario, nativeChecks = Backend(DiagnosticProbeResult(verdict, "Probe", true)), allowLiveTraffic = true)
            val outcome = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, "core"), scenario, scenario.id)
            val json = JSONObject(DiagnosticReport(0, 1, "app", 35, "test", listOf(outcome)).toJson())
            assertTrue(json.getBoolean("vpn_traffic_tested"))
            assertEquals(verdict == DiagnosticStatus.PASS, json.getBoolean("vpn_traffic_verified"))
            assertFalse(json.getBoolean("persistent_settings_changed"))
        }
    }
}
