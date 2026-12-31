package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticAdblockTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun malformedOrMissingVerdictsCannotPassAndFilesAreRemoved() {
        for (response in listOf("{}", """{"mode":"apply","evaluated":"true","blocked":true}""")) {
            val status = DiagnosticAdblockEngine.run(folder.root) { input ->
                assertTrue(File(input.getString("ad_file")).isFile)
                JSONObject(response)
            }
            assertEquals(DiagnosticStatus.FAIL, status)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
        assertThrows(IllegalStateException::class.java) {
            DiagnosticAdblockEngine.run(folder.root) { error("backend unavailable") }
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun isolatedEngineUsesSyntheticRulesAndReportsLocalEvidence() {
        val scenario = DiagnosticBuiltIns.nativeScenarios().single { it.id == "adblock-engine" }
        assertFalse(scenario.requiresLiveTraffic)
        val seen = mutableListOf<String>()
        val status = DiagnosticAdblockEngine.run(folder.root) { request ->
            val domain = request.getString("domain")
            assertTrue(domain.endsWith(".example.invalid"))
            val mode = when {
                !request.getBoolean("enabled") -> "disabled"
                request.has("bypass_packages") -> "app_exempt"
                request.getString("package_name").isEmpty() -> "default"
                domain.startsWith("safe.") -> "bypass"
                else -> "apply"
            }
            seen.add(mode)
            val listed = domain in File(request.getString("ad_file")).readLines()
            JSONObject().put("mode", mode).put("evaluated", mode == "apply")
                .put("blocked", mode == "apply" && listed)
        }
        assertEquals(DiagnosticStatus.PASS, status)
        assertEquals(listOf("apply", "apply", "bypass", "default", "app_exempt", "disabled"), seen)
        assertTrue(folder.root.listFiles()!!.isEmpty())
        assertEquals(DiagnosticEvidence.LOCAL_RUNTIME, scenario.steps.single().evidence)
    }
}
