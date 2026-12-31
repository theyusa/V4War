package io.nekohasekai.sagernet.ui.adblock

import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.adblock.AdblockLogDetails
import io.nekohasekai.sagernet.adblock.ChartRange
import io.nekohasekai.sagernet.adblock.DnsLogDao
import io.nekohasekai.sagernet.adblock.DnsLogEntity

internal data class LogScope(
    val label: String,
    val range: ChartRange,
    val packageName: String? = null,
    val domain: String? = null,
)

internal data class IndexedLog(val log: DnsLogEntity) {
    private val details = AdblockLogDetails.fromLog(log)
    val packageName = details?.packageName.orEmpty()
    val reason = details?.reason?.ifBlank { log.blockReason } ?: log.blockReason

    fun matches(scope: LogScope?, blocked: Boolean?, now: Long): Boolean {
        if (blocked != null && log.blocked != blocked) return false
        if (scope == null) return true
        if (scope.packageName != null && packageName != scope.packageName) return false
        if (scope.domain != null && log.domain != scope.domain) return false
        return log.timestampMs in (now - scope.range.size * scope.range.stepMs)..now
    }
}

/** One reader per visible log tab. Decode only new rows, discard evicted or cleared IDs. */
internal class LogIndex {
    private val cache = HashMap<Long, IndexedLog>()
    fun read(dao: DnsLogDao): List<IndexedLog> {
        val ids = dao.activityIds(0L, AdBlockDatabase.DNS_LOG_RING_CAPACITY)
        cache.keys.retainAll(ids.toHashSet())
        ids.filterNot(cache::containsKey).chunked(400).forEach { batch ->
            dao.activityRows(batch).forEach { cache[it.id] = IndexedLog(it) }
        }
        return ids.mapNotNull(cache::get)
    }
}
