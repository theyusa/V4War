package io.nekohasekai.sagernet.database

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/**
 * Persistent per-profile quality history (latency, failures, stalls) stored as a compact JSON ring buffer.
 * Safe for concurrent reads/writes and pure-JVM unit testing via an injectable storage [File].
 */
class ServerQualityHistory(
    private val file: File,
    private val maxSamplesPerProfile: Int = 48,
) {
    enum class Trend { IMPROVING, STABLE, DEGRADING }

    data class Sample(
        val timestampMs: Long,
        val latencyMs: Int,
        val ok: Boolean,
        val stalled: Boolean = false,
    )

    data class Summary(
        val sampleCount: Int,
        val successRatePct: Int,
        val medianMs: Int,
        val p95Ms: Int,
        val stallCount: Int,
        val score: Int,
        val trend: Trend,
    )

    private val lock = Any()
    private var cache: MutableMap<Long, MutableList<Sample>>? = null

    fun record(profileId: Long, latencyMs: Int, ok: Boolean, stalled: Boolean = false, timestampMs: Long = System.currentTimeMillis()) {
        if (profileId <= 0L) return
        synchronized(lock) {
            val map = loadLocked()
            val list = map.getOrPut(profileId) { ArrayList() }
            list.add(Sample(timestampMs, latencyMs.coerceAtLeast(0), ok, stalled))
            while (list.size > maxSamplesPerProfile) list.removeAt(0)
            saveLocked(map)
        }
    }

    fun samples(profileId: Long): List<Sample> = synchronized(lock) {
        loadLocked()[profileId]?.toList().orEmpty()
    }

    fun summary(profileId: Long): Summary? = summarize(samples(profileId))

    fun prune(profileId: Long) = synchronized(lock) {
        val map = loadLocked()
        if (map.remove(profileId) != null) saveLocked(map)
    }

    private fun loadLocked(): MutableMap<Long, MutableList<Sample>> {
        cache?.let { return it }
        val out = LinkedHashMap<Long, MutableList<Sample>>()
        if (file.isFile) {
            runCatching {
                val root = JSONObject(file.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toLongOrNull() ?: continue
                    val arr = root.optJSONArray(key) ?: continue
                    val list = ArrayList<Sample>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        list.add(
                            Sample(
                                timestampMs = obj.optLong("t"),
                                latencyMs = obj.optInt("ms"),
                                ok = obj.optBoolean("ok"),
                                stalled = obj.optBoolean("st"),
                            )
                        )
                    }
                    if (list.isNotEmpty()) out[id] = list
                }
            }
        }
        cache = out
        return out
    }

    private fun saveLocked(map: Map<Long, List<Sample>>) {
        val root = JSONObject()
        for ((id, list) in map) {
            val arr = JSONArray()
            for (s in list) {
                arr.put(
                    JSONObject()
                        .put("t", s.timestampMs)
                        .put("ms", s.latencyMs)
                        .put("ok", s.ok)
                        .put("st", s.stalled)
                )
            }
            root.put(id.toString(), arr)
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) {
            if (!file.delete() || !tmp.renameTo(file)) {
                tmp.delete()
            }
        }
    }

    companion object {
        val default: ServerQualityHistory by lazy {
            ServerQualityHistory(File(io.nekohasekai.sagernet.ktx.app.filesDir, "quality_history.json"))
        }

        fun summarize(samples: List<Sample>): Summary? {
            if (samples.isEmpty()) return null
            val okSamples = samples.filter { it.ok && !it.stalled && it.latencyMs > 0 }
            val successRate = (okSamples.size * 100.0 / samples.size).roundToInt()
            val stallCount = samples.count { it.stalled }
            val sortedMs = okSamples.map { it.latencyMs }.sorted()
            val median = if (sortedMs.isEmpty()) 0 else sortedMs[sortedMs.size / 2]
            val p95 = if (sortedMs.isEmpty()) 0 else sortedMs[((sortedMs.size - 1) * 0.95).roundToInt()]

            // Score 0..100: reliability (60%) + latency (40%), penalized by stalls.
            val latencyScore = when {
                median <= 0 -> 0
                median <= 80 -> 100
                median >= 1200 -> 10
                else -> (100 - ((median - 80) * 90.0 / 1120.0)).roundToInt()
            }
            val stallPenalty = (stallCount * 10).coerceAtMost(30)
            val score = (successRate * 0.6 + latencyScore * 0.4 - stallPenalty).roundToInt().coerceIn(0, 100)

            val trend = computeTrend(okSamples)
            return Summary(
                sampleCount = samples.size,
                successRatePct = successRate,
                medianMs = median,
                p95Ms = p95,
                stallCount = stallCount,
                score = score,
                trend = trend,
            )
        }

        private fun computeTrend(okSamples: List<Sample>): Trend {
            if (okSamples.size < 4) return Trend.STABLE
            val mid = okSamples.size / 2
            val olderAvg = okSamples.subList(0, mid).map { it.latencyMs }.average()
            val recentAvg = okSamples.subList(mid, okSamples.size).map { it.latencyMs }.average()
            if (olderAvg <= 0.0) return Trend.STABLE
            val ratio = (recentAvg - olderAvg) / olderAvg
            return when {
                ratio <= -0.15 -> Trend.IMPROVING
                ratio >= 0.20 -> Trend.DEGRADING
                else -> Trend.STABLE
            }
        }
    }
}
