package io.nekohasekai.sagernet.ui.adblock

import io.nekohasekai.sagernet.adblock.AdblockLogDetails
import io.nekohasekai.sagernet.adblock.ChartRange
import io.nekohasekai.sagernet.adblock.DnsLogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockLogQueryTest {
    private val now = 100L * 86_400_000
    private val scope = LogScope("Chrome", ChartRange.HOURS_24, packageName = "com.android.chrome")
    private val log = DnsLogEntity(domain = "ads.example", blocked = true, timestampMs = now,
        detailsJson = AdblockLogDetails(packageName = "com.android.chrome").toJson())

    @Test fun exactPackageAndDecision() {
        assertTrue(IndexedLog(log).matches(scope, true, now))
        assertFalse(IndexedLog(log.copy(blocked = false)).matches(scope, true, now))
        assertTrue(IndexedLog(log.copy(blocked = false)).matches(scope, null, now))
        assertFalse(IndexedLog(log.copy(detailsJson = AdblockLogDetails(packageName = "com.android.chrome.beta").toJson()))
            .matches(scope, true, now))
    }

    @Test fun missingAppsAndLegacyDetails() {
        val unknown = IndexedLog(log.copy(detailsJson = "broken"))
        assertTrue(unknown.matches(scope.copy(packageName = ""), true, now))
        assertFalse(unknown.matches(scope, true, now))
        assertTrue(IndexedLog(log.copy(detailsJson = "", blockReason = "detail:" + log.detailsJson))
            .matches(scope, true, now))
    }

    @Test fun matchDomainAndRollingRange() {
        val row = IndexedLog(log)
        assertTrue(row.matches(scope.copy(domain = "ads.example"), true, now + 86_400_000))
        assertFalse(row.matches(scope.copy(domain = "example"), true, now))
        assertFalse(row.matches(scope, true, now + 86_400_001))
        assertTrue(row.matches(scope.copy(range = ChartRange.DAYS_7), true, now + 86_400_001))
        assertFalse(row.matches(scope, true, now - 1))
    }

    @Test fun includeMatchesBeyondTheMostRecentPage() {
        val data = (1L..1500L).map { IndexedLog(log.copy(id = it, timestampMs = now - it)) }
        assertEquals(1500, data.count { it.matches(scope, true, now) })
    }
}
