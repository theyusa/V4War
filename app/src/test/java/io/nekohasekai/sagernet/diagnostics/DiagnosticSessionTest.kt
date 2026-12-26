package io.nekohasekai.sagernet.diagnostics

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class DiagnosticSessionTest {
    private val original = DiagnosticRestorePoint(12, 12)
    private val temporary = DiagnosticRestorePoint(99, 99)

    private class Journal : DiagnosticSessionJournal {
        val lock = Mutex()
        var pending: DiagnosticRestorePoint? = null
        var failWrite = false
        var failClear = false
        override suspend fun <T> exclusive(block: suspend () -> T): T {
            if (!lock.tryLock()) throw DiagnosticSessionBusy()
            try { return block() } finally { lock.unlock() }
        }
        override fun read() = pending
        override fun write(point: DiagnosticRestorePoint) {
            check(!failWrite)
            check(pending == null)
            pending = point
        }
        override fun clear() { check(!failClear); pending = null }
    }

    private class Runtime(var state: DiagnosticRestorePoint) : DiagnosticSessionRuntime {
        var ignoreRestore = false
        var hangRestore = false
        var restores = 0
        override suspend fun capture() = state
        override suspend fun restore(point: DiagnosticRestorePoint) {
            if (hangRestore) awaitCancellation()
            delay(1)
            restores++
            if (!ignoreRestore) state = point
        }
    }

    @Test fun successAndFailureBothRestore() = runBlocking {
        val journal = Journal()
        val runtime = Runtime(original)
        val session = DiagnosticSession(journal, runtime)
        assertEquals(42, session.run(true) {
            assertEquals(original, journal.pending)
            runtime.state = temporary
            42
        })
        assertEquals(original, runtime.state)
        assertNull(journal.pending)
        val failure = runCatching { session.run(true) { runtime.state = temporary; error("probe failed") } }.exceptionOrNull()
        assertEquals("probe failed", failure?.message)
        assertEquals(original, runtime.state)
        assertNull(journal.pending)
    }

    @Test fun cancellationRestoresAndConcurrentRunIsRejected() = runBlocking {
        val journal = Journal()
        val runtime = Runtime(original)
        val session = DiagnosticSession(journal, runtime)
        val entered = CompletableDeferred<Unit>()
        val job = launch { session.run(true) { runtime.state = temporary; entered.complete(Unit); awaitCancellation() } }
        entered.await()
        assertTrue(runCatching { DiagnosticSession(journal, runtime).run(true) { error("must not execute") } }.exceptionOrNull() is DiagnosticSessionBusy)
        assertTrue(runCatching { session.recover(true) }.exceptionOrNull() is DiagnosticSessionBusy)
        job.cancelAndJoin()
        assertEquals(original, runtime.state)
        assertNull(journal.pending)
        assertEquals(1, runtime.restores)
    }

    @Test fun failedRestoreRetainsJournalUntilVerifiedRecovery() = runBlocking {
        val journal = Journal()
        val runtime = Runtime(original).apply { ignoreRestore = true }
        val session = DiagnosticSession(journal, runtime)
        val failure = runCatching { session.run(true) { runtime.state = temporary; error("probe failed") } }.exceptionOrNull()
        assertTrue(failure is DiagnosticRestoreFailed)
        assertEquals("probe failed", failure?.suppressed?.single()?.message)
        assertEquals(original, journal.pending)
        assertTrue(runCatching { session.run(true) { error("must not execute") } }.exceptionOrNull() is DiagnosticRecoveryRequired)
        runtime.ignoreRestore = false
        assertTrue(DiagnosticSession(journal, runtime).recover(true))
        assertEquals(original, runtime.state)
        assertNull(journal.pending)
        assertFalse(session.recover(true))
    }

    @Test fun consentAndJournalAreRequiredBeforeMutation() = runBlocking {
        val journal = Journal()
        val runtime = Runtime(original)
        val session = DiagnosticSession(journal, runtime)
        var entered = false
        assertTrue(runCatching { session.run(false) { entered = true } }.isFailure)
        journal.failWrite = true
        assertTrue(runCatching { session.run(true) { entered = true } }.isFailure)
        assertFalse(entered)
        assertEquals(original, runtime.state)
        assertEquals(0, runtime.restores)
    }

    @Test fun interruptedSessionCanRecoverStoppedStateAndRetryClear() = runBlocking {
        val stopped = DiagnosticRestorePoint(12, null)
        val journal = Journal().apply { pending = stopped; failClear = true }
        val runtime = Runtime(temporary)
        val session = DiagnosticSession(journal, runtime)
        assertTrue(runCatching { session.recover(false) }.isFailure)
        assertEquals(temporary, runtime.state)
        assertTrue(runCatching { session.recover(true) }.isFailure)
        assertEquals(stopped, runtime.state)
        assertEquals(stopped, journal.pending)
        journal.failClear = false
        assertTrue(session.recover(true))
        assertNull(journal.pending)
    }

    @Test fun restoreTimeoutRetainsRecoveryPoint() = runBlocking {
        val journal = Journal()
        val runtime = Runtime(original).apply { hangRestore = true }
        val session = DiagnosticSession(journal, runtime, restoreTimeoutMillis = 20)
        assertTrue(runCatching { session.run(true) { runtime.state = temporary } }.exceptionOrNull() is DiagnosticRestoreFailed)
        assertEquals(original, journal.pending)
        runtime.hangRestore = false
        assertTrue(DiagnosticSession(journal, runtime).recover(true))
        assertEquals(original, runtime.state)
        assertNull(journal.pending)
    }
}
