package io.nekohasekai.sagernet.database

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupSortCountryTest {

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
        assertEquals(1, GroupSort.statusBucketForSort(0))
        assertEquals(2, GroupSort.statusBucketForSort(-1))
    }
}
