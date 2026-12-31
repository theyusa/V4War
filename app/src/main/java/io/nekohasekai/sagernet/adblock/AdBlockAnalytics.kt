package io.nekohasekai.sagernet.adblock

/** Rolling windows. All panels use the same clock, range and retained DNS records. */
internal enum class ChartRange(val size: Int, val stepMs: Long) {
    HOURS_24(24, 3_600_000L),
    DAYS_7(7, 86_400_000L),
    DAYS_30(30, 86_400_000L),
}

internal data class AppBlocks(val packageName: String, val count: Int)

internal data class AdBlockAnalytics(
    val buckets: List<TimeBucketStat> = emptyList(),
    val topBlockedDomains: List<TopBlockedDomain> = emptyList(),
    val blockReasons: List<BlockReasonStat> = emptyList(),
    val apps: List<AppBlocks> = emptyList(),
) {
    val total = buckets.sumOf { it.total }
    val blocked = buckets.sumOf { it.blocked }
}

/** No raw JSON in the cache. Never retain rows after log deletion or expiry. */
internal data class ActivitySample(
    val timestamp: Long,
    val domain: String?,
    val reason: String = "",
    val packageName: String = "",
) {
    companion object {
        fun from(row: DnsLogEntity): ActivitySample {
            if (!row.blocked) return ActivitySample(row.timestampMs, null)
            val detail = AdblockLogDetails.fromLog(row)
            return ActivitySample(row.timestampMs, row.domain,
                detail?.reason?.takeIf { it.isNotBlank() } ?: row.blockReason.ifBlank { "ad" },
                detail?.packageName.orEmpty())
        }
    }
}

// Owned by one lifecycle collection on Dispatchers.IO. Only decode new rows between refreshes.
internal class ActivityHistory {
    private val samples = HashMap<Long, ActivitySample>()

    fun read(dao: DnsLogDao, range: ChartRange, now: Long): AdBlockAnalytics {
        val ids = dao.activityIds(now - range.size * range.stepMs, AdBlockDatabase.DNS_LOG_RING_CAPACITY)
        samples.keys.retainAll(ids.toHashSet())
        ids.filterNot(samples::containsKey).chunked(400).forEach { batch ->
            dao.activityRows(batch).forEach { samples[it.id] = ActivitySample.from(it) }
        }
        return summarize(samples.values, range, now)
    }
}

internal fun summarize(rows: Collection<ActivitySample>, range: ChartRange, now: Long): AdBlockAnalytics {
    val start = now - range.size * range.stepMs
    val total = IntArray(range.size)
    val blocked = IntArray(range.size)
    val domains = mutableMapOf<String, Int>()
    val apps = mutableMapOf<String, Int>()
    val reasons = mutableMapOf<String, Int>()
    for (row in rows) {
        if (row.timestamp !in start..now) continue
        val index = ((row.timestamp - start) / range.stepMs).toInt().coerceAtMost(range.size - 1)
        total[index]++
        val domain = row.domain ?: continue
        blocked[index]++
        domains[domain] = (domains[domain] ?: 0) + 1
        apps[row.packageName] = (apps[row.packageName] ?: 0) + 1
        reasons[row.reason] = (reasons[row.reason] ?: 0) + 1
    }
    fun Map<String, Int>.ranked() = entries.sortedWith(
        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    return AdBlockAnalytics(
        total.indices.map { TimeBucketStat(start + it * range.stepMs, total[it], blocked[it]) },
        domains.ranked().take(10).map { TopBlockedDomain(it.key, it.value) },
        reasons.ranked().map { BlockReasonStat(it.key, it.value) },
        apps.ranked().take(5).map { AppBlocks(it.key, it.value) },
    )
}
