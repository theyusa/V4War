package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticMatrixTest {
    private fun plan(extra: String, steps: String) = DiagnosticScenarioParser.parse(
        """{"schema_version":1,"id":"matrix","name":"Matrix","category":"SETTINGS",$extra"steps":[$steps]}""")
    private val check = """{"action":"assert_setting","key":"ipv6","value":true}"""
    private val nativeCheck = """{"action":"assert_core_config","key":"generated","value":true}"""

    @Test fun repeatedMatrixCasesResetSettingsAndCountAssertions() {
        val scenario = plan(""""matrix":[{"ipv6":true},{"vpn_mode":true}],"repeat":2,""", check)
        val baseline = GeneratorSettings(ipv6Enabled = false)
        val results = DiagnosticScenarioRunner.run(scenario, baseline)
        assertEquals(12, results.size)
        assertEquals(listOf(1, 2, 3, 4), scenario.steps.filterIsInstance<DiagnosticStep.ResetOverlay>().map { it.caseNumber })
        assertEquals(listOf(DiagnosticStatus.PASS, DiagnosticStatus.PASS, DiagnosticStatus.FAIL, DiagnosticStatus.FAIL), results.filter { it.assertion }.map { it.status })
        assertFalse(baseline.ipv6Enabled)
        assertTrue(results.all { it.evidence == DiagnosticEvidence.CONFIGURATION })
    }

    @Test fun repeatedNativeChecksDoNotAccumulateRoutingRules() {
        val scenario = plan(""""repeat":3,""", """{"action":"add_route_rule","key":"domain:matrix.invalid","value":"direct"},$nativeCheck""")
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject): DiagnosticStatus {
                calls++
                val rules = config.getJSONObject("route").getJSONArray("rules")
                assertEquals(1, (0 until rules.length()).count { rules.getJSONObject(it).optJSONArray("domain")?.optString(0) == "matrix.invalid" })
                return DiagnosticStatus.PASS
            }
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = DiagnosticStatus.BLOCKED
        }
        assertTrue(DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).all { it.status == DiagnosticStatus.PASS })
        assertEquals(3, calls)
    }

    @Test fun expansionRejectsUnknownSettingsAndExcessBudgets() {
        val invalid = listOf(
            """"matrix":[],""", """"matrix":[true],""", """"matrix":[{"arbitrary":true}],""",
            """"matrix":[{"ipv6":true,"ipv6":false}],""", """"repeat":0,""", """"repeat":9,""",
            """"repeat":"2",""", """"matrix":[{},{}],"repeat":5,"""
        )
        for (extra in invalid) assertTrue(extra, runCatching { plan(extra, check) }.isFailure)
        assertTrue(runCatching { plan(""""repeat":8,""", List(16) { check }.joinToString(",")) }.isFailure)
        assertTrue(runCatching { plan(""""repeat":5,""", "$nativeCheck,$nativeCheck") }.isFailure)
    }

    @Test fun cancellationMarksAllRemainingExpandedSteps() {
        val scenario = plan(""""repeat":3,""", check)
        var calls = 0
        val results = DiagnosticScenarioRunner.run(scenario, shouldStop = { ++calls > 2 })
        assertEquals(6, results.size)
        assertTrue(results.drop(2).all { it.status == DiagnosticStatus.CANCELLED })
        assertEquals(3, results.count { it.assertion })
    }
}
