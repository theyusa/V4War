package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.diagnostics.*
import io.v4war.mobile.Mobile
import io.v4war.mobile.RouteTestRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Runs in :bg, never changes the selected profile, VPN settings or active core. */
object AutomatedDiagnostics {
    private val busy = AtomicBoolean(false)

    private val nativeChecks = object : DiagnosticNativeChecks {
        override fun checkConfig(config: JSONObject): DiagnosticStatus = try {
            Mobile.checkConfig(isolatedConfig(config))
            DiagnosticStatus.PASS
        } catch (_: Exception) { DiagnosticStatus.FAIL }

        override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget): DiagnosticStatus = try {
            val request = RouteTestRequest().apply {
                setConfig(isolatedConfig(config))
                setDomain(domain)
                setPort(443)
                setNetwork("tcp")
                setProtocol("tls")
            }
            DiagnosticRouteVerdict.evaluate(JSONObject(Mobile.testRoute(CoreRuntime.platform, request)), expected)
        } catch (_: Exception) { DiagnosticStatus.INCONCLUSIVE }
    }

    // Do not touch the normal core's shared cache database even when no VPN is running.
    private fun isolatedConfig(config: JSONObject): String = JSONObject(config.toString()).apply {
        optJSONObject("experimental")?.remove("cache_file")
    }.toString()

    fun run(scenarioJson: String, builtInId: String): String {
        if (!busy.compareAndSet(false, true)) return failure("busy")
        return try {
            val scenario = if (builtInId.isNotEmpty() && scenarioJson.isEmpty()) {
                (DiagnosticBuiltIns.scenarios() + DiagnosticBuiltIns.nativeScenarios()).firstOrNull { it.id == builtInId }
                    ?: return failure("invalid_scenario")
            } else if (builtInId.isEmpty()) DiagnosticScenarioParser.parse(scenarioJson)
            else return failure("invalid_scenario")
            val results = DiagnosticScenarioRunner.run(scenario, nativeChecks = nativeChecks)
            JSONObject().put("schema_version", 1).put("scenario_id", scenario.id)
                .put("steps", JSONArray().apply {
                    results.forEach { item -> put(JSONObject().put("index", item.index)
                        .put("status", item.status.name).put("evidence", item.evidence.name).put("message", item.message)) }
                }).toString()
        } catch (_: Exception) {
            failure("scenario_failed")
        } finally { busy.set(false) }
    }

    private fun failure(code: String) = JSONObject().put("schema_version", 1).put("error", code).toString()
}
