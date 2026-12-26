package io.nekohasekai.sagernet.diagnostics

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Only temporary service ownership is supported here. Settings remain immutable overlays. */
data class DiagnosticRestorePoint(val selectedProfileId: Long, val runningProfileId: Long?) {
    init {
        require(selectedProfileId >= 0)
        require(runningProfileId == null || runningProfileId > 0)
    }
}

/** Implementations must serialize ownership across all callers, including recovery. */
interface DiagnosticSessionJournal {
    suspend fun <T> exclusive(block: suspend () -> T): T
    fun read(): DiagnosticRestorePoint?
    fun write(point: DiagnosticRestorePoint)
    fun clear()
}

/** The real Android adapter must reject transitional/foreign/lockdown VPN states before capture.
 * Restoration must be idempotent and await confirmed service state, not merely dispatch an intent.
 */
interface DiagnosticSessionRuntime {
    suspend fun capture(): DiagnosticRestorePoint
    suspend fun restore(point: DiagnosticRestorePoint)
}

class DiagnosticRecoveryRequired : IllegalStateException("An unfinished diagnostic session requires recovery")
class DiagnosticSessionBusy : IllegalStateException("Another diagnostic session owns the service")
class DiagnosticRestoreFailed : IllegalStateException("Diagnostic restoration could not be verified")

/** Journal before executing any operation. Retain it on failed cleanup, including after cancellation.
 * No Android service or setting is changed until a production runtime adapter is explicitly connected.
 */
class DiagnosticSession(
    private val journal: DiagnosticSessionJournal,
    private val runtime: DiagnosticSessionRuntime,
    private val restoreTimeoutMillis: Long = 60_000,
) {
    init { require(restoreTimeoutMillis > 0) }
    suspend fun <T> run(confirmed: Boolean, block: suspend () -> T): T = journal.exclusive {
        require(confirmed) { "Diagnostic session requires explicit consent" }
        if (journal.read() != null) throw DiagnosticRecoveryRequired()
        val point = runtime.capture()
        journal.write(point)
        var primary: Throwable? = null
        try {
            block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                restoreAndClear(point)
            } catch (cleanup: Throwable) {
                primary?.takeUnless { it === cleanup }?.let { cleanup.addSuppressed(it) }
                throw cleanup
            }
        }
    }

    /** Call from a consented recovery entry point before starting another live scenario. */
    suspend fun recover(confirmed: Boolean): Boolean = journal.exclusive {
        require(confirmed) { "Diagnostic recovery requires explicit consent" }
        val point = journal.read() ?: return@exclusive false
        restoreAndClear(point)
        true
    }

    private suspend fun restoreAndClear(point: DiagnosticRestorePoint) = withContext(NonCancellable) {
        val verified = withTimeoutOrNull(restoreTimeoutMillis) {
            runtime.restore(point)
            runtime.capture() == point
        }
        if (verified != true) throw DiagnosticRestoreFailed()
        journal.clear()
    }
}
