package io.nekohasekai.sagernet.utils

import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticHelperTest {
    @Test
    fun strengthsIncreaseAndOutOfRangeSettingsUseNearestLevel() {
        for (kind in HapticKind.entries) {
            val pulses = (1..3).map { kind.pulse(it) }
            assertEquals(pulses.first(), kind.pulse(Int.MIN_VALUE))
            assertEquals(pulses.last(), kind.pulse(Int.MAX_VALUE))
            assertTrue(pulses.all { (duration, amplitude) -> duration > 0 && amplitude in 1..255 })
            assertTrue(pulses.zipWithNext().all { (a, b) -> a.first < b.first && a.second < b.second })
        }
    }
}
