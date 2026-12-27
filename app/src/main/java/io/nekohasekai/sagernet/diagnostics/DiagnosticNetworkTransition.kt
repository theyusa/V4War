package io.nekohasekai.sagernet.diagnostics

/** Tracks sampled network identity only. No identifiers leave the process. */
internal class DiagnosticNetworkTransition<T : Any>(
    private val initial: T,
    startedAtMs: Long,
    private val settleMs: Long = 2_000,
) {
    init { require(settleMs > 0) }
    private var candidate: T? = initial
    private var stableSince = startedAtMs
    private var lastSample = startedAtMs
    var transitionSeen = false
        private set

    /** A loss followed by the same network qualifies; an unchanged network never qualifies. */
    fun sample(network: T?, nowMs: Long): Boolean {
        require(nowMs >= lastSample)
        lastSample = nowMs
        if (network != initial) transitionSeen = true
        if (network != candidate || network == null) {
            candidate = network
            stableSince = nowMs
        }
        return transitionSeen && network != null && nowMs - stableSince >= settleMs
    }
}
