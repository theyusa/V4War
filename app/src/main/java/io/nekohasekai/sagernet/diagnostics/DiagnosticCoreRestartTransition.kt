package io.nekohasekai.sagernet.diagnostics

/** A transient network loss is not a restart. Require a distinct core object and stable verified context. */
internal class DiagnosticCoreRestartTransition<C : Any, N : Any>(private val initial: C, startedAtMs: Long, private val settleMs: Long = 2_000) {
    private var candidate: C? = null
    private var candidateContext: N? = null
    private var since = startedAtMs
    private var last = startedAtMs
    var restartSeen = false
        private set
    init { require(settleMs > 0) }

    fun sample(core: C?, context: N?, nowMs: Long): Boolean {
        require(nowMs >= last)
        last = nowMs
        if (core == null || context == null || core === initial) {
            candidate = null
            candidateContext = null
            since = nowMs
            return false
        }
        restartSeen = true
        if (candidate !== core || candidateContext != context) {
            candidate = core
            candidateContext = context
            since = nowMs
        }
        return nowMs - since >= settleMs
    }
}
