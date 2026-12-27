package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog

/** Isolated overlays only. A native backend can validate a config or walk synthetic route metadata. */
object DiagnosticScenarioRunner {
    fun run(
        scenario: DiagnosticScenario,
        baseline: GeneratorSettings = GeneratorSettings(),
        nativeChecks: DiagnosticNativeChecks? = null,
        shouldStop: () -> Boolean = { false },
        allowLiveTraffic: Boolean = false,
    ): List<DiagnosticStepResult> {
        val steps = scenario.steps.toList()
        require(steps.size in 1..DiagnosticScenarioParser.MAX_STEPS)
        require(steps.count { it is DiagnosticStep.AssertCoreConfig || it is DiagnosticStep.AssertRoute } <= DiagnosticScenarioParser.MAX_NATIVE_STEPS)
        // Overlay mutations must never be interpreted as changes to a live VPN.
        require(!scenario.requiresLiveTraffic || (steps.size == 1 && steps.single().evidence in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK)))
        var settings = baseline
        val profile = RouteProfile.defaultProfile()
        val routing = RoutingInput(profile, RuleSetCatalog(emptyList()))
        fun config() = DiagnosticConfigCheck.generate(settings, routing)
        fun status(check: () -> Boolean) = try {
            if (check()) DiagnosticStatus.PASS else DiagnosticStatus.FAIL
        } catch (_: Exception) { DiagnosticStatus.FAIL }
        fun nativeStatus(check: (DiagnosticNativeChecks) -> DiagnosticStatus): DiagnosticStatus =
            if (nativeChecks == null) DiagnosticStatus.BLOCKED else try { check(nativeChecks) }
            catch (_: Exception) { DiagnosticStatus.INCONCLUSIVE }

        var stopped = false
        return steps.mapIndexed { index, step ->
            if (stopped || shouldStop()) {
                stopped = true
                return@mapIndexed DiagnosticStepResult(index, DiagnosticStatus.CANCELLED, step.evidence,
                    "Not executed", assertion = step.isAssertion)
            }
            val started = System.nanoTime()
            fun result(status: DiagnosticStatus, message: String, evidence: DiagnosticEvidence = DiagnosticEvidence.CONFIGURATION) =
                DiagnosticStepResult(index, status, evidence, message, (System.nanoTime() - started).coerceAtLeast(0) / 1_000_000, step.isAssertion)
            when (step) {
                DiagnosticStep.AssertVpnHttps, DiagnosticStep.AssertDirectHttps, DiagnosticStep.AssertCurrentOutboundHttps -> {
                    val probe = if (!allowLiveTraffic || nativeChecks == null) DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Live traffic test not authorized or unavailable")
                    else try {
                        when (step) {
                            DiagnosticStep.AssertVpnHttps -> nativeChecks.checkVpnHttps()
                            DiagnosticStep.AssertDirectHttps -> nativeChecks.checkDirectHttps()
                            DiagnosticStep.AssertCurrentOutboundHttps -> nativeChecks.checkCurrentOutboundHttps()
                            else -> error("Not a live probe")
                        }
                    } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Live probe unavailable") }
                    val verifiedStatus = if (probe.status == DiagnosticStatus.PASS && !probe.trafficAttempted) DiagnosticStatus.INCONCLUSIVE else probe.status
                    result(verifiedStatus, probe.message, step.evidence).copy(trafficAttempted = probe.trafficAttempted)
                }
                is DiagnosticStep.SetScalar -> {
                    settings = step.key.apply(settings, step.value)
                    result(DiagnosticStatus.PASS, "Overlay updated: ${step.key.wireName}=${step.value.display}")
                }
                is DiagnosticStep.AssertScalar -> result(
                    status { step.key.requireValid(step.expected); step.key.read(settings) == step.expected },
                    "Overlay ${step.key.wireName}: expected=${step.expected.display}")
                is DiagnosticStep.AssertConfigScalar -> result(
                    status { DiagnosticConfigCheck.matchesScalar(config(), step.key, step.expected) },
                    "Generated configuration ${step.key.configPath}: expected=${step.expected.display}")
                is DiagnosticStep.SetBoolean -> {
                    settings = DiagnosticSettingsOverlay.apply(settings, step.key, step.value)
                    result(DiagnosticStatus.PASS, "Overlay updated: ${step.key.wireName}=${step.value}")
                }
                is DiagnosticStep.SetPackages -> {
                    settings = settings.copy(perAppPackages = DiagnosticPackages.parse(step.packages))
                    result(DiagnosticStatus.PASS, "Package overlay updated: ${step.packages.size} entries")
                }
                is DiagnosticStep.AssertConfig -> result(
                    status { DiagnosticConfigCheck.matches(config(), step.path, step.expected) },
                    "Generated configuration ${step.path}: expected=${step.expected}")
                is DiagnosticStep.AssertConfigPackages -> result(
                    status { DiagnosticConfigCheck.matchesPackages(config(), step.path, step.expected) },
                    "Generated configuration ${step.path}: expected ${step.expected.size} specific packages")
                is DiagnosticStep.AssertBoolean -> {
                    val actual = DiagnosticSettingsOverlay.read(settings, step.key)
                    result(if (actual == step.expected) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                        "Overlay ${step.key.wireName}: expected=${step.expected}, actual=$actual")
                }
                is DiagnosticStep.AddRouteRule -> {
                    val added = status {
                        // Each step appends a separate rule; never merge it with an earlier action group.
                        val single = RouteProfile()
                        val valid = single.appendSimpleAddressRule(DiagnosticRouteInput.rule(step.rule), step.target.outboundId)
                        if (valid) profile.rules.add(single.rules.single())
                        valid
                    }
                    result(added, "Append isolated ${step.target.wireName} route rule")
                }
                DiagnosticStep.AssertCoreConfig -> result(
                    nativeStatus { it.checkConfig(config()) },
                    "Native generated-config check (cache disabled for isolation)", DiagnosticEvidence.LOCAL_RUNTIME)
                is DiagnosticStep.AssertRoute -> result(
                    nativeStatus { it.checkRoute(config(), DiagnosticRouteInput.domain(step.domain), step.target) },
                    "Native stripped route walk: expected=${step.target.wireName} (no traffic)", DiagnosticEvidence.LOCAL_RUNTIME)
            }
        }
    }
}
