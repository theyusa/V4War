package io.nekohasekai.sagernet.route

import org.json.JSONObject

/**
 * Backend aggregation model for real-time **Connection Monitor** and **Route Inspector**.
 * Consumes live connection snapshots (from core stats/tracker) and computes per-rule hit counts,
 * traffic totals, and filterable connection lists without touching UI state.
 */
object RouteInspector {

    data class ConnectionEntry(
        val id: String,
        val host: String,
        val destinationIp: String,
        val port: Int,
        val network: String,
        val protocol: String,
        val outbound: String,
        val matchedRule: String,
        val processOrApp: String,
        val uploadBytes: Long,
        val downloadBytes: Long,
        val startedAtMs: Long,
        val active: Boolean = true,
    )

    data class RuleHitStat(
        val ruleName: String,
        val outbound: String,
        val hitCount: Int,
        val activeCount: Int,
        val totalUploadBytes: Long,
        val totalDownloadBytes: Long,
    )

    data class Filter(
        val query: String = "",
        val outbound: String = "",
        val onlyActive: Boolean = false,
    )

    /** Filters connections by host/IP/app/rule substring, outbound tag, and active status. */
    fun filterConnections(entries: List<ConnectionEntry>, filter: Filter): List<ConnectionEntry> {
        val q = filter.query.trim().lowercase()
        val out = filter.outbound.trim()
        return entries.filter { e ->
            if (filter.onlyActive && !e.active) return@filter false
            if (out.isNotEmpty() && !e.outbound.equals(out, ignoreCase = true)) return@filter false
            if (q.isNotEmpty()) {
                val matched = e.host.lowercase().contains(q) ||
                    e.destinationIp.lowercase().contains(q) ||
                    e.matchedRule.lowercase().contains(q) ||
                    e.processOrApp.lowercase().contains(q) ||
                    e.outbound.lowercase().contains(q)
                if (!matched) return@filter false
            }
            true
        }.sortedWith(compareByDescending<ConnectionEntry> { it.active }.thenByDescending { it.startedAtMs })
    }

    /** Aggregates per-rule hit counts and traffic totals, sorted by hit count descending. */
    fun aggregateByRule(entries: List<ConnectionEntry>): List<RuleHitStat> {
        if (entries.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<Pair<String, String>, MutableList<ConnectionEntry>>()
        for (entry in entries) {
            val rule = entry.matchedRule.ifBlank { "default" }
            val outbound = entry.outbound.ifBlank { "unknown" }
            grouped.getOrPut(rule to outbound) { ArrayList() }.add(entry)
        }
        return grouped.map { (key, list) ->
            RuleHitStat(
                ruleName = key.first,
                outbound = key.second,
                hitCount = list.size,
                activeCount = list.count { it.active },
                totalUploadBytes = list.sumOf { it.uploadBytes },
                totalDownloadBytes = list.sumOf { it.downloadBytes },
            )
        }.sortedWith(compareByDescending<RuleHitStat> { it.hitCount }.thenByDescending { it.totalDownloadBytes + it.totalUploadBytes })
    }

    /** Parses Clash API `/connections` JSON payload into [ConnectionEntry] records. */
    fun parseClashConnections(jsonBody: String): List<ConnectionEntry> {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("connections") ?: return emptyList()
        val out = ArrayList<ConnectionEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val meta = item.optJSONObject("metadata") ?: JSONObject()
            val chains = item.optJSONArray("chains")
            val outbound = chains?.optString(0)?.takeIf { it.isNotBlank() } ?: "direct"
            val rule = item.optString("rule").trim()
            val payload = item.optString("rulePayload").trim()
            val matchedRule = when {
                rule.isNotEmpty() && payload.isNotEmpty() -> "$rule ($payload)"
                rule.isNotEmpty() -> rule
                payload.isNotEmpty() -> payload
                else -> "default"
            }
            out.add(
                ConnectionEntry(
                    id = item.optString("id"),
                    host = meta.optString("host").ifBlank { meta.optString("destinationIP") },
                    destinationIp = meta.optString("destinationIP"),
                    port = meta.optString("destinationPort").toIntOrNull() ?: 0,
                    network = meta.optString("network"),
                    protocol = meta.optString("type"),
                    outbound = outbound,
                    matchedRule = matchedRule,
                    processOrApp = meta.optString("processPath").ifBlank { meta.optString("process") },
                    uploadBytes = item.optLong("upload", 0L).coerceAtLeast(0L),
                    downloadBytes = item.optLong("download", 0L).coerceAtLeast(0L),
                    startedAtMs = 0L,
                    active = true,
                ),
            )
        }
        return out
    }
}
