package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticScalarSettingTest {
    private fun scenario(vararg steps: String) = DiagnosticScenarioParser.parse(
        """{"schema_version":1,"id":"scalar","name":"Scalar checks","category":"SETTINGS","steps":[${steps.joinToString(",") }]}""")

    private fun step(action: String, key: String, raw: String) =
        """{"action":"$action","key":"$key","value":$raw}"""

    @Test fun overlaysAreTypedAndDoNotModifyBaseline() {
        val baseline = GeneratorSettings(tunMtu = 1500, tunStack = "", dnsCacheCapacity = 65536)
        val plan = scenario(
            step("set_setting", "vpn_mode", "true"),
            step("set_setting", "tun_mtu", "1280"),
            step("assert_setting", "tun_mtu", "1280"),
            step("assert_config", "tun.mtu", "1280"),
            step("set_setting", "tun_stack", "\"gvisor\""),
            step("assert_config", "tun.stack", "\"gvisor\""),
            step("set_setting", "dns_cache_capacity", "4096"),
            step("assert_config", "dns.cache_capacity", "4096"),
        )
        val results = DiagnosticScenarioRunner.run(plan, baseline)
        assertTrue(results.toString(), results.all { it.status == DiagnosticStatus.PASS && it.evidence == DiagnosticEvidence.CONFIGURATION })
        assertEquals(4, results.count { it.assertion })
        assertEquals(1500, baseline.tunMtu)
        assertEquals("", baseline.tunStack)
        assertEquals(65536, baseline.dnsCacheCapacity)
    }

    @Test fun rejectsInvalidTypesRangesAndActions() {
        val invalid = listOf(
            step("set_setting", "tun_mtu", "1279"), step("set_setting", "tun_mtu", "9001"),
            step("set_setting", "tun_mtu", "1280.0"), step("set_setting", "tun_mtu", "\"1280\""),
            step("set_setting", "tun_stack", "\"arbitrary\""), step("assert_config", "tun.stack", "false"),
            step("set_setting", "dns_cache_capacity", "262145"), step("assert_config", "dns.cache_capacity", "0"),
            step("shell", "tun_mtu", "1500"), step("assert_config", "tun.unknown", "1500")
        )
        for (item in invalid) assertTrue(item, runCatching { scenario(item) }.isFailure)
    }

    @Test fun configAssertionsDoNotCoerceStringsFractionsOrNull() {
        val key = DiagnosticScalarSetting.TUN_MTU
        val expected = key.parse(1500L)
        for (raw in listOf("null", "\"1500\"", "1500.5", "false", "1499")) {
            val config = JSONObject("""{"inbounds":[{"type":"tun","mtu":$raw}]}""")
            assertFalse(raw, DiagnosticConfigCheck.matchesScalar(config, key, expected))
        }
        assertFalse(DiagnosticConfigCheck.matchesScalar(JSONObject("{}"), key, expected))
        val stack = DiagnosticScalarSetting.TUN_STACK
        val auto = stack.parse("auto")
        assertTrue(DiagnosticConfigCheck.matchesScalar(JSONObject("""{"inbounds":[{"type":"tun"}]}"""), stack, auto))
        assertFalse(DiagnosticConfigCheck.matchesScalar(JSONObject("""{"inbounds":[{"type":"tun","stack":null}]}"""), stack, auto))
        assertFalse(DiagnosticConfigCheck.matchesScalar(JSONObject("{}"), stack, auto))
    }

    @Test fun effectiveStackAccountsForOwnPackageExclusion() {
        val baseline = GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = true,
            ownPackageName = "example.diagnostics", perAppPackages = listOf("example.diagnostics"), tunStack = "system")
        val plan = scenario(step("assert_setting", "tun_stack", "\"system\""), step("assert_config", "tun.stack", "\"gvisor\""))
        val results = DiagnosticScenarioRunner.run(plan, baseline)
        assertTrue(results.toString(), results.all { it.status == DiagnosticStatus.PASS })
    }

    @Test fun effectiveStackForcesGvisorWhenPerAppIncludeOmitsOwnPackage() {
        for (stack in listOf("system", "mixed")) {
            val baseline = GeneratorSettings(
                vpnMode = true,
                perAppEnabled = true,
                perAppBypass = false,
                mixedInboundEnabled = true,
                ownPackageName = "tr.theyusa.v4war",
                perAppPackages = listOf("org.telegram.messenger"),
                tunStack = stack,
            )
            val plan = scenario(
                step("assert_setting", "tun_stack", "\"$stack\""),
                step("assert_config", "tun.stack", "\"gvisor\""),
            )
            val results = DiagnosticScenarioRunner.run(plan, baseline)
            assertTrue("Expected gvisor fallback for include mode with $stack: $results", results.all { it.status == DiagnosticStatus.PASS })
        }
    }
}
