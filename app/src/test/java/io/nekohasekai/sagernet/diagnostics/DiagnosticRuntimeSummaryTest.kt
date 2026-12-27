package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorCore
import org.junit.Assert.*
import org.junit.Test

class DiagnosticRuntimeSummaryTest {
    private val member = AutoSelectorStatus.Member(1L, "private-tag", name = "private-name", selected = true, qualified = true, state = "ok", averageMs = 15, lastOkMs = 900L, lastError = "private-error")
    private val running = AutoSelectorStatus(phase = AutoSelectorStatus.PHASE_RUNNING, corePhase = "ready", selectedId = 1L,
        membersTotal = 1, membersProbed = 1, membersAlive = 1, membersQualified = 1, members = listOf(member))

    @Test fun selectorRequiresReadyConsistentData() {
        fun status(s: AutoSelectorStatus) = DiagnosticRuntimeSummary.selector(s, 1000L).status
        assertEquals(DiagnosticStatus.BLOCKED, status(AutoSelectorStatus()))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(phase = AutoSelectorStatus.PHASE_MEASURING)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(corePhase = "sample_unavailable")))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(corePhase = "starting")))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(suspended = true)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(members = emptyList())))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(selectedId = 2L)))
        assertEquals(DiagnosticStatus.WARN, status(running.copy(pinnedId = 2L)))
        assertEquals(DiagnosticStatus.WARN, status(running.copy(members = listOf(member.copy(state = "cooldown")))))
        assertEquals(DiagnosticStatus.WARN, status(running.copy(membersAlive = 0, membersQualified = 0)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(membersProbed = 0)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(running.copy(members = listOf(member.copy(lastOkMs = 0)))))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticRuntimeSummary.selector(running, 100_000L).status)
        val result = DiagnosticRuntimeSummary.selector(running, 1000L)
        assertEquals(DiagnosticStatus.PASS, result.status)
        assertFalse(result.message.contains("private"))
        assertFalse(result.trafficAttempted)
    }

    @Test fun nativeIdleAndAliveAreNormalizedWithoutTreatingUnmeasuredMembersAsHealthy() {
        val ready = AutoSelectorCore.normalizePhase("idle", 65, 0, 100L, false)
        val alive = AutoSelectorCore.normalizeMemberState("alive")
        assertEquals("ready", ready)
        assertEquals(AutoSelectorStatus.STATE_OK, alive)
        assertEquals(DiagnosticStatus.PASS, DiagnosticRuntimeSummary.selector(running.copy(
            corePhase = ready, members = listOf(member.copy(state = alive))), 1000L).status)
        assertEquals("starting", AutoSelectorCore.normalizePhase("idle", 0, 0, 0L, false))
        assertEquals("starting", AutoSelectorCore.normalizePhase("idle", 1, 0, 0L, false))
        assertEquals("probing", AutoSelectorCore.normalizePhase("idle", 1, 1, 100L, false))
        assertEquals("suspended", AutoSelectorCore.normalizePhase("idle", 1, 0, 100L, true))
        assertEquals("dead", AutoSelectorCore.normalizeMemberState("dead"))
        assertEquals("untested", AutoSelectorCore.normalizeMemberState("untested"))
    }

    @Test fun udpCandidateRelationDoesNotClaimTrafficOrExposeMemberIdentity() {
        val udp = member.copy(id = 2L, tag = "private-udp-tag", selected = false, selectedUdp = true)
        val auto = running.copy(membersTotal = 2, membersProbed = 2, membersAlive = 2,
            membersQualified = 2, members = listOf(member, udp))
        val result = DiagnosticRuntimeSummary.selector(auto, 1000L)
        assertEquals(DiagnosticStatus.PASS, result.status)
        assertTrue(result.message.contains("udp_candidate=different_member"))
        assertFalse(result.message.contains("private"))
        assertFalse(result.trafficAttempted)
        assertTrue(DiagnosticRuntimeSummary.selector(auto.copy(pinnedId = member.id), 1000L).message.contains("udp_candidate=manual"))
        assertTrue(DiagnosticRuntimeSummary.selector(running, 1000L).message.contains("udp_candidate=unavailable"))
    }

    private fun batch(markers: LongArray = longArrayOf(), times: LongArray = LongArray(31) { (it + 1) * 1000L }): LiveStatsBatch {
        val values = FloatArray(times.size * LiveStatsBatch.FIELDS)
        for (i in times.indices) {
            val offset = i * LiveStatsBatch.FIELDS
            values[offset + LiveStatsBatch.CPU] = 10f
            values[offset + LiveStatsBatch.MEMORY] = (1 + i) * 1048576f
            values[offset + LiveStatsBatch.PROXY_DOWN] = 2048f
            values[offset + LiveStatsBatch.DIRECT_UP] = 1024f
        }
        return LiveStatsBatch(times = times, values = values, markerTimes = markers, markerTexts = listOf("private-profile"))
    }

    @Test fun historySummarizesOnlyAggregateMeasurements() {
        val result = DiagnosticRuntimeSummary.history(batch(), 31000L)
        assertEquals(DiagnosticStatus.PASS, result.status)
        assertTrue(result.message.contains("10.0%"))
        assertTrue(result.message.contains("+30.0 MiB"))
        assertTrue(result.message.contains("3.0 KiB/s"))
        assertFalse(result.message.contains("private"))
        assertFalse(result.trafficAttempted)
    }

    @Test fun historyRejectsGapsRestartsStaleAndMissingValues() {
        val gap = LongArray(31) { (it + 1) * 1000L + if (it > 20) 3000L else 0L }
        for (sample in listOf(batch(longArrayOf(9000)), batch(times = gap), LiveStatsBatch(), batch().apply { values[LiveStatsBatch.MEMORY] = Float.NaN })) {
            assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticRuntimeSummary.history(sample, 34000L).status)
        }
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticRuntimeSummary.history(batch(), 40000L).status)
    }

    @Test fun timedResourceVerdictExcludesEarlierSamplesAndRejectsRestarts() {
        val times = LongArray(35) { (it + 1) * 1000L }
        assertEquals(DiagnosticStatus.PASS, DiagnosticRuntimeSummary.history(batch(times = times), 35_000L, 4_000L).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticRuntimeSummary.history(batch(times = times), 35_000L, 5_000L).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticRuntimeSummary.history(batch(longArrayOf(5_000L), times), 35_000L, 4_000L).status)
    }

    @Test fun summariesAreOptInDeviceOnly() {
        for (id in listOf("selector-health", "resource-history", "resource-timed")) {
            val scenario = DiagnosticBuiltIns.observationScenarios().single { it.id == id }
            assertFalse(scenario.requiresLiveTraffic)
            val result = DiagnosticScenarioRunner.run(scenario).single()
            assertEquals(DiagnosticEvidence.DEVICE_STATE, result.evidence)
            assertEquals(DiagnosticStatus.BLOCKED, result.status)
        }
    }

    @Test fun quiescenceWindowRequiresFiveMinutesOfContinuousSamples() {
        val start = 10_000L
        val shortTimes = LongArray(60) { start + it * 1_000L }
        val shortResult = DiagnosticRuntimeSummary.history(
            batch(times = shortTimes),
            nowMs = shortTimes.last() + 500L,
            startedAtMs = start,
            minDurationMs = DiagnosticRuntimeSummary.QUIESCENCE_MIN_DURATION_MS,
        )
        assertEquals(DiagnosticStatus.INCONCLUSIVE, shortResult.status)
        assertTrue(shortResult.message.contains("300 seconds"))

        val fullTimes = LongArray(302) { start + it * 1_000L }
        val fullResult = DiagnosticRuntimeSummary.history(
            batch(times = fullTimes),
            nowMs = fullTimes.last() + 500L,
            startedAtMs = start,
            minDurationMs = DiagnosticRuntimeSummary.QUIESCENCE_MIN_DURATION_MS,
        )
        assertEquals(DiagnosticStatus.PASS, fullResult.status)
        assertTrue(fullResult.message.contains("Observed 300 s"))
    }
}
