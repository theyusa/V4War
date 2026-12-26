package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DiagnosticReportTest {
    private val scenario = DiagnosticScenario("private-scenario-id", "Private name", DiagnosticCategory.DNS, listOf(
        DiagnosticStep.SetBoolean(DiagnosticBooleanSetting.FAKE_IP, true),
        DiagnosticStep.AssertBoolean(DiagnosticBooleanSetting.FAKE_IP, true),
    ))

    @Test fun setupDoesNotCountAsAssertionAndExportOmitsCustomIdentity() {
        val steps = DiagnosticScenarioRunner.run(scenario)
        val decoded = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, "test-core"), scenario, "custom")
        assertEquals(DiagnosticStatus.PASS, decoded.status)
        assertFalse(decoded.steps.first().assertion)
        assertTrue(decoded.steps.last().assertion)
        assertTrue(decoded.steps.all { it.durationMs >= 0 })
        val report = DiagnosticReport(1, 2, "test-app", 35, "arm64-v8a", listOf(decoded))
        assertEquals(1, report.assertions.size)
        val json = report.toJson()
        assertFalse(json.contains(scenario.id))
        assertFalse(json.contains(scenario.name))
        assertFalse(JSONObject(json).getBoolean("vpn_traffic_tested"))
        assertFalse(JSONObject(json).getBoolean("persistent_settings_changed"))
    }

    @Test fun serviceFailureStillCountsPlannedAssertions() {
        val result = DiagnosticResultCodec.decode(JSONObject().put("schema_version", 1).put("error", "busy").toString(), scenario, "custom")
        assertEquals(DiagnosticStatus.BLOCKED, result.status)
        assertEquals(1, result.plannedAssertions)
        assertTrue(result.steps.isEmpty())
    }

    @Test fun setupOnlyCannotPassAnEntireScenario() {
        val setupOnly = scenario.copy(steps = scenario.steps.take(1))
        val result = DiagnosticScenarioResult("custom", setupOnly.category, DiagnosticScenarioRunner.run(setupOnly))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, result.status)
    }

    @Test fun cancellationPreservesExecutedStepsAndMarksUnexecutedChecks() {
        var count = 0
        val results = DiagnosticScenarioRunner.run(scenario, shouldStop = { ++count > 1 })
        assertEquals(DiagnosticStatus.PASS, results.first().status)
        assertEquals(DiagnosticStatus.CANCELLED, results.last().status)
        assertTrue(results.last().assertion)
        assertEquals(DiagnosticStatus.CANCELLED, DiagnosticScenarioResult("custom", scenario.category, results).status)
    }

    @Test fun codecRejectsInvalidEvidenceIndexAndScenarioId() {
        val raw = DiagnosticResultCodec.encode(scenario, DiagnosticScenarioRunner.run(scenario), "test-core")
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("scenario_id", "different") },
            { it.getJSONArray("steps").getJSONObject(0).put("index", 9) },
            { it.getJSONArray("steps").getJSONObject(0).put("assertion", true) },
            { it.getJSONArray("steps").getJSONObject(1).put("evidence", "VPN_TRAFFIC") },
            { it.getJSONArray("steps").getJSONObject(1).put("duration_ms", -1) },
        )
        for (mutate in mutations) {
            val json = JSONObject(raw).also(mutate)
            assertTrue(runCatching { DiagnosticResultCodec.decode(json.toString(), scenario, "custom") }.isFailure)
        }
    }

    @Test fun runGatePreventsOverlapAndStaleCancellation() {
        val gate = DiagnosticRunGate()
        val firstToken = UUID.randomUUID().toString()
        val nextToken = UUID.randomUUID().toString()
        val first = gate.acquire(firstToken)!!
        assertNull(gate.acquire(nextToken))
        assertFalse(gate.cancel(nextToken))
        assertFalse(first.shouldStop())
        assertTrue(gate.cancel(firstToken))
        assertTrue(first.shouldStop())
        gate.release(first)
        val next = gate.acquire(nextToken)!!
        assertFalse(gate.cancel(firstToken))
        assertFalse(next.shouldStop())
        gate.release(next)
    }
}
