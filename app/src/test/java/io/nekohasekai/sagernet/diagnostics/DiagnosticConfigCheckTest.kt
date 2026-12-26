package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.junit.Assert.*
import org.junit.Test

class DiagnosticConfigCheckTest {
    @Test fun fastFailProjection() {
        val baseline = GeneratorSettings(vpnMode = true, ipv6Enabled = true)
        assertTrue(DiagnosticConfigCheck.matches(DiagnosticConfigCheck.generate(baseline.copy(lxFastFail = true)), "lx.fast_fail", true))
        assertTrue(DiagnosticConfigCheck.matches(DiagnosticConfigCheck.generate(baseline.copy(lxFastFail = false)), "lx.fast_fail", false))
    }

    @Test fun optimisticCacheConflict() {
        val baseline = GeneratorSettings(dnsOptimistic = true)
        assertTrue(DiagnosticConfigCheck.matches(DiagnosticConfigCheck.generate(baseline), "dns.optimistic", true))
        val config = DiagnosticConfigCheck.generate(baseline.copy(dnsDisableCache = true))
        assertTrue(DiagnosticConfigCheck.matches(config, "dns.disable_cache", true))
        assertTrue(DiagnosticConfigCheck.matches(config, "dns.optimistic", false))
    }

    @Test fun appProxyProjection() {
        val baseline = GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppPackages = listOf("example.test.app"))
        for (bypass in listOf(true, false)) {
            val config = DiagnosticConfigCheck.generate(baseline.copy(perAppBypass = bypass))
            assertTrue(DiagnosticConfigCheck.matches(config, "tun.exclude_package", bypass))
            assertTrue(DiagnosticConfigCheck.matches(config, "tun.include_package", !bypass))
        }
    }

    @Test fun customScenarioChecksGeneratedConfig() {
        val text = """{"schema_version":1,"id":"fast-fail","name":"Fast Fail projection","category":"FAST_FAIL","steps":[{"action":"set_setting","key":"vpn_mode","value":true},{"action":"set_setting","key":"ipv6","value":true},{"action":"set_setting","key":"fast_fail","value":true},{"action":"assert_config","key":"lx.fast_fail","value":true},{"action":"set_setting","key":"fast_fail","value":false},{"action":"assert_config","key":"lx.fast_fail","value":false}]}"""
        val results = DiagnosticScenarioRunner.run(DiagnosticScenarioParser.parse(text))
        assertTrue(results.toString(), results.all { it.status == DiagnosticStatus.PASS })
    }
}