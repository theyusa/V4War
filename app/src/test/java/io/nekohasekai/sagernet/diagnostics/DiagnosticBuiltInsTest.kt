package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticBuiltInsTest {
    @Test fun builtInScenariosPassWithConfigurationEvidenceOnly() {
        val scenarios = DiagnosticBuiltIns.scenarios()
        assertEquals(setOf("adblock-config", "fast-fail-config", "transport-policy-config", "dns-cache-config", "dns-topology-config", "app-proxy-config", "tun-config", "settings-matrix-config"), scenarios.map { it.id }.toSet())
        assertEquals(scenarios.size, scenarios.map { it.id }.distinct().size)
        for (scenario in scenarios) {
            val results = DiagnosticScenarioRunner.run(scenario)
            assertTrue("${scenario.id}: $results", results.all { it.status == DiagnosticStatus.PASS })
            assertTrue(results.all { it.evidence == DiagnosticEvidence.CONFIGURATION })
        }
    }

    @Test fun malformedConfigCannotPassEitherBooleanExpectation() {
        for (raw in listOf("null", "123", "\"false\"", "[]")) {
            val config = JSONObject("""{"dns":{"disable_cache":$raw}}""")
            for (value in listOf(true, false)) assertFalse(DiagnosticConfigCheck.matches(config, "dns.disable_cache", value))
        }
        assertFalse(DiagnosticConfigCheck.matches(JSONObject("{}"), "tun.include_package", false))
        assertFalse(DiagnosticConfigCheck.matches(JSONObject("{}"), "dns.disable_cache", false))
        val disabled = JSONObject("""{"dns":{"optimistic":{"enabled":false}}}""")
        assertTrue(DiagnosticConfigCheck.matches(disabled, "dns.optimistic", false))
        assertFalse(DiagnosticConfigCheck.matches(disabled, "dns.optimistic", true))
    }

    @Test fun packageAssertionRequiresExactContent() {
        val config = JSONObject("""{"inbounds":[{"type":"tun","include_package":["example.alpha"]}]}""")
        assertTrue(DiagnosticConfigCheck.matchesPackages(config, "tun.include_package", listOf("example.alpha")))
        assertFalse(DiagnosticConfigCheck.matchesPackages(config, "tun.include_package", listOf("example.beta")))
        assertFalse(DiagnosticConfigCheck.matchesPackages(config, "tun.include_package", emptyList()))
        assertTrue(DiagnosticConfigCheck.matchesPackages(config, "tun.exclude_package", emptyList()))
        val empty = JSONObject("""{"inbounds":[{"type":"tun","include_package":[]}]}""")
        assertFalse(DiagnosticConfigCheck.matches(empty, "tun.include_package", true))
    }

    @Test fun importedPackageScenarioIsBoundedAndTyped() {
        fun scenario(packages: String) = """{"schema_version":1,"id":"app-test","name":"App","category":"APP_PROXY","steps":[{"action":"set_setting","key":"vpn_mode","value":true},{"action":"set_setting","key":"app_proxy","value":true},{"action":"set_setting","key":"app_proxy_bypass","value":false},{"action":"set_setting","key":"app_proxy_packages","value":$packages},{"action":"assert_config","key":"tun.include_package","value":["example.alpha"]}]}"""
        val parsed = DiagnosticScenarioParser.parse(scenario("""["example.alpha"]"""))
        assertTrue(DiagnosticScenarioRunner.run(parsed).all { it.status == DiagnosticStatus.PASS })
        for (invalid in listOf("true", """["*"]""", """["example.alpha","example.alpha"]""", "[1]")) {
            assertTrue(invalid, runCatching { DiagnosticScenarioParser.parse(scenario(invalid)) }.isFailure)
        }
        val wrong = DiagnosticScenarioParser.parse(scenario("""["example.beta"]"""))
        assertEquals(DiagnosticStatus.FAIL, DiagnosticScenarioRunner.run(wrong).last().status)
    }
}