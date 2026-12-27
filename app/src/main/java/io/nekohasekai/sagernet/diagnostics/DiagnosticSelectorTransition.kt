package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus

/** Private identity snapshot. IDs, member names and switch reasons never enter a diagnostic report. */
internal data class DiagnosticSelectorSample(
    val selector: Long,
    val members: Set<Long>,
    val selected: Long,
    val pinned: Long,
    val switchedAt: Long,
) {
    companion object {
        fun from(status: AutoSelectorStatus): DiagnosticSelectorSample? {
            if (status.phase != AutoSelectorStatus.PHASE_RUNNING || status.corePhase != "ready" || status.suspended || status.balance || status.selectorId <= 0) return null
            val ids = status.members.map { it.id }.toSet()
            if (ids.size !in 2..status.membersTotal || ids.size != status.membersTotal || ids.size != status.members.size || ids.any { it <= 0 } || status.selectedId !in ids || status.lastSwitchMs < 0 || (status.pinnedId != -1L && status.pinnedId !in ids)) return null
            return DiagnosticSelectorSample(status.selectorId, ids, status.selectedId, status.pinnedId, status.lastSwitchMs)
        }
    }
}

/** Requires a new selection and switch timestamp, then an uninterrupted stable observation window. */
internal class DiagnosticSelectorTransition(private val baseline: DiagnosticSelectorSample, startedAtMs: Long, private val settleMs: Long = 2_000) {
    enum class Verdict { WAIT, CHANGED_CONTEXT, SETTLED }
    private var candidate: DiagnosticSelectorSample? = null
    private var since = startedAtMs
    private var last = startedAtMs
    var transitionSeen = false
        private set
    init { require(settleMs > 0) }

    fun sample(current: DiagnosticSelectorSample?, nowMs: Long): Verdict {
        require(nowMs >= last)
        last = nowMs
        if (current != null && (current.selector != baseline.selector || current.members != baseline.members || current.switchedAt < baseline.switchedAt)) return Verdict.CHANGED_CONTEXT
        if (current == null || current.selected == baseline.selected || current.switchedAt == baseline.switchedAt) {
            candidate = null
            since = nowMs
            return Verdict.WAIT
        }
        transitionSeen = true
        if (candidate != current) {
            candidate = current
            since = nowMs
        }
        return if (nowMs - since >= settleMs) Verdict.SETTLED else Verdict.WAIT
    }
}
