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
        val totalRuns: Int = plan.size,
        val plannedChecks: Int = plan.sumOf { item -> item.scenario.steps.count { it.isAssertion } },
        val currentReportId: String = "",
        val aliasLabels: Map<String, String> = emptyMap(),
        val currentStartedElapsedMs: Long = 0L,
    )

    private data class Execution(
        val item: DiagnosticPlanItem,
        val reportId: String,
        val profile: DiagnosticProfileTarget? = null,
        val exclusion: DiagnosticPlanPreflight.Exclusion? = null,
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(State(emptyList()))
    val state = mutableState.asStateFlow()
    private var activeToken: String? = null

    @MainThread
    fun select(plan: List<DiagnosticPlanItem>): Boolean {
        if (mutableState.value.running) return false
        if (plan.any { it.source != null }) {
            if (plan.size != 1) return false
        } else if (plan.distinct().size != plan.size || !builtIns.containsAll(plan)) return false
        mutableState.value = State(plan.toList(), report = mutableState.value.report, aliasLabels = mutableState.value.aliasLabels)
        return true
    }

    @MainThread
    internal fun start(confirmedLive: Boolean = false, selectedProfile: DiagnosticProfileTarget? = null,
                       matrixProfiles: List<DiagnosticProfileTarget> = emptyList(), matrixLabels: List<String> = emptyList(),
                       exclusions: Map<DiagnosticPlanItem, DiagnosticPlanPreflight.Exclusion> = emptyMap()): Boolean {
        val initial = mutableState.value
        if (initial.running || initial.plan.isEmpty()) return false
        val plan = initial.plan.toList()
        if (!plan.containsAll(exclusions.keys)) return false
        val runnable = plan.filterNot { it in exclusions }
        if (runnable.any { it.scenario.requiresLiveTraffic } && !confirmedLive) return false
        val hasMatrix = runnable.any { it.reportId == DiagnosticProfileMatrix.SCENARIO_ID }
        if (hasMatrix) {
            if (matrixProfiles.size !in 2..DiagnosticProfileMatrix.MAX_PROFILES || matrixLabels.size != matrixProfiles.size) return false
        } else if (matrixProfiles.isNotEmpty() || matrixLabels.isNotEmpty()) return false
        if (runnable.any { it.reportId == "selected-profile-https" } && selectedProfile == null) return false
        val aliases = mutableMapOf<String, String>()
        val execution = plan.flatMap { item ->
            if (item !in exclusions && item.reportId == DiagnosticProfileMatrix.SCENARIO_ID) {
                val rows = runCatching { DiagnosticProfileMatrix.rows(matrixProfiles) }.getOrNull() ?: return false
                rows.mapIndexed { index, row ->
                    aliases[row.reportId] = matrixLabels[index].take(160)
                    Execution(item, row.reportId, row.target)
                }
            } else {
                listOf(Execution(item, item.reportId, selectedProfile.takeIf { _ -> item.reportId == "selected-profile-https" }, exclusions[item]))
            }
        }
        val checks = execution.sumOf { entry -> entry.item.scenario.steps.count { it.isAssertion } }
        mutableState.value = State(plan, running = true, totalRuns = execution.size, plannedChecks = checks, aliasLabels = aliases.toMap())
        scope.launch {
            val startedAt = System.currentTimeMillis()
            val started = SystemClock.elapsedRealtime()
            val results = mutableListOf<DiagnosticScenarioResult>()
            for (entry in execution) {
                val item = entry.item
                mutableState.value = mutableState.value.copy(
                    current = item,
                    currentReportId = entry.reportId,
                    currentStartedElapsedMs = SystemClock.elapsedRealtime(),
                )
                val result = if (entry.exclusion != null) {
                    DiagnosticResultCodec.excluded(item.scenario, entry.reportId, entry.exclusion)
                } else if (mutableState.value.stopping) {
                    DiagnosticResultCodec.cancelled(item.scenario, entry.reportId)
                } else {
                    val token = UUID.randomUUID().toString()
                    activeToken = token
                    try {
                        val raw = withContext(Dispatchers.IO) {
                            CoreServiceClient.callWithBindTimeout(10_000) { service ->
                                service.runDiagnosticScenario(token, item.source.orEmpty(), if (item.source == null) item.scenario.id else "",
                                    confirmedLive && item.scenario.requiresLiveTraffic, entry.profile?.id ?: 0L, entry.profile?.stamp.orEmpty())
                            }
                        }
                        try { DiagnosticResultCodec.decode(raw, item.scenario, entry.reportId) }
                        catch (_: Exception) { failure(entry, "invalid_response") }
                    } catch (_: Exception) {
                        failure(entry, "service_unavailable")
                    } finally { activeToken = null }
                }
                results.add(result)
                mutableState.value = mutableState.value.copy(completed = results.size, currentStartedElapsedMs = 0L)
            }
            val report = DiagnosticReport(startedAt, SystemClock.elapsedRealtime() - started,
                BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), results.toList())
            mutableState.value = State(plan, completed = results.size, report = report, totalRuns = execution.size, plannedChecks = checks, aliasLabels = aliases)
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

    private fun failure(entry: Execution, code: String) =
        DiagnosticScenarioResult(entry.reportId, entry.item.scenario.category, emptyList(), error = code,
            plannedAssertions = entry.item.scenario.steps.count { it.isAssertion })
}
