package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticDnsConfigEvidenceTest {
    @Test fun builtInExercisesRealGeneratedTopologyWithoutTraffic() {
        val scenario = DiagnosticBuiltIns.scenarios().single { it.id == "dns-topology-config" }
        val results = DiagnosticScenarioRunner.run(scenario)
        assertTrue(results.filter { it.assertion }.size >= 15)
        assertTrue(results.joinToString("\n"), results.all { it.status == DiagnosticStatus.PASS && it.evidence == DiagnosticEvidence.CONFIGURATION && !it.trafficAttempted })
    }

    @Test fun malformedOrMissingDnsAndCacheDoNotSatisfyNegativeAssertions() {
        for (path in DiagnosticDnsConfigEvidence.paths) for (expected in listOf(false, true)) assertFalse(DiagnosticConfigCheck.matches(JSONObject(), path, expected))
        val malformed = JSONObject("""{"experimental":{"cache_file":{"enabled":true,"store_dns":"false"}}}""")
        assertFalse(DiagnosticConfigCheck.matches(malformed, "experimental.cache_file.store_dns", false))
        val config = DiagnosticConfigCheck.generate(GeneratorSettings(fakeDns = true))
        config.getJSONObject("dns").put("rules", JSONArray())
        assertFalse(DiagnosticConfigCheck.matches(config, "dns.fakeip", true))
        assertFalse(DiagnosticConfigCheck.matches(config, "dns.fakeip", false))
    }

    @Test fun groupRequiresTwoDistinctExistingMembersAndARoute() {
        val config = DiagnosticConfigCheck.generate(GeneratorSettings(remoteDns = DiagnosticDnsConfigEvidence.PAIR, dnsGroupEnable = true))
        assertTrue(DiagnosticConfigCheck.matches(config, "dns.group", true))
        val servers = config.getJSONObject("dns").getJSONArray("servers")
        val group = (0 until servers.length()).map { servers.getJSONObject(it) }.single { it.optString("type") == "group" }
        val tag = group.getJSONArray("servers").getString(0)
        group.put("servers", JSONArray().put(tag).put(tag))
        assertFalse(DiagnosticConfigCheck.matches(config, "dns.group", true))
        assertFalse(DiagnosticConfigCheck.matches(config, "dns.group", false))
    }

    @Test fun importedTopologyUsesOnlyBoundedFixtures() {
        val text = """{"schema_version":1,"id":"dns-structure","name":"DNS structure","category":"DNS","steps":[{"action":"set_setting","key":"dns_pair_fixture","value":true},{"action":"set_setting","key":"dns_group","value":true},{"action":"assert_config","key":"dns.group","value":true}]}"""
        val scenario = DiagnosticScenarioParser.parse(text)
        assertTrue(DiagnosticScenarioRunner.run(scenario).all { it.status == DiagnosticStatus.PASS })
        assertTrue(runCatching { DiagnosticScenarioParser.parse(text.replace("\"value\":true", "\"value\":\"https://example.com\"")) }.isFailure)
    }
}
