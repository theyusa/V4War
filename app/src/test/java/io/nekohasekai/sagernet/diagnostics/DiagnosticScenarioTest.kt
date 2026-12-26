package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import org.junit.Assert.*
import org.junit.Test

class DiagnosticScenarioTest {
    private val valid = """{"schema_version":1,"id":"DNS001","name":"DNS overlay","category":"DNS","steps":[{"action":"set_setting","key":"fake_ip","value":true},{"action":"assert_setting","key":"fake_ip","value":true}]}"""

    @Test fun parsesAndRunsWithoutChangingBaseline() {
        val baseline = GeneratorSettings(fakeDns = false)
        val results = DiagnosticScenarioRunner.run(DiagnosticScenarioParser.parse(valid), baseline)
        assertEquals(2, results.size)
        assertTrue(results.all { it.status == DiagnosticStatus.PASS && it.evidence == DiagnosticEvidence.CONFIGURATION })
        assertFalse(baseline.fakeDns)
    }

    @Test fun everyAllowedSettingRoundTrips() {
        val baseline = GeneratorSettings()
        for (key in DiagnosticBooleanSetting.values()) {
            for (value in listOf(false, true)) {
                val changed = DiagnosticSettingsOverlay.apply(baseline, key, value)
                assertEquals(value, DiagnosticSettingsOverlay.read(changed, key))
                for (other in DiagnosticBooleanSetting.values().filter { it != key }) {
                    assertEquals(DiagnosticSettingsOverlay.read(baseline, other), DiagnosticSettingsOverlay.read(changed, other))
                }
            }
        }
    }

    @Test fun rejectsInvalidScenarios() {
        val invalid = listOf(valid + " {}", valid.replace("\"schema_version\":1", "\"schema_version\":2"), valid.replace("\"schema_version\":1", "\"schema_version\":1,\"schema_version\":1"), valid.replace("fake_ip", "arbitrary_key"), valid.replace("set_setting", "shell"), valid.replace(":true", ":\"true\""), valid.replace("\"id\":", "\"extra\":0,\"id\":"), " ".repeat(65537))
        for (text in invalid) assertTrue(runCatching { DiagnosticScenarioParser.parse(text) }.isFailure)
    }

    @Test fun failedAssertionDoesNotPass() {
        val scenario = DiagnosticScenarioParser.parse(valid.replace("assert_setting\",\"key\":\"fake_ip\",\"value\":true", "assert_setting\",\"key\":\"fake_ip\",\"value\":false"))
        assertEquals(DiagnosticStatus.FAIL, DiagnosticScenarioRunner.run(scenario).last().status)
    }
}