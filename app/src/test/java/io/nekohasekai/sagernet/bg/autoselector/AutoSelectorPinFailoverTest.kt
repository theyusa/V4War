package io.nekohasekai.sagernet.bg.autoselector

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSelectorPinFailoverTest {

    private fun member(tag: String, state: String, ms: Int = 50) = AutoSelectorStatus.Member(
        id = 1L,
        tag = tag,
        state = state,
        averageMs = ms,
    )

    @Test
    fun failoversToAutoWhenPreferredMemberIsDeadOrInCooldownAndBackupExists() {
        val dead = listOf(
            member("a", AutoSelectorStatus.STATE_DEAD, ms = 0),
            member("b", AutoSelectorStatus.STATE_OK, ms = 80),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.FAILOVER_TO_AUTO,
            AutoSelectorRuntime.evaluatePinTransition("a", "a", failoverActive = false, members = dead),
        )

        val cooldown = listOf(
            member("a", AutoSelectorStatus.STATE_COOLDOWN, ms = 0),
            member("b", AutoSelectorStatus.STATE_OK, ms = 80),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.FAILOVER_TO_AUTO,
            AutoSelectorRuntime.evaluatePinTransition("a", "a", failoverActive = false, members = cooldown),
        )
    }

    @Test
    fun doesNotFailoverWhenNoOtherUsableMemberExists() {
        val onlyDead = listOf(
            member("a", AutoSelectorStatus.STATE_DEAD, ms = 0),
            member("b", AutoSelectorStatus.STATE_DEAD, ms = 0),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.NONE,
            AutoSelectorRuntime.evaluatePinTransition("a", "a", failoverActive = false, members = onlyDead),
        )
    }

    @Test
    fun failsBackWhenPreferredMemberRecoversWithPositiveLatency() {
        val recovered = listOf(
            member("a", AutoSelectorStatus.STATE_OK, ms = 42),
            member("b", AutoSelectorStatus.STATE_OK, ms = 80),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.FAILBACK_TO_PIN,
            AutoSelectorRuntime.evaluatePinTransition("a", "", failoverActive = true, members = recovered),
        )
    }

    @Test
    fun staysPutWhenPreferredMemberIsHealthyAndPinned() {
        val healthy = listOf(
            member("a", AutoSelectorStatus.STATE_OK, ms = 42),
            member("b", AutoSelectorStatus.STATE_OK, ms = 30),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.NONE,
            AutoSelectorRuntime.evaluatePinTransition("a", "a", failoverActive = false, members = healthy),
        )
        assertEquals(
            AutoSelectorRuntime.PinTransition.NONE,
            AutoSelectorRuntime.evaluatePinTransition("", "", failoverActive = false, members = healthy),
        )
    }
}
