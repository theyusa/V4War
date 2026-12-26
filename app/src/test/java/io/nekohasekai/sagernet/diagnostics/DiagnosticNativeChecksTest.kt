package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticNativeChecksTest {
    @Test fun nativeStepsWithoutBackendNeverPass() {
        for (scenario in DiagnosticBuiltIns.nativeScenarios()) {
            val results = DiagnosticScenarioRunner.run(scenario)
            val native = results.filter { it.evidence == DiagnosticEvidence.LOCAL_RUNTIME }
            assertTrue(native.isNotEmpty())
            assertTrue(native.all { it.status == DiagnosticStatus.BLOCKED })
            assertTrue(results.filter { it.evidence == DiagnosticEvidence.CONFIGURATION }.all { it.status == DiagnosticStatus.PASS })
        }
    }

    @Test fun routeOverlayPreservesRuleOrderAndPassesGeneratedConfigToBackend() {
        val decisions = mutableListOf<DiagnosticRouteTarget>()
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject): DiagnosticStatus = error("unexpected call")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget): DiagnosticStatus {
                val raw = config.getJSONObject("route").getJSONArray("rules")
                val rules = (0 until raw.length()).map { raw.getJSONObject(it) }
                val direct = rules.indexOfFirst { it.optJSONArray("domain")?.optString(0) == "direct.example.invalid" && it.optString("outbound") == "direct" }
                val block = rules.indexOfFirst { it.optJSONArray("domain_suffix")?.optString(0) == "example.invalid" && it.optString("action") == "reject" }
                assertTrue("$rules", direct >= 0 && block > direct)
                assertTrue(domain.endsWith(".invalid"))
                decisions.add(expected)
                return DiagnosticStatus.PASS
            }
        }
        val scenario = DiagnosticBuiltIns.nativeScenarios().single { it.id == "route-walk" }
        assertTrue(DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).all { it.status == DiagnosticStatus.PASS })
        assertEquals(listOf(DiagnosticRouteTarget.DIRECT, DiagnosticRouteTarget.BLOCK, DiagnosticRouteTarget.PROXY, DiagnosticRouteTarget.PROXY), decisions)
    }

    @Test fun nativeVerdictRejectsSkippedErrorsAndMissingEvidence() {
        val expected = DiagnosticRouteTarget.DIRECT
        fun verdict(raw: String) = DiagnosticRouteVerdict.evaluate(JSONObject(raw), expected)
        assertEquals(DiagnosticStatus.PASS, verdict("""{"action":"route","outbound":"direct"}"""))
        assertEquals(DiagnosticStatus.FAIL, verdict("""{"action":"route","outbound":"proxy"}"""))
        for (raw in listOf("{}", """{"action":"route"}""", """{"error":"not running","action":"route","outbound":"direct"}""",
            """{"skipped":[1],"action":"route","outbound":"direct"}""", """{"action":"error"}""")) {
            assertEquals(raw, DiagnosticStatus.INCONCLUSIVE, verdict(raw))
        }
        assertEquals(DiagnosticStatus.PASS, DiagnosticRouteVerdict.evaluate(JSONObject("""{"action":"reject"}"""), DiagnosticRouteTarget.BLOCK))
    }

    @Test fun nativeParserBoundsAndValidatesOperations() {
        fun scenario(steps: String) = """{"schema_version":1,"id":"routing","name":"Routing","category":"ROUTING","steps":[$steps]}"""
        val rule = """{"action":"add_route_rule","key":"suffix:example.invalid","value":"block"}"""
        val check = """{"action":"assert_route","key":"foo.example.invalid","value":"block"}"""
        val parsed = DiagnosticScenarioParser.parse(scenario("$rule,$check"))
        assertTrue(parsed.steps.first() is DiagnosticStep.AddRouteRule)
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(parsed).last().status)
        for (invalid in listOf(check.replace("foo.example.invalid", "https://example.invalid"), rule.replace("suffix:", "regex:"),
            check.replace("block", "warp-bypass"), List(9) { check }.joinToString(","))) {
            assertTrue(runCatching { DiagnosticScenarioParser.parse(scenario(invalid)) }.isFailure)
        }
    }
}
