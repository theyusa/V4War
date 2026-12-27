package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticNetworkTransitionTest {
    @Test fun neverSettlesWithoutTransition() {
        val monitor = DiagnosticNetworkTransition("A", 0)
        assertFalse(monitor.sample("A", 30_000))
        assertFalse(monitor.transitionSeen)
    }

    @Test fun flapResetsSettlingWindow() {
        val monitor = DiagnosticNetworkTransition("A", 0)
        assertFalse(monitor.sample("B", 100))
        assertTrue(monitor.transitionSeen)
        assertFalse(monitor.sample("B", 2099))
        assertFalse(monitor.sample("A", 2100))
        assertFalse(monitor.sample("A", 4099))
        assertTrue(monitor.sample("A", 4100))
    }

    @Test fun lossAndReturnOfSameNetworkRequiresSettling() {
        val monitor = DiagnosticNetworkTransition("A", 0)
        assertFalse(monitor.sample(null, 500))
        assertFalse(monitor.sample(null, 10_000))
        assertFalse(monitor.sample("A", 11_000))
        assertTrue(monitor.sample("A", 13_000))
    }

    @Test fun recoveryIsLiveOnlyAndRequiresVerifiedTraffic() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "network-recovery" }
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected check")
            override fun checkNetworkRecovery(): DiagnosticProbeResult {
                calls++
                return DiagnosticProbeResult(DiagnosticStatus.PASS, "No traffic evidence")
            }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
        assertEquals(0, calls)
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
        assertEquals(DiagnosticStatus.INCONCLUSIVE, result.status)
        assertEquals(DiagnosticEvidence.VPN_TRAFFIC, result.evidence)
        assertEquals(1, calls)
    }
}
