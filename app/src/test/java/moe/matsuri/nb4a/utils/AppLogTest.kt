package moe.matsuri.nb4a.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogTest {

    @Test
    fun levelParsingMapsCoreAndAppLevels() {
        assertEquals(AppLog.Level.DEBUG, AppLog.Level.fromId("trace"))
        assertEquals(AppLog.Level.DEBUG, AppLog.Level.fromId("DEBUG"))
        assertEquals(AppLog.Level.INFO, AppLog.Level.fromId("info"))
        assertEquals(AppLog.Level.WARNING, AppLog.Level.fromId("warn"))
        assertEquals(AppLog.Level.WARNING, AppLog.Level.fromId("warning"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("error"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("fatal"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("panic"))
    }

    @Test
    fun sourceLookupSupportsAllChannels() {
        assertEquals(AppLog.Source.SINGBOX, AppLog.Source.fromId("singbox"))
        assertEquals(AppLog.Source.XRAY, AppLog.Source.fromId("XRAY"))
        assertEquals(AppLog.Source.APP, AppLog.Source.fromId("app"))
        assertEquals(null, AppLog.Source.fromId("unknown"))
    }

    @Test
    fun formatEntriesIncludesSourceAndPrevSessionTag() {
        val entries = listOf(
            AppLog.Entry(
                id = 1L,
                timestampMs = 1700000000000L,
                timestampText = "2026-12-11 00:00:00.000",
                source = AppLog.Source.SINGBOX,
                level = AppLog.Level.INFO,
                message = "router started",
                fromPreviousSession = false,
            ),
            AppLog.Entry(
                id = 2L,
                timestampMs = 1700000001000L,
                timestampText = "2026-12-11 00:00:01.000",
                source = AppLog.Source.XRAY,
                level = AppLog.Level.ERROR,
                message = "dial failed",
                fromPreviousSession = true,
            ),
        )
        val text = AppLog.formatEntriesAsText(entries)
        assertTrue(text.contains("sing-box"))
        assertTrue(text.contains("Xray"))
        assertTrue(text.contains("[PREV]"))
        assertFalse(text.lines().first().contains("[PREV]"))
    }
}
