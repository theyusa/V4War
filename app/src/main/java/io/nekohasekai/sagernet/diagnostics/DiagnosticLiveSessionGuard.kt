package io.nekohasekai.sagernet.diagnostics

/** Read-only live plans must not overlap a future temporary-service session or pending recovery.
 * They never create a restore point: a normal user-operated VPN change is not diagnostic-owned state.
 */
internal class DiagnosticLiveSessionGuard(private val journal: DiagnosticSessionJournal) {
    suspend fun run(scenario: DiagnosticScenario, confirmed: Boolean, shouldStop: () -> Boolean, execute: () -> List<DiagnosticStepResult>): List<DiagnosticStepResult> {
        if (!scenario.requiresLiveTraffic || !confirmed || shouldStop()) return execute()
        fun blocked(reason: String) = scenario.steps.mapIndexed { index, step ->
            DiagnosticStepResult(index, DiagnosticStatus.BLOCKED, step.evidence, reason, assertion = step.isAssertion)
        }
        var entered = false
        return try {
            journal.exclusive {
                val pending = try { journal.read() } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    return@exclusive blocked("Diagnostic recovery journal is unreadable; live testing is blocked")
                }
                if (pending != null) return@exclusive blocked("An unfinished diagnostic session requires recovery; live testing is blocked")
                entered = true
                execute()
            }
        } catch (e: Exception) {
            if (entered || e is kotlinx.coroutines.CancellationException) throw e
            blocked(if (e is DiagnosticSessionBusy) "Another diagnostic session owns the live-test lock" else "Diagnostic session lock is unavailable")
        }
    }
}
