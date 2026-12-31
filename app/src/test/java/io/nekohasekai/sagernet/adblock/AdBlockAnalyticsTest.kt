package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class AdBlockAnalyticsTest {
    private val day = 86_400_000L
    private val now = 60 * day

    @Test fun windowUsesBothEndpointsAndIgnoresFutureRecords() {
        for (range in ChartRange.values()) {
            val start = now - range.size * range.stepMs
            val result = summarize(listOf(start - 1, start, now, now + 1).map {
                ActivitySample(it, "ads.example", "ad")
            }, range, now)
            assertEquals(range.size, result.buckets.size)
            assertEquals(1, result.buckets.first().blocked)
            assertEquals(1, result.buckets.last().blocked)
            assertEquals(2, result.total)
        }
    }

    @Test fun allRankingsUseTheSelectedPeriod() {
        val rows = listOf(ActivitySample(now, null), ActivitySample(now - day * 2, "a", "custom", "foo"),
            ActivitySample(now - day * 8, "b", "ad", "bar"))
        for ((index, range) in ChartRange.values().withIndex()) {
            val result = summarize(rows, range, now)
            assertEquals(index + 1, result.total)
            assertEquals(index, result.blocked)
            assertEquals(index, result.blockReasons.size)
            assertEquals(index, result.apps.size)
            assertEquals(index, result.topBlockedDomains.size)
        }
    }

    @Test fun limitsAndTieBreaksAreStable() {
        val rows = ('z' downTo 'a').map { ActivitySample(now, it.toString(), "ad", it.toString()) }
        val result = summarize(rows + rows.first(), ChartRange.HOURS_24, now)
        assertEquals(10, result.topBlockedDomains.size)
        assertEquals(5, result.apps.size)
        assertEquals(AppBlocks("z", 2), result.apps.first())
        assertEquals(TopBlockedDomain("a", 1), result.topBlockedDomains[1])
        assertEquals(27, result.blocked)
    }

    @Test fun legacyAndMissingPackagesRemainVisible() {
        val legacy = DnsLogEntity(domain = "a", blocked = true, timestampMs = now, blockReason = "cname:security:b")
        val app = legacy.copy(detailsJson = AdblockLogDetails("ad", packageName = "foo").toJson())
        val rows = listOf(legacy, app, app.copy(blocked = false)).map(ActivitySample::from)
        val result = summarize(rows, ChartRange.DAYS_7, now)
        assertEquals(listOf(AppBlocks("", 1), AppBlocks("foo", 1)), result.apps)
        assertEquals(listOf(BlockReasonStat("ad", 1), BlockReasonStat("security", 1)), result.blockReasons)
        assertEquals(3, result.total)
    }
}
