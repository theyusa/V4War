package io.nekohasekai.sagernet.utils

import android.os.VibrationEffect
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticHelperTest {
    @Test
    fun commonActionsStayLighterThanHeadingsAndNavigation() {
        val order = listOf(HapticKind.SELECTION, HapticKind.TAP, HapticKind.HEADER,
            HapticKind.NAVIGATION, HapticKind.HEAVY)
        for (strength in 1..3) {
            assertTrue(order.map { it.pulse(strength) }.zipWithNext().all { (a, b) ->
                a.first < b.first && a.second < b.second
            })
        }
    }

    @Test
    fun switchOffIsShorterAndLighterThanSwitchOnAtEveryStrength() {
        for (strength in 1..3) {
            val on = HapticHelper.switchKind(true).pulse(strength)
            val off = HapticHelper.switchKind(false).pulse(strength)
            assertTrue(off.first < on.first && off.second < on.second)
            assertTrue(HapticKind.HEAVY.pulse(strength).first > on.first)
            assertTrue(HapticKind.SELECTION.pulse(strength).first < HapticKind.TAP.pulse(strength).first)
        }
    }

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

    @Test
    fun predefinedEffectsDifferentiateActionsAndStrengthLevels() {
        assertEquals(VibrationEffect.EFFECT_TICK, HapticHelper.predefinedEffectId(HapticKind.SELECTION, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_TICK, HapticHelper.predefinedEffectId(HapticKind.TOGGLE_OFF, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_CLICK, HapticHelper.predefinedEffectId(HapticKind.TOGGLE, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_CLICK, HapticHelper.predefinedEffectId(HapticKind.HEADER, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_HEAVY_CLICK, HapticHelper.predefinedEffectId(HapticKind.NAVIGATION, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_HEAVY_CLICK, HapticHelper.predefinedEffectId(HapticKind.HEAVY, HapticHelper.STRENGTH_MEDIUM))
        assertEquals(VibrationEffect.EFFECT_DOUBLE_CLICK, HapticHelper.predefinedEffectId(HapticKind.CONFIRM, HapticHelper.STRENGTH_MEDIUM))

        assertEquals(VibrationEffect.EFFECT_CLICK, HapticHelper.predefinedEffectId(HapticKind.NAVIGATION, HapticHelper.STRENGTH_LIGHT))
        assertEquals(VibrationEffect.EFFECT_HEAVY_CLICK, HapticHelper.predefinedEffectId(HapticKind.TOGGLE, HapticHelper.STRENGTH_STRONG))
        assertEquals(VibrationEffect.EFFECT_CLICK, HapticHelper.predefinedEffectId(HapticKind.SELECTION, HapticHelper.STRENGTH_STRONG))
    }
}
