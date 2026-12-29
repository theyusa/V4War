package io.nekohasekai.sagernet.appwidget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSpeedsTest {
    @Test
    fun onlyChangedRatesPassAfter900ms() {
        val speeds = WidgetSpeeds()
        assertTrue(speeds.due(0, 0, 0))
        speeds.record(0, 0, 0, "idle")
        assertFalse(speeds.due(899, 1, 0))
        assertTrue(speeds.due(900, 1, 0))
        speeds.record(900, 1, 0, "upload")
        assertFalse(speeds.due(3000, 1, 0))
        assertTrue(speeds.due(3001, 1, 1))
        assertTrue(speeds.due(3001, 0, 0))
    }

    @Test
    fun switchingProfileDiscardsOldSpeedImmediately() {
        val speeds = WidgetSpeeds()
        speeds.record(4000, 12, 34, "old")
        speeds.reset()
        assertNull(speeds.text)
        assertTrue(speeds.due(4001, 12, 34))
    }
}
