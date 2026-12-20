package io.nekohasekai.sagernet.database

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupSortCountryTest {
    @Test fun latencyFromTestPanelOverridesPreviousSpeedSelection() {
        val group = ProxyGroup(sortMethod = GroupSortMethod.BY_LATENCY.ordinal, testSortBy = TestBy.DL_SPEED.value)
        assertEquals(TestBy.LATENCY, group.effectiveTestSort)
        group.sortMethod = GroupSortMethod.BY_TEST_RESULT.ordinal
        assertEquals(TestBy.DL_SPEED, group.effectiveTestSort)
    }

    @Test fun nameEditsCanChangeCountryAndStatusOrder() {
        assertEquals(true, GroupSort.reads(GroupSortMethod.BY_COUNTRY, SortInput.CONFIG))
        assertEquals(true, GroupSort.reads(GroupSortMethod.BY_STATUS, SortInput.CONFIG))
    }

    @Test
    fun countryCodeUsesTestCountryFirst() {
        assertEquals("DE", GroupSort.countryCodeForSort("de", "🇺🇸 US Server"))
        assertEquals("TR", GroupSort.countryCodeForSort(" tr ", "Istanbul"))
    }

    @Test
    fun countryCodeFallsBackToFlagEmojiInName() {
        assertEquals("TR", GroupSort.countryCodeForSort(null, "🇹🇷 Istanbul #1"))
        assertEquals("US", GroupSort.countryCodeForSort("", "Node 🇺🇸 New York"))
        assertEquals("", GroupSort.countryCodeForSort(null, "Plain Node"))
        assertEquals("", GroupSort.countryCodeForSort("INVALID", "No flag"))
    }

    @Test
    fun statusBucketOrdersHealthyThenUntestedThenFailed() {
        assertEquals(0, GroupSort.statusBucketForSort(45))
        assertEquals(0, GroupSort.statusBucketForSort(ProxyEntity.LATENCY_CONNECT_ONLY))
        assertEquals(1, GroupSort.statusBucketForSort(0))
        assertEquals(2, GroupSort.statusBucketForSort(-1))
    }
}
