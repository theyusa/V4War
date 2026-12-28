package io.nekohasekai.sagernet.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkActionsTest {

    @Test
    fun encodeAndParseRoundTrip() {
        val rows = listOf(
            NetworkActions.Row(NetworkActions.CELLULAR, NetworkActions.PROFILE, 42L),
            NetworkActions.Row(NetworkActions.WIFI, NetworkActions.PAUSE),
            NetworkActions.Row(NetworkActions.keyOf("HomeWifi"), NetworkActions.PROFILE, 7L),
        )
        val encoded = NetworkActions.encode(rows)
        assertEquals(rows, NetworkActions.parse(encoded))
    }

    @Test
    fun switchesProfileOnMobileDataAndRestoresOwnOnWifi() {
        val rows = listOf(
            NetworkActions.Row(NetworkActions.CELLULAR, NetworkActions.PROFILE, 99L),
        )
        // User starts on Wi-Fi with profile 10
        val onWifi = NetworkActions.decide(
            rows = rows,
            memory = NetworkActions.Memory(),
            selected = 10L,
            network = NetworkActions.keyOf("Home"),
            start = NetworkActions.Start.HAND,
            canPause = true,
            exists = { it in setOf(10L, 99L) },
        )
        assertFalse(onWifi.pause)
        assertEquals(10L, onWifi.selected)

        // Switches to Mobile Data -> automatically switches to profile 99, remembers own = 10
        val onCell = NetworkActions.decide(
            rows = rows,
            memory = onWifi.memory,
            selected = onWifi.selected,
            network = NetworkActions.CELLULAR,
            start = NetworkActions.Start.RESTART,
            canPause = true,
            exists = { it in setOf(10L, 99L) },
        )
        assertFalse(onCell.pause)
        assertEquals(99L, onCell.selected)
        assertEquals(10L, onCell.memory.own)

        // Returns to Wi-Fi -> restores profile 10
        val backWifi = NetworkActions.decide(
            rows = rows,
            memory = onCell.memory,
            selected = onCell.selected,
            network = NetworkActions.keyOf("Home"),
            start = NetworkActions.Start.RESTART,
            canPause = true,
            exists = { it in setOf(10L, 99L) },
        )
        assertFalse(backWifi.pause)
        assertEquals(10L, backWifi.selected)
    }

    @Test
    fun pausesOnChosenWifiAndRespectsManualOverride() {
        val rows = listOf(
            NetworkActions.Row(NetworkActions.keyOf("TrustedOffice"), NetworkActions.PAUSE),
        )
        val autoPaused = NetworkActions.decide(
            rows = rows,
            memory = NetworkActions.Memory(),
            selected = 10L,
            network = NetworkActions.keyOf("TrustedOffice"),
            start = NetworkActions.Start.NETWORK,
            canPause = true,
            exists = { it == 10L },
        )
        assertTrue(autoPaused.pause)

        // User manually presses Start/Resume on that same Wi-Fi -> holds until network changes
        val manualStart = NetworkActions.decide(
            rows = rows,
            memory = autoPaused.memory,
            selected = 10L,
            network = NetworkActions.keyOf("TrustedOffice"),
            start = NetworkActions.Start.HAND,
            canPause = true,
            exists = { it == 10L },
        )
        assertFalse(manualStart.pause)
        assertEquals(NetworkActions.keyOf("TrustedOffice"), manualStart.memory.hold)
    }
}
