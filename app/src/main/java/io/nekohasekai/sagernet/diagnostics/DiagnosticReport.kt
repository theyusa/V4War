package io.nekohasekai.sagernet.diagnostics

import org.json.JSONArray
import org.json.JSONObject

/** Only generated diagnostics evidence; never raw configuration, user profiles or network logs. */
data class DiagnosticScenarioResult(
    val id: String,
    val category: DiagnosticCategory,
    val steps: List<DiagnosticStepResult>,
    val coreVersions: String = "",
    val error: String? = null,
    val plannedAssertions: Int = steps.count { it.assertion },
) {
    val status: DiagnosticStatus
        get() = when {
            error == "busy" -> DiagnosticStatus.BLOCKED
            error != null -> DiagnosticStatus.INCONCLUSIVE
            steps.any { it.status == DiagnosticStatus.FAIL } -> DiagnosticStatus.FAIL
            steps.any { it.status == DiagnosticStatus.CANCELLED } -> DiagnosticStatus.CANCELLED
            steps.any { it.status == DiagnosticStatus.TIMEOUT } -> DiagnosticStatus.TIMEOUT
            steps.any { it.status == DiagnosticStatus.BLOCKED } -> DiagnosticStatus.BLOCKED
            steps.any { it.status == DiagnosticStatus.WARN } -> DiagnosticStatus.WARN
            steps.any { it.status == DiagnosticStatus.INCONCLUSIVE } -> DiagnosticStatus.INCONCLUSIVE
            steps.any { it.status == DiagnosticStatus.SKIP } -> DiagnosticStatus.SKIP
            steps.none { it.assertion } -> DiagnosticStatus.INCONCLUSIVE
            steps.all { it.status == DiagnosticStatus.PASS } -> DiagnosticStatus.PASS
            else -> DiagnosticStatus.INCONCLUSIVE
        }
}

object DiagnosticResultCodec {
    const val MAX_RESPONSE_LENGTH = 128 * 1024
    private val errorCodes = setOf("busy", "invalid_scenario", "scenario_failed", "service_unavailable", "invalid_response")

    fun encode(scenario: DiagnosticScenario, steps: List<DiagnosticStepResult>, coreVersions: String): String =
        JSONObject().put("schema_version", 1).put("scenario_id", scenario.id)
            .put("core_versions", coreVersions.take(256)).put("steps", stepArray(steps)).toString()

    fun decode(raw: String, scenario: DiagnosticScenario, reportId: String): DiagnosticScenarioResult {
        require(raw.length <= MAX_RESPONSE_LENGTH)
        val response = JSONObject(raw)
        require(response.opt("schema_version") == 1)
        if (response.has("error")) {
            val error = response.opt("error") as? String
            require(error != null && error in errorCodes)
            return DiagnosticScenarioResult(reportId, scenario.category, emptyList(), error = error, plannedAssertions = scenario.steps.count { it.isAssertion })
        }
        require(response.opt("scenario_id") == scenario.id)
        val items = response.getJSONArray("steps")
        require(items.length() == scenario.steps.size)
        val steps = scenario.steps.mapIndexed { index, step ->
            val item = items.getJSONObject(index)
            require(item.opt("index") == index && item.opt("assertion") == step.isAssertion)
            val evidence = DiagnosticEvidence.valueOf(item.getString("evidence"))
            require(evidence == step.evidence)
            val elapsed = item.opt("duration_ms") as? Number ?: error("Missing duration")
            val message = item.opt("message") as? String ?: error("Missing message")
            require(elapsed.toLong() >= 0 && message.length <= 512)
            val status = DiagnosticStatus.valueOf(item.getString("status"))
            val attempted = item.opt("traffic_attempted") as? Boolean ?: error("Missing traffic evidence")
            require(!attempted || evidence in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK, DiagnosticEvidence.DNS_RESOLUTION))
            require(evidence !in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK, DiagnosticEvidence.DNS_RESOLUTION) || status != DiagnosticStatus.PASS || attempted)
            DiagnosticStepResult(index, status, evidence, message,
                elapsed.toLong(), step.isAssertion, attempted)
        }
        return DiagnosticScenarioResult(reportId, scenario.category, steps, response.optString("core_versions").take(256))
    }

    fun cancelled(scenario: DiagnosticScenario, reportId: String) = DiagnosticScenarioResult(reportId, scenario.category,
        scenario.steps.mapIndexed { index, step ->
            DiagnosticStepResult(index, DiagnosticStatus.CANCELLED, step.evidence, "Not executed", assertion = step.isAssertion)
        })

    internal fun excluded(scenario: DiagnosticScenario, reportId: String, exclusion: DiagnosticPlanPreflight.Exclusion) =
        DiagnosticScenarioResult(reportId, scenario.category, scenario.steps.mapIndexed { index, step ->
            DiagnosticStepResult(index, exclusion.status, step.evidence, exclusion.code, assertion = step.isAssertion)
        })

    internal fun stepArray(steps: List<DiagnosticStepResult>) = JSONArray().apply {
        steps.forEach { step -> put(JSONObject().put("index", step.index).put("status", step.status.name)
            .put("evidence", step.evidence.name).put("message", step.message).put("duration_ms", step.durationMs)
            .put("assertion", step.assertion).put("traffic_attempted", step.trafficAttempted)) }
    }
}

data class DiagnosticReport(
    val startedAtMs: Long,
    val durationMs: Long,
    val appVersion: String,
    val androidApi: Int,
    val abi: String,
    val scenarios: List<DiagnosticScenarioResult>,
) {
    val plannedAssertions: Int get() = scenarios.sumOf { it.plannedAssertions }
    val assertions: List<DiagnosticStepResult> get() = scenarios.flatMap { it.steps }.filter { it.assertion }

    fun toJson(): String = JSONObject().put("schema_version", 1)
        .put("scope", if (assertions.any { it.evidence in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK, DiagnosticEvidence.DNS_RESOLUTION) }) "configuration_route_walk_and_live_probes" else if (assertions.any { it.evidence == DiagnosticEvidence.DEVICE_STATE }) "configuration_route_walk_and_device_observation" else "isolated_config_and_route_walk")
        .put("device_state_observed", assertions.any { it.evidence == DiagnosticEvidence.DEVICE_STATE && it.status in setOf(DiagnosticStatus.PASS, DiagnosticStatus.WARN, DiagnosticStatus.FAIL) })
        .put("dns_resolution_attempted", assertions.any { it.evidence == DiagnosticEvidence.DNS_RESOLUTION && it.trafficAttempted })
        .put("dns_resolution_verified", assertions.any { it.evidence == DiagnosticEvidence.DNS_RESOLUTION && it.trafficAttempted && it.status == DiagnosticStatus.PASS })
        .put("vpn_traffic_tested", assertions.any { it.evidence == DiagnosticEvidence.VPN_TRAFFIC && it.trafficAttempted })
        .put("vpn_traffic_verified", assertions.any { it.evidence == DiagnosticEvidence.VPN_TRAFFIC && it.trafficAttempted && it.status == DiagnosticStatus.PASS })
        .put("external_traffic_tested", assertions.any { it.evidence == DiagnosticEvidence.EXTERNAL_NETWORK && it.trafficAttempted })
        .put("external_traffic_verified", assertions.any { it.evidence == DiagnosticEvidence.EXTERNAL_NETWORK && it.trafficAttempted && it.status == DiagnosticStatus.PASS })
        .put("persistent_settings_changed", false).put("rollback", "not_required")
        .put("started_at_epoch_ms", startedAtMs).put("duration_ms", durationMs)
        .put("app_version", appVersion).put("android_api", androidApi).put("abi", abi)
        .put("scenarios", JSONArray().apply {
            scenarios.forEach { scenario -> put(JSONObject().put("id", scenario.id).put("category", scenario.category.name)
                .put("status", scenario.status.name).put("planned_assertions", scenario.plannedAssertions).put("core_versions", scenario.coreVersions)
                .put("error", scenario.error ?: JSONObject.NULL).put("steps", DiagnosticResultCodec.stepArray(scenario.steps))) }
        }).toString(2)
}
