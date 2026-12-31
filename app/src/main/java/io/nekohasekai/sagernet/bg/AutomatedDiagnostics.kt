package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.diagnostics.*
import io.nekohasekai.sagernet.ktx.Logs
import io.v4war.mobile.Mobile
import io.v4war.mobile.RouteTestRequest
import org.json.JSONObject
import io.nekohasekai.sagernet.ktx.app
import java.io.File
import kotlinx.coroutines.runBlocking
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus

/** Runs in :bg, never changes the selected profile, VPN settings or active core. */
object AutomatedDiagnostics {
    private val gate = DiagnosticRunGate()
    private val liveSessions by lazy { DiagnosticLiveSessionGuard(AndroidDiagnosticSessionJournal(File(app.noBackupFilesDir, "diagnostic-session"))) }

    private val nativeChecks = object : DiagnosticNativeChecks {
        override fun checkDeviceVpnState() = DiagnosticDeviceProbe.vpnState()
        override fun checkResources() = DiagnosticDeviceProbe.resources()
        override fun checkResourceHistory(): DiagnosticProbeResult {
            val active = CoreRuntime.running ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Start a core before sampling history")
            val batch = LiveStatsRecorder.batch(0L, 0L)
            if (CoreRuntime.running !== active) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Core changed during sampling")
            return DiagnosticRuntimeSummary.history(batch, android.os.SystemClock.elapsedRealtime())
        }
        override fun checkVpnDnsA() = DiagnosticVpnProbe.dnsA()
        override fun checkVpnDnsAaaa() = DiagnosticVpnProbe.dnsAaaa()
        override fun checkVpnHttps() = DiagnosticVpnProbe.https()


        override fun checkAdblockEngine(): DiagnosticStatus {
            val mobile = Mobile::class.java
            val version = mobile.getMethod("adblockPolicyVersion").invoke(null) as Number
            if (version.toInt() < 5) return DiagnosticStatus.BLOCKED
            val preview = mobile.getMethod("adblockRoutePreview", String::class.java)
            return DiagnosticAdblockEngine.run(app.cacheDir) { input ->
                JSONObject(preview.invoke(null, input.toString()) as String)
            }
        }

        override fun checkConfig(config: JSONObject): DiagnosticStatus = try {
            Mobile.checkConfig(isolatedConfig(config))
            DiagnosticStatus.PASS
        } catch (_: Exception) { DiagnosticStatus.FAIL }

        override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget): DiagnosticStatus =
            checkRoute(config, DiagnosticRouteQuery(domain = domain, protocol = "tls"), expected)

        override fun checkRoute(config: JSONObject, query: DiagnosticRouteQuery, expected: DiagnosticRouteTarget): DiagnosticStatus = try {
            val request = RouteTestRequest().apply {
                setConfig(isolatedConfig(config))
                setDomain(query.domain)
                setIP(query.ip)
                setPackageName(query.packageName)
                setPort(query.port)
                setNetwork(query.network)
                setProtocol(query.protocol)
            }
            DiagnosticRouteVerdict.evaluate(JSONObject(Mobile.testRoute(CoreRuntime.platform, request)), expected)
        } catch (_: Exception) { DiagnosticStatus.INCONCLUSIVE }
    }

    private fun sleepOrStop(ms: Long): Boolean = try {
        Thread.sleep(ms)
        false
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        true
    }

    private fun selectorHealth(shouldStop: () -> Boolean): DiagnosticProbeResult {
        val active = CoreRuntime.running ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "No running core observed")
        val deadline = android.os.SystemClock.elapsedRealtime() + 6_000L
        while (true) {
            if (shouldStop()) return DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Smart Connect observation cancelled")
            val sample = AutoSelectorRuntime.diagnosticHealth(active.instance)
            if (CoreRuntime.running !== active) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Core changed during selector sampling")
            val pending = sample == null || sample.phase == AutoSelectorStatus.PHASE_MEASURING ||
                sample.corePhase in setOf("starting", "probing", "sample_unavailable")
            if (!pending || android.os.SystemClock.elapsedRealtime() >= deadline) {
                return sample?.let { DiagnosticRuntimeSummary.selector(it) }
                    ?: DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Smart Connect runtime attachment unavailable")
            }
            if (sleepOrStop(250L)) return DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Smart Connect observation cancelled")
        }
    }

    private fun timedResources(shouldStop: () -> Boolean): DiagnosticProbeResult {
        val active = CoreRuntime.running
            ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Start the core before recording resources")
        val started = android.os.SystemClock.elapsedRealtime()
        // Allow a full 30 seconds between the first and last one-second samples.
        val deadline = started + 33_000L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (shouldStop()) return DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Resource observation cancelled")
            if (CoreRuntime.running !== active) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Core changed during resource observation")
            if (sleepOrStop(250L)) return DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Resource observation cancelled")
        }
        val batch = LiveStatsRecorder.batch(0L, 0L)
        if (CoreRuntime.running !== active) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Core changed during resource observation")
        return DiagnosticRuntimeSummary.history(batch, android.os.SystemClock.elapsedRealtime(), started)
    }

    // Do not touch the normal core's shared cache database even when no VPN is running.
    private fun isolatedConfig(config: JSONObject): String = JSONObject(config.toString()).apply {
        optJSONObject("experimental")?.remove("cache_file")
    }.toString()

    fun run(token: String, scenarioJson: String, builtInId: String, allowLiveTraffic: Boolean, selectedProfileId: Long = 0, profileStamp: String = ""): String {
        val run = try { gate.acquire(token) } catch (_: Exception) { return failure("invalid_scenario") }
            ?: return failure("busy")
        return try {
            val scenario = if (builtInId.isNotEmpty() && scenarioJson.isEmpty()) {
                (DiagnosticBuiltIns.scenarios() + DiagnosticBuiltIns.nativeScenarios() + DiagnosticBuiltIns.observationScenarios() + DiagnosticBuiltIns.liveScenarios()).firstOrNull { it.id == builtInId }
                    ?: return failure("invalid_scenario")
            } else if (builtInId.isEmpty()) DiagnosticScenarioParser.parse(scenarioJson)
            else return failure("invalid_scenario")
            val backend = object : DiagnosticNativeChecks by nativeChecks {
                override fun checkSelectorHealth() = selectorHealth(run::shouldStop)
                override fun checkTimedResources() = timedResources(run::shouldStop)
                override fun checkDirectHttps() = DiagnosticCoreProbe.direct(run::shouldStop)
                override fun checkCurrentOutboundHttps() = DiagnosticCoreProbe.currentOutbound(run::shouldStop)
                override fun checkSelectedProfileHttps() = DiagnosticCoreProbe.profile(selectedProfileId, profileStamp, scenario.id != DiagnosticProfileMatrix.SCENARIO_ID, run::shouldStop)
                override fun checkNetworkRecovery() = DiagnosticVpnProbe.recovery(run::shouldStop)
                override fun checkSelectorTransition() = DiagnosticVpnProbe.selectorTransition(run::shouldStop)
                override fun checkCoreRestart() = DiagnosticVpnProbe.coreRestart(run::shouldStop)
                override fun checkDirectDoq() = DiagnosticCoreProbe.directDoq(run::shouldStop)
                override fun checkVpnHttp3() = DiagnosticVpnProbe.http3(run::shouldStop)
                override fun checkVpnDnsTransport(transport: DiagnosticDnsTransport) = DiagnosticVpnProbe.dnsTransport(transport, run::shouldStop)
            }
            val results = if (run.shouldStop()) {
                DiagnosticResultCodec.cancelled(scenario, if (builtInId.isNotEmpty()) scenario.id else "custom").steps
            } else {
                runBlocking {
                    liveSessions.run(scenario, allowLiveTraffic, run::shouldStop) {
                        DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, shouldStop = run::shouldStop, allowLiveTraffic = allowLiveTraffic)
                    }
                }
            }
            DiagnosticResultCodec.encode(scenario, results, runCatching { CoreRuntime.coreVersionsSummary() }.getOrDefault(""))
        } catch (e: Exception) {
            Logs.w("AutomatedDiagnostics failed: ${e.javaClass.simpleName}")
            failure("scenario_failed")
        } finally { gate.release(run) }
    }

    /** A currently executing synchronous JNI operation finishes; remaining steps are CANCELLED. */
    fun cancel(token: String): Boolean = gate.cancel(token)

    private fun failure(code: String) = JSONObject().put("schema_version", 1).put("error", code).toString()
}
