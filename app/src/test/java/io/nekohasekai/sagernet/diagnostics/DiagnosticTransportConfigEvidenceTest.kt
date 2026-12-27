package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticTransportConfigEvidenceTest {
    @Test fun transportPolicySuiteIsConfigurationOnly() {
        val scenario = DiagnosticBuiltIns.scenarios().single { it.id == "transport-policy-config" }
        val results = DiagnosticScenarioRunner.run(scenario)
        assertTrue(results.joinToString("\n"), results.all { it.status == DiagnosticStatus.PASS && it.evidence == DiagnosticEvidence.CONFIGURATION && !it.trafficAttempted })
        assertEquals(6, scenario.steps.filterIsInstance<DiagnosticStep.AssertMasquePolicy>().size)
    }

    @Test fun dnsQuicIsUpgradedOnlyForTcpOnlyFixture() {
        val settings = GeneratorSettings(remoteDns = "quic://1.1.1.1")
        for ((fixture, expected) in listOf(DiagnosticConfigFixture.TCP_ONLY to "https", DiagnosticConfigFixture.UDP_CAPABLE to "quic")) {
            val config = DiagnosticConfigCheck.generate(settings, fixture = fixture)
            val servers = config.getJSONObject("dns").getJSONArray("servers")
            val server = (0 until servers.length()).map { servers.getJSONObject(it) }.single { it.optString("tag") == "dns-remote" }
            assertEquals(expected, server.getString("type"))
        }
    }

    @Test fun nativeScenarioDeliversActualCapabilitySpecificGeneratedRoutes() {
        var calls = 0
        val expected = listOf(DiagnosticRouteTarget.DIRECT, DiagnosticRouteTarget.BLOCK, DiagnosticRouteTarget.BLOCK, DiagnosticRouteTarget.PROXY, DiagnosticRouteTarget.BLOCK, DiagnosticRouteTarget.DIRECT, DiagnosticRouteTarget.PROXY, DiagnosticRouteTarget.PROXY)
        val native = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Expected metadata query")
            override fun checkRoute(config: JSONObject, query: DiagnosticRouteQuery, target: DiagnosticRouteTarget): DiagnosticStatus {
                assertEquals(expected[calls], target)
                assertTrue(DiagnosticConfigCheck.matches(config, "route.unqualified_quic_reject", calls < 5))
                val route = config.getJSONObject("route").getJSONArray("rules")
                val rules = (0 until route.length()).map { route.getJSONObject(it) }
                val direct = rules.indexOfFirst { it.optString("outbound") == "direct" && it.optJSONArray("domain")?.optString(0) == "direct.example.invalid" }
                val proxy = rules.indexOfFirst { it.optString("outbound") == "proxy" && it.optJSONArray("domain")?.optString(0) == "proxy.example.invalid" }
                assertTrue(direct >= 0 && proxy > direct)
                if (calls < 5) {
                    val reject = rules.indexOfFirst { it.optString("action") == "reject" && it.optString("protocol") == "quic" }
                    assertTrue(reject > proxy)
                    val scoped = rules[proxy - 1]
                    assertEquals("reject", scoped.optString("action"))
                    assertEquals("logical", scoped.optString("type"))
                }
                calls++
                return DiagnosticStatus.PASS
            }
        }
        val scenario = DiagnosticBuiltIns.nativeScenarios().single { it.id == "quic-policy-route" }
        assertTrue(DiagnosticScenarioRunner.run(scenario, nativeChecks = native).all { it.status == DiagnosticStatus.PASS })
        assertEquals(8, calls)
    }

    @Test fun importedFixtureIsAllowlistedAndResetsBetweenMatrixRows() {
        val text = """{"schema_version":1,"id":"fixture-test","name":"Fixture test","category":"QUIC","matrix":[{"profile_fixture":"tcp_only"},{}],"steps":[{"action":"assert_core_config","key":"generated","value":true}]}"""
        val observed = mutableListOf<Boolean>()
        val native = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject): DiagnosticStatus { observed.add(DiagnosticConfigCheck.matches(config, "route.unqualified_quic_reject", true)); return DiagnosticStatus.PASS }
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected route")
        }
        assertTrue(DiagnosticScenarioRunner.run(DiagnosticScenarioParser.parse(text), nativeChecks = native).all { it.status == DiagnosticStatus.PASS })
        assertEquals(listOf(true, false), observed)
        assertTrue(runCatching { DiagnosticScenarioParser.parse(text.replace("tcp_only", "https://example.com")) }.isFailure)
    }
}
