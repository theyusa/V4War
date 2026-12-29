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

    data class WarpProbeItem(
        val ip: String,
        val port: Int,
        val passed: Boolean,
        val handshakeMs: Long,
        val sent: Int,
        val answered: Int,
    )

    /**
     * Runs a native Go WireGuard Noise_IKpsk2 WARP endpoint probe batch via `mobile/scan.go`.
     * Returns null when the native core cannot execute (e.g. JVM unit test or invalid WARP config).
     */
    fun probeWarpBatch(
        sessionId: String,
        endpoints: List<String>,
        warpConfigJson: String,
        attempts: Int = 3,
        timeoutMs: Int = 1200,
        concurrency: Int = 16,
    ): List<WarpProbeItem>? {
        if (endpoints.isEmpty() || warpConfigJson.isBlank()) return null
        val spec = JSONObject()
            .put("entries", JSONArray(endpoints))
            .put("mode", "direct")
        val warp = JSONObject()
            .put("enabled", true)
            .put("config_json", warpConfigJson)
            .put("attempts", attempts.coerceIn(1, 5))
            .put("timeout_ms", timeoutMs.coerceIn(300, 5000))
        val req = JSONObject()
            .put("session_id", sessionId)
            .put("spec", spec)
            .put("max_targets", endpoints.size)
            .put("warp", warp)
            .put("concurrency", concurrency.coerceIn(1, 32))
        val resp = probe(req.toString())
        if (resp.optString("error").isNotBlank()) return null
        val arr = resp.optJSONArray("results") ?: return null
        if (arr.length() == 0) return null
        val out = ArrayList<WarpProbeItem>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val addr = item.optString("address").trim()
            val port = item.optInt("port", 0)
            if (addr.isEmpty() || port !in 1..65535) continue
            out.add(
                WarpProbeItem(
                    ip = addr,
                    port = port,
                    passed = item.optBoolean("passed", false),
                    handshakeMs = item.optLong("handshake_ms", timeoutMs.toLong()).coerceAtLeast(1L),
                    sent = item.optInt("sent", attempts).coerceAtLeast(1),
                    answered = item.optInt("answered", if (item.optBoolean("passed")) 1 else 0).coerceAtLeast(0),
                ),
            )
        }
        return out.takeIf { it.isNotEmpty() }
    }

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
