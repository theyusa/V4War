package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticCoreRestartTransitionTest {
    @Test fun networkLossOrSameCoreDoesNotCountAsRestart() {
        val old = Any()
        val tracker = DiagnosticCoreRestartTransition<Any, Int>(old, 0)
        assertFalse(tracker.sample(old, 1, 1000))
        assertFalse(tracker.sample(null, null, 2000))
        assertFalse(tracker.sample(old, 2, 5000))
        assertFalse(tracker.restartSeen)
    }

    @Test fun distinctCoreAndVerifiedContextMustRemainStable() {
        val old = Any()
        val next = Any()
        val later = Any()
        val tracker = DiagnosticCoreRestartTransition<Any, Int>(old, 0)
        assertFalse(tracker.sample(next, 1, 1000))
        assertTrue(tracker.restartSeen)
        assertFalse(tracker.sample(next, 2, 2000))
        assertFalse(tracker.sample(null, null, 2500))
        assertFalse(tracker.sample(next, 2, 3000))
        assertFalse(tracker.sample(later, 2, 5000))
        assertFalse(tracker.sample(later, 2, 6999))
        assertTrue(tracker.sample(later, 2, 7000))
    }

    @Test fun restartObservationRequiresConsentAndCannotClaimUnattemptedTraffic() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "core-restart" }
        var calls = 0
        val native = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected config")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected routing")
            override fun checkCoreRestart(): DiagnosticProbeResult { calls++; return DiagnosticProbeResult(DiagnosticStatus.PASS, "no traffic", false) }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = native).single().status)
        assertEquals(0, calls)
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = native, allowLiveTraffic = true).single()
        assertEquals(1, calls)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, result.status)
        assertEquals(DiagnosticEvidence.VPN_TRAFFIC, result.evidence)
    }
}
