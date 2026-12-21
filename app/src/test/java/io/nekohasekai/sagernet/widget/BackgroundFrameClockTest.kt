package io.nekohasekai.sagernet.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundFrameClockTest {
    @Test
    fun redrawsThirtyTimesPerSecondWithoutSlowingMotion() {
        for (hz in listOf(60, 90, 120, 144)) {
            val clock = BackgroundFrameClock(1234L)
            val ticks = (0..hz).map { clock.advance(1234L + it * 1000L / hz) }
            assertEquals("Refresh rate $hz", 30, ticks.count { it > 0f })
            assertEquals(1f, ticks.sum(), 0.00001f)
        }
    }

    @Test
    fun skipsMissedFramesAndLimitsJumpsAfterStalls() {
        val clock = BackgroundFrameClock(0L)
        assertEquals(0.1f, clock.advance(1000L), 0f)
        assertEquals(0f, clock.advance(1016L), 0f)
        assertEquals(0.033f, clock.advance(1033L), 0f)
    }
}
