package io.nekohasekai.sagernet.bg.proto

import io.v4war.mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kotlin bridge over the native Go scanner exported by `V4WarCore.aar` (`mobile/scan.go`).
 * Supports WARP WireGuard endpoint scanning, DNS/XDNS resolver probing, TCP/UDP port probing,
 * and network reachability checks without blocking the main thread.
 */
object CoreScanner {

    data class NetworkCheckResult(
        val up: Boolean,
        val error: String,
        val systemResolvers: List<String>,
    )

    data class ScanCounters(
        val probed: Long,
        val passed: Long,
        val failed: Long,
    )

    data class QueryResult(
        val lastSeq: Long,
        val eventsJson: JSONArray,
        val counters: ScanCounters,
    )

    /** Runs a blocking probe chunk (call from IO dispatcher). Returns raw JSON response from core. */
    fun probe(requestJson: String): JSONObject =
        runCatching { JSONObject(Mobile.scanProbe(requestJson)) }
            .getOrElse { JSONObject().put("error", it.message ?: "scan probe failed") }

    /** Polls incremental events and cumulative counters for [sessionId] after [afterSeq]. */
    fun query(sessionId: String, afterSeq: Long = 0L): QueryResult {
        val obj = runCatching { JSONObject(Mobile.queryScan(sessionId, afterSeq)) }.getOrElse { JSONObject() }
        val events = obj.optJSONArray("events") ?: JSONArray()
        return QueryResult(
            lastSeq = obj.optLong("last_seq", afterSeq),
            eventsJson = events,
            counters = ScanCounters(
                probed = obj.optLong("probed"),
                passed = obj.optLong("passed"),
                failed = obj.optLong("failed"),
            ),
        )
    }

    /** Aborts any in-flight probes or URL tests belonging to [sessionId]. */
    fun stop(sessionId: String) {
        runCatching { Mobile.stopScan(sessionId) }
    }

    /** Checks physical network reachability (direct targets or system DNS resolvers on port 53). */
    fun checkNetwork(
        targets: List<String> = emptyList(),
        timeoutMs: Int = 3_000,
        dns: Boolean = false,
        systemResolvers: List<String> = emptyList(),
    ): NetworkCheckResult {
        val req = JSONObject()
            .put("targets", JSONArray(targets))
            .put("timeout_ms", timeoutMs)
            .put("dns", dns)
            .put("system_resolvers", JSONArray(systemResolvers))
        val obj = runCatching { JSONObject(Mobile.scanCheckNetwork(req.toString())) }.getOrElse {
            return NetworkCheckResult(false, it.message ?: "network check failed", emptyList())
        }
        val resolversArr = obj.optJSONArray("system_resolvers") ?: JSONArray()
        val resolvers = ArrayList<String>(resolversArr.length())
        for (i in 0 until resolversArr.length()) {
            val s = resolversArr.optString(i)
            if (s.isNotBlank()) resolvers.add(s)
        }
        return NetworkCheckResult(
            up = obj.optBoolean("up"),
            error = obj.optString("error"),
            systemResolvers = resolvers,
        )
    }
}
