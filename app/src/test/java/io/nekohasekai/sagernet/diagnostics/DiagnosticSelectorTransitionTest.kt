package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorTransition.Verdict.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticSelectorTransitionTest {
    private val status = AutoSelectorStatus(phase = AutoSelectorStatus.PHASE_RUNNING, corePhase = "ready", selectorId = 123, selectedId = 11, lastSwitchMs = 100, membersTotal = 2, members = listOf(AutoSelectorStatus.Member(11, "a"), AutoSelectorStatus.Member(22, "b")))
    private val initial = DiagnosticSelectorSample.from(status)!!
    private val changed = initial.copy(selected = 22, switchedAt = 101)

    @Test fun rejectsUnreadyBalancingOrIncompletePool() {
        for (invalid in listOf(status.copy(balance = true), status.copy(suspended = true), status.copy(corePhase = "probing"), status.copy(membersTotal = 3), status.copy(selectedId = 44), status.copy(members = status.members.take(1)), status.copy(pinnedId = 99))) assertNull(DiagnosticSelectorSample.from(invalid))
    }

    @Test fun newSelectionMustHaveNewSwitchAndSettleContinuously() {
        val tracker = DiagnosticSelectorTransition(initial, 0)
        assertEquals(WAIT, tracker.sample(initial, 1000))
        assertEquals(WAIT, tracker.sample(changed.copy(switchedAt = 100), 2000))
        assertFalse(tracker.transitionSeen)
        assertEquals(WAIT, tracker.sample(changed, 3000))
        assertEquals(WAIT, tracker.sample(null, 4000))
        assertEquals(WAIT, tracker.sample(changed, 5000))
        assertTrue(tracker.transitionSeen)
        assertEquals(WAIT, tracker.sample(changed, 6999))
        assertEquals(SETTLED, tracker.sample(changed, 7000))
    }

    @Test fun selectorReplacementPoolEditAndClockResetAreNotRecovery() {
        for (sample in listOf(changed.copy(selector = 124), changed.copy(members = setOf(22L, 33L)), changed.copy(switchedAt = 99))) {
            assertEquals(CHANGED_CONTEXT, DiagnosticSelectorTransition(initial, 0).sample(sample, 1000))
        }
        val tracker = DiagnosticSelectorTransition(initial, 0)
        assertEquals(WAIT, tracker.sample(changed, 1000))
        assertEquals(WAIT, tracker.sample(initial.copy(switchedAt = 102), 4000))
    }

    @Test fun runtimeStepIsOptInAndRequiresTrafficEvidence() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "selector-transition" }
        var calls = 0
        val native = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected config")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected route")
            override fun checkSelectorTransition(): DiagnosticProbeResult { calls++; return DiagnosticProbeResult(DiagnosticStatus.PASS, "no traffic", false) }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = native).single().status)
        assertEquals(0, calls)
        val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = native, allowLiveTraffic = true).single()
        assertEquals(1, calls)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, result.status)
        assertEquals(DiagnosticEvidence.VPN_TRAFFIC, result.evidence)
    }
}
