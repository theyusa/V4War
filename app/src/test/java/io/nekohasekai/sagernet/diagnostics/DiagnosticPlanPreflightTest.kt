package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticPlanPreflightTest {
    private val builtIns = (DiagnosticBuiltIns.scenarios() + DiagnosticBuiltIns.observationScenarios() +
        DiagnosticBuiltIns.liveScenarios()).associate { it.id to DiagnosticPlanItem.builtIn(it) }

    private fun plan(vararg ids: String) = ids.map(builtIns::getValue)

    @Test fun connectedPlanRetainsCompatibleTestsAndExplainsExclusions() {
        val plan = plan("tun-config", "vpn-https", "vpn-http3", "direct-https", "network-recovery", DiagnosticProfileMatrix.SCENARIO_ID)
        val excluded = DiagnosticPlanPreflight.evaluate(plan, DiagnosticPlanPreflight.Connection.VPN, 33)
        assertEquals(listOf("tun-config", "vpn-https"), plan.filterNot { it in excluded }.map { it.reportId })
        assertEquals(DiagnosticPlanPreflight.Exclusion.ANDROID_VERSION, excluded[plan[2]])
        assertEquals(DiagnosticPlanPreflight.Exclusion.CORE_RUNNING, excluded[plan[3]])
        assertEquals(DiagnosticPlanPreflight.Exclusion.SEPARATE_RUN, excluded[plan[4]])
        assertEquals(DiagnosticPlanPreflight.Exclusion.CORE_RUNNING, excluded[plan[5]])
    }

    @Test fun unknownConnectionDefersToBackendAndDedicatedTestsCanRunAlone() {
        val matrix = plan(DiagnosticProfileMatrix.SCENARIO_ID)
        assertTrue(DiagnosticPlanPreflight.evaluate(matrix, DiagnosticPlanPreflight.Connection.OFF, 33).isEmpty())
        val vpn = plan("vpn-https")
        assertTrue(DiagnosticPlanPreflight.evaluate(vpn, DiagnosticPlanPreflight.Connection.UNKNOWN, 33).isEmpty())
        assertEquals(DiagnosticPlanPreflight.Exclusion.VPN_REQUIRED,
            DiagnosticPlanPreflight.evaluate(vpn, DiagnosticPlanPreflight.Connection.OFF, 33)[vpn.single()])
    }

    @Test fun directAndProfileMatrixCanRunTogetherWhileOffline() {
        val combined = plan("direct-https", DiagnosticProfileMatrix.SCENARIO_ID)
        assertTrue(DiagnosticPlanPreflight.evaluate(combined, DiagnosticPlanPreflight.Connection.OFF, 33).isEmpty())
    }

    @Test fun excludedResultsExportReasonWithoutClaimingTraffic() {
        val item = plan("network-recovery").single()
        val result = DiagnosticResultCodec.excluded(item.scenario, item.reportId, DiagnosticPlanPreflight.Exclusion.SEPARATE_RUN)
        val report = DiagnosticReport(0, 0, "test", 33, "arm64", listOf(result))
        val json = JSONObject(report.toJson())
        val scenario = json.getJSONArray("scenarios").getJSONObject(0)
        assertEquals("SKIP", scenario.getString("status"))
        assertEquals(1, scenario.getInt("planned_assertions"))
        assertEquals("REQUIRES_SEPARATE_RUN", scenario.getJSONArray("steps").getJSONObject(0).getString("message"))
        assertFalse(json.getBoolean("vpn_traffic_tested"))
    }

    @Test fun smartConnectPrerequisitesGateSelectorTestsAndTimedPrecedesHistory() {
        val selectorPlan = plan("selector-health", "selector-transition")
        val noneExcluded = DiagnosticPlanPreflight.evaluate(
            selectorPlan,
            DiagnosticPlanPreflight.Connection.VPN,
            33,
            DiagnosticPlanPreflight.SelectorState.NONE,
        )
        assertEquals(DiagnosticPlanPreflight.Exclusion.SMART_CONNECT_REQUIRED, noneExcluded[selectorPlan[0]])
        assertEquals(DiagnosticPlanPreflight.Exclusion.SMART_CONNECT_MULTI_REQUIRED, noneExcluded[selectorPlan[1]])

        val singleExcluded = DiagnosticPlanPreflight.evaluate(
            selectorPlan,
            DiagnosticPlanPreflight.Connection.VPN,
            33,
            DiagnosticPlanPreflight.SelectorState.SINGLE_OR_BALANCING,
        )
        assertNull(singleExcluded[selectorPlan[0]])
        assertEquals(DiagnosticPlanPreflight.Exclusion.SMART_CONNECT_MULTI_REQUIRED, singleExcluded[selectorPlan[1]])

        val readyExcluded = DiagnosticPlanPreflight.evaluate(
            selectorPlan,
            DiagnosticPlanPreflight.Connection.VPN,
            33,
            DiagnosticPlanPreflight.SelectorState.READY_MULTI,
        )
        assertTrue(readyExcluded.isEmpty())

        val obsIds = DiagnosticBuiltIns.observationScenarios().map { it.id }
        assertTrue(obsIds.indexOf("resource-timed") < obsIds.indexOf("resource-history"))
    }
}
