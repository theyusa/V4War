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
        require(steps.count { it.evidence == DiagnosticEvidence.LOCAL_RUNTIME } <= DiagnosticScenarioParser.MAX_NATIVE_STEPS)
        // Overlay mutations must never be interpreted as changes to a live VPN.
        require(!scenario.requiresLiveTraffic || (steps.size == 1 && steps.single().evidence in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK, DiagnosticEvidence.DNS_RESOLUTION)))
        require(steps.none { it.evidence == DiagnosticEvidence.DEVICE_STATE } || (steps.size == 1 && steps.single().evidence == DiagnosticEvidence.DEVICE_STATE))
        var settings = baseline
        var fixture = DiagnosticConfigFixture.DIRECT
        var profile = RouteProfile.defaultProfile()
        val catalog = RuleSetCatalog(emptyList())
        fun config() = DiagnosticConfigCheck.generate(settings, RoutingInput(profile, catalog), fixture)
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
                DiagnosticStep.AssertVpnHttps, DiagnosticStep.AssertVpnHttp3, DiagnosticStep.AssertNetworkRecovery, DiagnosticStep.AssertSelectorTransition, DiagnosticStep.AssertCoreRestart, DiagnosticStep.AssertVpnDnsA, DiagnosticStep.AssertVpnDnsAaaa, DiagnosticStep.AssertDirectDoq, is DiagnosticStep.AssertVpnDnsTransport, DiagnosticStep.AssertDirectHttps, DiagnosticStep.AssertCurrentOutboundHttps, DiagnosticStep.AssertSelectedProfileHttps -> {
                    val probe = if (!allowLiveTraffic || nativeChecks == null) DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Live traffic test not authorized or unavailable")
                    else try {
                        when (step) {
                            DiagnosticStep.AssertVpnHttps -> nativeChecks.checkVpnHttps()
                            DiagnosticStep.AssertVpnHttp3 -> nativeChecks.checkVpnHttp3()
                            DiagnosticStep.AssertNetworkRecovery -> nativeChecks.checkNetworkRecovery()
                            DiagnosticStep.AssertSelectorTransition -> nativeChecks.checkSelectorTransition()
                            DiagnosticStep.AssertCoreRestart -> nativeChecks.checkCoreRestart()
                            DiagnosticStep.AssertDirectDoq -> nativeChecks.checkDirectDoq()
                            DiagnosticStep.AssertVpnDnsA -> nativeChecks.checkVpnDnsA()
                            DiagnosticStep.AssertVpnDnsAaaa -> nativeChecks.checkVpnDnsAaaa()
                            is DiagnosticStep.AssertVpnDnsTransport -> nativeChecks.checkVpnDnsTransport(step.transport)
                            DiagnosticStep.AssertDirectHttps -> nativeChecks.checkDirectHttps()
                            DiagnosticStep.AssertCurrentOutboundHttps -> nativeChecks.checkCurrentOutboundHttps()
                            DiagnosticStep.AssertSelectedProfileHttps -> nativeChecks.checkSelectedProfileHttps()
                            else -> error("Not a live probe")
                        }
                    } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Live probe unavailable") }
                    val verifiedStatus = when {
                        shouldStop() -> DiagnosticStatus.CANCELLED
                        probe.status == DiagnosticStatus.PASS && !probe.trafficAttempted -> DiagnosticStatus.INCONCLUSIVE
                        else -> probe.status
                    }
                    result(verifiedStatus, if (verifiedStatus == DiagnosticStatus.CANCELLED && probe.status != DiagnosticStatus.CANCELLED) "Cancellation requested; active probe finished" else probe.message, step.evidence).copy(trafficAttempted = probe.trafficAttempted)
                }
                DiagnosticStep.AssertDeviceVpnState, DiagnosticStep.AssertResourceSample, DiagnosticStep.AssertResourceHistory, DiagnosticStep.AssertTimedResources, DiagnosticStep.AssertSelectorHealth -> {
                    val observed = if (nativeChecks == null) DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Device backend unavailable")
                    else try {
                        when (step) {
                            DiagnosticStep.AssertDeviceVpnState -> nativeChecks.checkDeviceVpnState()
                            DiagnosticStep.AssertResourceSample -> nativeChecks.checkResources()
                            DiagnosticStep.AssertResourceHistory -> nativeChecks.checkResourceHistory()
                            DiagnosticStep.AssertTimedResources -> nativeChecks.checkTimedResources()
                            DiagnosticStep.AssertSelectorHealth -> nativeChecks.checkSelectorHealth()
                            else -> error("Unexpected observation")
                        }
                    } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Device observation unavailable") }
                    when {
                        shouldStop() && observed.status != DiagnosticStatus.CANCELLED ->
                            result(DiagnosticStatus.CANCELLED, "Device observation cancelled", step.evidence)
                        observed.trafficAttempted ->
                            result(DiagnosticStatus.INCONCLUSIVE, "Unexpected traffic from a passive observation", step.evidence)
                        else -> result(observed.status, observed.message, step.evidence)
                    }
                }
                is DiagnosticStep.ResetOverlay -> {
                    require(step.caseNumber in 1..DiagnosticScenarioParser.MAX_CASES)
                    settings = baseline
                    fixture = DiagnosticConfigFixture.DIRECT
                    profile = RouteProfile.defaultProfile()
                    result(DiagnosticStatus.PASS, "Matrix case ${step.caseNumber}: isolated baseline restored")
                }
                is DiagnosticStep.SetFixture -> {
                    fixture = step.fixture
                    result(DiagnosticStatus.PASS, "Synthetic profile fixture: ${fixture.wireName}")
                }
                is DiagnosticStep.AssertMasquePolicy -> result(status { step.policy.verify() },
                    "MASQUE builder ${step.policy.name}: HTTP version=${step.policy.version}, fallback disabled=${step.policy.fallbackDisabled} (configuration only)")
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
                    val added = status { DiagnosticRouteMetadata.append(profile, step.rule, step.target) }
                    result(added, "Append isolated ${step.target.wireName} route rule")
                }
                is DiagnosticStep.AssertAdblock -> result(
                    status { step.check.verify() }, "AdBlock configuration: ${step.check.name}")
                DiagnosticStep.AssertAdblockEngine -> result(
                    nativeStatus { it.checkAdblockEngine() },
                    "Isolated AdBlock engine: block, allow, route and app exceptions (no traffic)", DiagnosticEvidence.LOCAL_RUNTIME)
                DiagnosticStep.AssertCoreConfig -> result(
                    nativeStatus { it.checkConfig(config()) },
                    "Native generated-config check (cache disabled for isolation)", DiagnosticEvidence.LOCAL_RUNTIME)
                is DiagnosticStep.AssertRouteQuery -> result(
                    nativeStatus { it.checkRoute(config(), step.query, step.target) },
                    "Native stripped metadata route walk: expected=${step.target.wireName} (no traffic)", DiagnosticEvidence.LOCAL_RUNTIME)
                is DiagnosticStep.AssertRoute -> result(
                    nativeStatus { it.checkRoute(config(), DiagnosticRouteInput.domain(step.domain), step.target) },
                    "Native stripped route walk: expected=${step.target.wireName} (no traffic)", DiagnosticEvidence.LOCAL_RUNTIME)
            }
        }
    }
}
