package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.bg.test.TestTags
import io.nekohasekai.sagernet.bg.test.TestEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticCoreProbeTest {
    @Test fun generatedDirectUsesOnlyLocalDnsAndNoListeners() {
        val probe = DiagnosticDirectConfig.generate()
        val config = JSONObject(probe.config)
        assertEquals(0, config.getJSONArray("inbounds").length())
        val dns = config.getJSONObject("dns").getJSONArray("servers")
        assertTrue(dns.length() > 0)
        assertTrue((0 until dns.length()).all { dns.getJSONObject(it).getString("type") == "local" })
        assertFalse(config.optJSONObject("experimental")?.has("cache_file") == true)
        val outbounds = config.getJSONArray("outbounds")
        assertTrue((0 until outbounds.length()).any { outbounds.getJSONObject(it).getString("tag") == probe.tag })
        assertTrue((0 until outbounds.length()).all { outbounds.getJSONObject(it).getString("type") == "direct" })
    }

    @Test fun diagnosticTagsRefuseOverlapAndReleaseOnException() = runBlocking {
        val tag = "diagnostic-regression-tag"
        TestTags.holding(listOf(tag)) {
            assertNull(TestTags.tryHolding(listOf(tag)) { error("overlapped") })
            assertEquals("ok", TestTags.tryHolding(listOf("different-tag")) { "ok" })
        }
        try { TestTags.tryHolding(listOf(tag)) { error("test failure") } } catch (_: IllegalStateException) { }
        assertEquals("released", TestTags.tryHolding(listOf(tag)) { "released" })
        Unit
    }

    @Test fun diagnosticEngineReleasesBeforeReturning() = runBlocking {
        assertEquals("held", TestEngine.tryExclusive(onStop = {}) {
            assertNull(TestEngine.tryExclusive(onStop = {}) { error("overlapped") })
            "held"
        })
        assertEquals("next", TestEngine.tryExclusive(onStop = {}) { "next" })
        try { TestEngine.tryExclusive(onStop = {}) { error("failed") } } catch (_: IllegalStateException) { }
        assertEquals("released", TestEngine.tryExclusive(onStop = {}) { "released" })
        Unit
    }

    @Test fun selectedProfileProbeRequiresConsentAndNeverClaimsTunTraffic() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "selected-profile-https" }
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected config check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected route check")
            override fun checkSelectedProfileHttps(): DiagnosticProbeResult {
                calls++
                return DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTPS response", true)
            }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
        assertEquals(0, calls)
        val steps = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true)
        assertEquals(1, calls)
        assertEquals(DiagnosticEvidence.EXTERNAL_NETWORK, steps.single().evidence)
        val outcome = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, "core"), scenario, scenario.id)
        val report = JSONObject(DiagnosticReport(0, 1, "app", 35, "test", listOf(outcome)).toJson())
        assertTrue(report.getBoolean("external_traffic_verified"))
        assertFalse(report.getBoolean("vpn_traffic_tested"))
    }

    @Test fun externalCoreProbeDoesNotClaimTunTraffic() {
        val scenario = DiagnosticBuiltIns.liveScenarios().single { it.id == "direct-https" }
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected config check")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected route check")
            override fun checkDirectHttps() = DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTPS response", true)
        }
        val blocked = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single()
        assertEquals(DiagnosticStatus.BLOCKED, blocked.status)
        val steps = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true)
        assertEquals(DiagnosticEvidence.EXTERNAL_NETWORK, steps.single().evidence)
        val outcome = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(scenario, steps, "core"), scenario, scenario.id)
        val report = JSONObject(DiagnosticReport(0, 1, "app", 35, "test", listOf(outcome)).toJson())
        assertTrue(report.getBoolean("external_traffic_verified"))
        assertFalse(report.getBoolean("vpn_traffic_tested"))
    }
}
