package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.bg.IdleRecovery.Resume
import org.junit.Assert.assertEquals
import org.junit.Test

class IdleRecoveryTest {
    @Test fun screenOnWaitsForDozeExit() {
        val recovery = IdleRecovery<Any>()
        val box = Any()
        assertEquals(Resume.NONE, recovery.screenResume(box, 1_000, inDoze = true, paused = true, resetEnabled = true))
        recovery.recordDozeReset(box, 1_100)
        assertEquals(Resume.NONE, recovery.screenResume(box, 1_200, inDoze = false, paused = false, resetEnabled = true))
    }

    @Test fun newConnectionOrLaterWakeCanReset() {
        val recovery = IdleRecovery<Any>()
        val box = Any()
        recovery.recordDozeReset(box, 1_100)
        assertEquals(Resume.RESET, recovery.screenResume(Any(), 1_200, inDoze = false, paused = false, resetEnabled = true))
        assertEquals(Resume.RESET, recovery.screenResume(box, 4_000, inDoze = false, paused = false, resetEnabled = true))
    }

    @Test fun disabledResetStillWakesThePausedCore() {
        val recovery = IdleRecovery<Any>()
        assertEquals(Resume.WAKE, recovery.screenResume(Any(), 1_200, inDoze = false, paused = true, resetEnabled = false))
    }
}
