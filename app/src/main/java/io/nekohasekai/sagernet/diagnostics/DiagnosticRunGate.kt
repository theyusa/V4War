package io.nekohasekai.sagernet.diagnostics

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Owns one isolated scenario, not the real VPN service. Stale cancellation cannot affect a newer run. */
class DiagnosticRunGate {
    class Run internal constructor(val token: String) {
        private val stopped = AtomicBoolean(false)
        fun requestStop() { stopped.set(true) }
        fun shouldStop(): Boolean = stopped.get()
    }

    private val active = AtomicReference<Run?>(null)

    fun acquire(token: String): Run? {
        require(token.matches(Regex("[a-f0-9-]{36}"))) { "Invalid run ID" }
        val run = Run(token)
        return if (active.compareAndSet(null, run)) run else null
    }

    fun cancel(token: String): Boolean {
        val run = active.get()?.takeIf { it.token == token } ?: return false
        run.requestStop()
        return true
    }

    fun release(run: Run) {
        check(active.compareAndSet(run, null)) { "Diagnostic ownership lost" }
    }
}
