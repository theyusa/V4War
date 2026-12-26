package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings

/** Runs only bounded, in-memory settings checks. No service or database access. */
object DiagnosticScenarioRunner {
    fun run(scenario: DiagnosticScenario, baseline: GeneratorSettings = GeneratorSettings()): List<DiagnosticStepResult> {
        val steps = scenario.steps.toList()
        require(steps.size in 1..DiagnosticScenarioParser.MAX_STEPS)
        var settings = baseline
        return steps.mapIndexed { index, step ->
            when (step) {
                is DiagnosticStep.SetBoolean -> {
                    settings = DiagnosticSettingsOverlay.apply(settings, step.key, step.value)
                    DiagnosticStepResult(index, DiagnosticStatus.PASS, DiagnosticEvidence.CONFIGURATION,
                        "Overlay updated: ${step.key.wireName}=${step.value}")
                }
                is DiagnosticStep.AssertConfig -> {
                    val status = try {
                        if (DiagnosticConfigCheck.matches(DiagnosticConfigCheck.generate(settings), step.path, step.expected))
                            DiagnosticStatus.PASS else DiagnosticStatus.FAIL
                    } catch (e: Exception) {
                        DiagnosticStatus.FAIL
                    }
                    DiagnosticStepResult(index, status, DiagnosticEvidence.CONFIGURATION,
                        "Generated configuration ${step.path}: expected=${step.expected}")
                }
                is DiagnosticStep.SetPackages -> {
                    settings = settings.copy(perAppPackages = DiagnosticPackages.parse(step.packages))
                    DiagnosticStepResult(index, DiagnosticStatus.PASS, DiagnosticEvidence.CONFIGURATION,
                        "Package overlay updated: ${step.packages.size} entries")
                }
                is DiagnosticStep.AssertConfigPackages -> {
                    val status = try {
                        if (DiagnosticConfigCheck.matchesPackages(DiagnosticConfigCheck.generate(settings), step.path, step.expected))
                            DiagnosticStatus.PASS else DiagnosticStatus.FAIL
                    } catch (_: Exception) { DiagnosticStatus.FAIL }
                    DiagnosticStepResult(index, status, DiagnosticEvidence.CONFIGURATION,
                        "Generated configuration ${step.path}: expected ${step.expected.size} specific packages")
                }
                is DiagnosticStep.AssertBoolean -> {
                    val actual = DiagnosticSettingsOverlay.read(settings, step.key)
                    DiagnosticStepResult(index,
                        if (actual == step.expected) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                        DiagnosticEvidence.CONFIGURATION,
                        "Overlay ${step.key.wireName}: expected=${step.expected}, actual=$actual")
                }
            }
        }
    }
}
