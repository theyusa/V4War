package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticProfileMatrixTest {
    private fun target(id: Long) = DiagnosticProfileTarget(id, DiagnosticProfileTarget.stamp(id, 7, "vless", "{\"name\":\"private profile\"}"))

    @Test fun matrixUsesOrderedUniqueAliasesAndBoundedProfileCount() {
        val first = target(752131L)
        val second = target(847222L)
        val rows = DiagnosticProfileMatrix.rows(listOf(first, second))
        assertEquals(listOf("profile-alias-1", "profile-alias-2"), rows.map { it.reportId })
        assertSame(second, rows[1].target)
        for (invalid in listOf(emptyList(), listOf(first), listOf(first, first), (1L..9L).map(::target))) {
            assertTrue(runCatching { DiagnosticProfileMatrix.rows(invalid) }.isFailure)
        }
        assertEquals(2, DiagnosticProfileMatrix.aliasNumber("profile-alias-2"))
        assertNull(DiagnosticProfileMatrix.aliasNumber("profile-alias-02"))
        assertNull(DiagnosticProfileMatrix.aliasNumber("profile-alias-9"))
    }

    @Test fun profileContentStampChangesWhenAuthorizedIdentityChanges() {
        val base = DiagnosticProfileTarget.stamp(1, 7, "vless", "private-json")
        assertEquals(base, DiagnosticProfileTarget.stamp(1, 7, "vless", "private-json"))
        assertNotEquals(base, DiagnosticProfileTarget.stamp(2, 7, "vless", "private-json"))
        assertNotEquals(base, DiagnosticProfileTarget.stamp(1, 8, "vless", "private-json"))
        assertNotEquals(base, DiagnosticProfileTarget.stamp(1, 7, "trojan", "private-json"))
        assertNotEquals(base, DiagnosticProfileTarget.stamp(1, 7, "vless", "changed"))
        assertTrue(runCatching { DiagnosticProfileTarget(1, "invalid") }.isFailure)
    }

    @Test fun matrixNeedsConsentAndExportsOnlyAliases() {
        val plan = DiagnosticBuiltIns.liveScenarios().single { it.id == DiagnosticProfileMatrix.SCENARIO_ID }
        val rows = DiagnosticProfileMatrix.rows(listOf(target(752131), target(847222)))
        var calls = 0
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected")
            override fun checkSelectedProfileHttps(): DiagnosticProbeResult {
                calls++
                return DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTPS response", true)
            }
        }
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(plan, nativeChecks = backend).single().status)
        assertEquals(0, calls)
        val results = rows.map { row ->
            val steps = DiagnosticScenarioRunner.run(plan, nativeChecks = backend, allowLiveTraffic = true)
            DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(plan, steps, ""), plan, row.reportId)
        }
        assertEquals(2, calls)
        val json = DiagnosticReport(0, 1, "app", 35, "test", results).toJson()
        assertTrue(json.contains("profile-alias-1"))
        assertTrue(json.contains("profile-alias-2"))
        assertFalse(json.contains("752131"))
        assertFalse(json.contains("847222"))
        assertFalse(json.contains(rows.first().target.stamp))
        assertFalse(json.contains("private profile"))
        assertFalse(JSONObject(json).getBoolean("vpn_traffic_verified"))
        assertTrue(JSONObject(json).getBoolean("external_traffic_verified"))
    }
}
