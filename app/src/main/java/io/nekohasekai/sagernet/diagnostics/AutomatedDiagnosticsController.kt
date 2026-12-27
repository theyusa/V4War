package io.nekohasekai.sagernet.diagnostics

import android.os.Build
import android.os.SystemClock
import androidx.annotation.MainThread
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.bg.CoreServiceClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Immutable input for an isolated run. Custom names and IDs are never exported. */
class DiagnosticPlanItem private constructor(val scenario: DiagnosticScenario, val source: String?) {
    val reportId: String get() = if (source == null) scenario.id else "custom"

    companion object {
        fun builtIn(scenario: DiagnosticScenario) = DiagnosticPlanItem(scenario, null)
        fun custom(source: String) = DiagnosticPlanItem(DiagnosticScenarioParser.parse(source), source)
    }
}

/** Main-process owner, independent of a Fragment view or configuration change. */
object AutomatedDiagnosticsController {
    val builtIns = (DiagnosticBuiltIns.scenarios() + DiagnosticBuiltIns.nativeScenarios() + DiagnosticBuiltIns.observationScenarios() + DiagnosticBuiltIns.liveScenarios()).map(DiagnosticPlanItem::builtIn)

    data class State(
        val plan: List<DiagnosticPlanItem>,
        val running: Boolean = false,
        val stopping: Boolean = false,
        val completed: Int = 0,
        val current: DiagnosticPlanItem? = null,
        val report: DiagnosticReport? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(State(builtIns.filterNot { it.scenario.requiresLiveTraffic || it.scenario.steps.any { step -> step.evidence == DiagnosticEvidence.DEVICE_STATE } }))
    val state = mutableState.asStateFlow()
    private var activeToken: String? = null

    @MainThread
    fun select(plan: List<DiagnosticPlanItem>): Boolean {
        if (mutableState.value.running || plan.isEmpty()) return false
        if (plan.any { it.source != null }) {
            if (plan.size != 1) return false
        } else if (plan.distinct().size != plan.size || !builtIns.containsAll(plan)) return false
        mutableState.value = mutableState.value.copy(plan = plan.toList())
        return true
    }

    @MainThread
    fun start(confirmedLive: Boolean = false, selectedProfileId: Long = 0): Boolean {
        val initial = mutableState.value
        if (initial.running || initial.plan.isEmpty()) return false
        val plan = initial.plan.toList()
        if (plan.any { it.scenario.requiresLiveTraffic } && !confirmedLive) return false
        if (plan.any { it.reportId == "selected-profile-https" } && selectedProfileId <= 0) return false
        mutableState.value = State(plan, running = true)
        scope.launch {
            val startedAt = System.currentTimeMillis()
            val started = SystemClock.elapsedRealtime()
            val results = mutableListOf<DiagnosticScenarioResult>()
            for (item in plan) {
                mutableState.value = mutableState.value.copy(current = item)
                val result = if (mutableState.value.stopping) {
                    DiagnosticResultCodec.cancelled(item.scenario, item.reportId)
                } else {
                    val token = UUID.randomUUID().toString()
                    activeToken = token
                    try {
                        val raw = withContext(Dispatchers.IO) {
                            CoreServiceClient.callWithBindTimeout(10_000) { service ->
                                service.runDiagnosticScenario(token, item.source.orEmpty(), if (item.source == null) item.scenario.id else "", confirmedLive && item.scenario.requiresLiveTraffic, if (item.reportId == "selected-profile-https") selectedProfileId else 0L)
                            }
                        }
                        try { DiagnosticResultCodec.decode(raw, item.scenario, item.reportId) }
                        catch (_: Exception) { failure(item, "invalid_response") }
                    } catch (_: Exception) {
                        failure(item, "service_unavailable")
                    } finally { activeToken = null }
                }
                results.add(result)
                mutableState.value = mutableState.value.copy(completed = results.size)
            }
            val report = DiagnosticReport(startedAt, SystemClock.elapsedRealtime() - started,
                BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), results.toList())
            mutableState.value = State(plan, completed = results.size, report = report)
        }
        return true
    }

    @MainThread
    fun stop() {
        val now = mutableState.value
        if (!now.running || now.stopping) return
        mutableState.value = now.copy(stopping = true)
        val token = activeToken ?: return
        scope.launch {
            // Cancellation can arrive before the service registers the token. Retry only for this run.
            while (activeToken == token && mutableState.value.running) {
                val acknowledged = try {
                    withContext(Dispatchers.IO) {
                        CoreServiceClient.callWithBindTimeout(2_000) { it.cancelDiagnosticScenario(token) }
                    }
                } catch (_: Exception) { false }
                if (acknowledged) break
                delay(200)
            }
        }
    }

    private fun failure(item: DiagnosticPlanItem, code: String) =
        DiagnosticScenarioResult(item.reportId, item.scenario.category, emptyList(), error = code, plannedAssertions = item.scenario.steps.count { it.isAssertion })
}
