package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticDeviceObservationTest {
    private val healthy = DiagnosticVpnObservation(true, false, false, true, true, true, 2, 1, true, 1500)

    @Test fun vpnStateRequiresStableOwnedNetworkAndMatchingCore() {
        fun status(facts: DiagnosticVpnObservation, unchanged: Boolean = true) = DiagnosticDeviceVerdict.vpn(facts, unchanged).status
        assertEquals(DiagnosticStatus.PASS, status(healthy))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(healthy, false))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(healthy.copy(transitioning = true)))
        assertEquals(DiagnosticStatus.BLOCKED, status(healthy.copy(connected = false)))
        assertEquals(DiagnosticStatus.BLOCKED, status(healthy.copy(blockedByKillSwitch = true)))
        assertEquals(DiagnosticStatus.BLOCKED, status(healthy.copy(vpnOwnerVerified = false)))
        assertEquals(DiagnosticStatus.FAIL, status(healthy.copy(coreMatchesService = false)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(healthy.copy(linkAvailable = false)))
        assertEquals(DiagnosticStatus.WARN, status(healthy.copy(addressCount = 0)))
        assertEquals(DiagnosticStatus.WARN, status(healthy.copy(dnsServerCount = 0)))
        assertEquals(DiagnosticStatus.WARN, status(healthy.copy(interfacePresent = false)))
        assertFalse(DiagnosticDeviceVerdict.vpn(healthy, true).trafficAttempted)
    }

    @Test fun resourcesAreMeasurementsNotAnInventedPerformanceThreshold() {
        val result = DiagnosticDeviceVerdict.resources(1000, 2400, 80000, 90000)
        assertEquals(DiagnosticStatus.PASS, result.status)
        assertTrue(result.message.contains("no performance threshold"))
        assertFalse(result.trafficAttempted)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDeviceVerdict.resources(0, 1, 1, 1).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDeviceVerdict.resources(1, -1, 1, 1).status)
        assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDeviceVerdict.resources(1, 1, 0, 1).status)
    }

    @Test fun observationReportDoesNotClaimTrafficAndMissingBackendBlocks() {
        val plan = DiagnosticBuiltIns.observationScenarios().first()
        assertFalse(plan.requiresLiveTraffic)
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(plan).single().status)
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = DiagnosticStatus.BLOCKED
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = DiagnosticStatus.BLOCKED
            override fun checkDeviceVpnState() = DiagnosticDeviceVerdict.vpn(healthy, true)
        }
        val steps = DiagnosticScenarioRunner.run(plan, nativeChecks = backend)
        assertEquals(DiagnosticEvidence.DEVICE_STATE, steps.single().evidence)
        val decoded = DiagnosticResultCodec.decode(DiagnosticResultCodec.encode(plan, steps, ""), plan, plan.id)
        val json = JSONObject(DiagnosticReport(0, 200, "test", 30, "arm64-v8a", listOf(decoded)).toJson())
        assertTrue(json.getBoolean("device_state_observed"))
        assertFalse(json.getBoolean("vpn_traffic_tested"))
        assertFalse(json.getBoolean("external_traffic_tested"))
        assertFalse(json.getBoolean("persistent_settings_changed"))
    }

    @Test fun observationCannotBeImportedOrMixedWithOverlays() {
        val text = """{"schema_version":1,"id":"device","name":"Device","category":"NETWORK","steps":[{"action":"assert_device_vpn_state","key":"current","value":true}]}"""
        assertTrue(runCatching { DiagnosticScenarioParser.parse(text) }.isFailure)
        val plan = DiagnosticScenario("mixed", "Mixed", DiagnosticCategory.NETWORK, listOf(
            DiagnosticStep.SetBoolean(DiagnosticBooleanSetting.VPN_MODE, true), DiagnosticStep.AssertDeviceVpnState))
        assertTrue(runCatching { DiagnosticScenarioRunner.run(plan) }.isFailure)
    }
}
