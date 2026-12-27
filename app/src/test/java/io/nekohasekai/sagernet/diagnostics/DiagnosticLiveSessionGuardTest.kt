package io.nekohasekai.sagernet.diagnostics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiagnosticLiveSessionGuardTest {
    private class Journal : DiagnosticSessionJournal {
        var point: DiagnosticRestorePoint? = null
        var busy = false
        var corrupt = false
        var locked = false
        var acquisitions = 0
        override suspend fun <T> exclusive(block: suspend () -> T): T {
            acquisitions++
            if (busy || locked) throw DiagnosticSessionBusy()
            locked = true
            try { return block() } finally { locked = false }
        }
        override fun read(): DiagnosticRestorePoint? {
            check(locked)
            if (corrupt) error("private journal contents")
            return point
        }
        override fun write(point: DiagnosticRestorePoint) = error("Observations must not write a journal")
        override fun clear() = error("Observations must not clear a journal")
    }

    private val live = DiagnosticBuiltIns.liveScenarios().first { it.id == "vpn-https" }
    private val config = DiagnosticBuiltIns.scenarios().first()

    @Test fun pendingCorruptOrBusyJournalFailsClosed() = runBlocking {
        val journal = Journal()
        val guard = DiagnosticLiveSessionGuard(journal)
        for (kind in 0..2) {
            journal.point = if (kind == 0) DiagnosticRestorePoint(123, 123) else null
            journal.corrupt = kind == 1
            journal.busy = kind == 2
            val result = guard.run(live, true, { false }) { error("Live traffic must not execute") }.single()
            assertEquals(DiagnosticStatus.BLOCKED, result.status)
            assertFalse(result.trafficAttempted)
            assertFalse(result.message.contains("private journal contents"))
        }
        assertFalse(journal.locked)
    }

    @Test fun readOnlyLiveRunOwnsLockUntilCompletionAndNeverWrites() = runBlocking {
        val journal = Journal()
        val guard = DiagnosticLiveSessionGuard(journal)
        guard.run(live, true, { false }) {
            assertTrue(journal.locked)
            emptyList()
        }
        assertFalse(journal.locked)
        assertNull(journal.point)
        assertEquals(1, journal.acquisitions)
        assertTrue(runCatching { guard.run(live, true, { false }) { error("probe failed") } }.isFailure)
        assertFalse(journal.locked)
    }

    @Test fun nonLiveUnconfirmedAndAlreadyCancelledPlansDoNotTakeLock() = runBlocking {
        val journal = Journal().apply { busy = true }
        val guard = DiagnosticLiveSessionGuard(journal)
        guard.run(config, true, { false }) { emptyList() }
        assertEquals(DiagnosticStatus.BLOCKED, guard.run(live, false, { false }) { DiagnosticScenarioRunner.run(live) }.single().status)
        assertEquals(DiagnosticStatus.CANCELLED, guard.run(live, true, { true }) { DiagnosticScenarioRunner.run(live, shouldStop = { true }, allowLiveTraffic = true) }.single().status)
        assertEquals(0, journal.acquisitions)
    }
}
