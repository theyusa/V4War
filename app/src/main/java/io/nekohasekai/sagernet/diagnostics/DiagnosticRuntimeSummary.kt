package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus

/** Only aggregate counters enter reports. Never include member names, tags, errors or history markers. */
internal object DiagnosticRuntimeSummary {
    const val DEFAULT_MIN_DURATION_MS = 30_000L
    const val QUIESCENCE_MIN_DURATION_MS = 300_000L
    private fun unknown(reason: String) = DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, reason)

    fun selector(state: AutoSelectorStatus, nowMs: Long = System.currentTimeMillis()): DiagnosticProbeResult {
        if (state.phase == AutoSelectorStatus.PHASE_MEASURING) return unknown("Smart Connect is measuring candidates")
        if (state.phase != AutoSelectorStatus.PHASE_RUNNING) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a running Smart Connect profile")
        if (state.suspended) return unknown("Smart Connect is suspended")
        if (state.corePhase == "sample_unavailable") return unknown("Smart Connect recent sample unavailable")
        if (state.corePhase != "ready") {
            val phase = state.corePhase.takeIf { it in setOf("starting", "probing", "idle", "suspended") } ?: "unknown"
            return unknown("Smart Connect core phase=$phase, probed=${state.membersProbed}/${state.membersTotal}, in_flight=${state.probesInFlight}")
        }
        val total = state.membersTotal
        if (total <= 0 || state.members.size != total || state.members.any { it.id <= 0 } || state.members.distinctBy { it.id }.size != total ||
            state.membersProbed !in 1..total || state.membersAlive !in 0..state.membersProbed || state.membersQualified !in 0..state.membersAlive ||
            listOf(state.membersCooldown, state.membersSuspect).any { it !in 0..total }) {
            return unknown("Incomplete selector member data")
        }
        val selected = state.members.singleOrNull { it.id == state.selectedId }
        val udpCandidate = state.members.singleOrNull { it.selectedUdp }
        val udpSelection = when {
            state.pinnedId > 0 -> "manual"
            selected == null || udpCandidate == null -> "unavailable"
            selected.id == udpCandidate.id -> "same_member"
            else -> "different_member"
        }
        val details = "members=$total, probed=${state.membersProbed}, alive=${state.membersAlive}, qualified=${state.membersQualified}, unmeasured=${total - state.membersProbed}, in_flight=${state.probesInFlight}, cooldown=${state.membersCooldown}, suspect=${state.membersSuspect}, balance=${state.balance}, pinned=${state.pinnedId > 0}, upstream=${state.upstream}, udp_candidate=$udpSelection"
        if (state.exhaustedSinceMs > 0 || state.membersAlive == 0) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Selector pool unavailable, $details")
        if (selected == null || !selected.selected || state.members.count { it.selected } != 1) return unknown("No unambiguous active selector member, $details")
        if (state.pinnedId > 0 && state.pinnedId != selected.id) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Active member differs from pin, $details")
        if (!selected.isUsable || selected.hasProblem || !selected.qualified || state.membersQualified == 0) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Active member needs attention, $details")
        val intervalMs = (state.nextRoundMs - state.lastRoundMs).coerceIn(0L, 3_600_000L)
        val maxAgeMs = maxOf(30_000L, intervalMs + 30_000L)
        val ageMs = nowMs - selected.lastOkMs
        if (selected.averageMs <= 0 || selected.lastOkMs <= 0 || ageMs !in 0L..maxAgeMs) {
            return unknown("Active Smart Connect member has no recent successful measurement, $details")
        }
        return DiagnosticProbeResult(DiagnosticStatus.PASS, "Active member has recent Smart Connect URL health evidence, age_ms=$ageMs, $details")
    }

    fun history(
        batch: LiveStatsBatch,
        nowMs: Long,
        startedAtMs: Long = 0L,
        minDurationMs: Long = DEFAULT_MIN_DURATION_MS,
    ): DiagnosticProbeResult {
        val times = batch.times
        if (times.isEmpty() || times.size > 600 || batch.values.size != times.size * LiveStatsBatch.FIELDS || nowMs - times.last() !in 0L..5_000L) return unknown("Recent performance samples unavailable")
        if (startedAtMs > 0L && batch.markerTimes.any { it > startedAtMs }) return unknown("Core changed during resource observation")
        val requiredMs = minDurationMs.coerceIn(DEFAULT_MIN_DURATION_MS, QUIESCENCE_MIN_DURATION_MS)
        val windowMs = if (requiredMs > DEFAULT_MIN_DURATION_MS) requiredMs + 5_000L else maxOf(300_000L, requiredMs)
        val boundary = maxOf(nowMs - windowMs, batch.markerTimes.maxOrNull() ?: 0L, startedAtMs)
        var first = times.lastIndex
        while (first > 0 && times[first - 1] > boundary && times[first] - times[first - 1] in 1L..2_500L) first--
        val duration = times.last() - times[first]
        if (duration < requiredMs) {
            val requiredSec = requiredMs / 1000L
            return unknown(if (startedAtMs > 0L) "Requires $requiredSec seconds of continuous samples collected after the test started"
                else "Requires $requiredSec seconds of continuous samples since the last service change")
        }
        fun value(i: Int, field: Int) = batch.values[i * LiveStatsBatch.FIELDS + field].toDouble()
        var cpu = 0.0
        var bytes = 0.0
        var peak = 0.0
        for (i in first..times.lastIndex) {
            val memory = value(i, LiveStatsBatch.MEMORY)
            if (!memory.isFinite() || memory <= 0) return unknown("Core memory measurement unavailable")
            peak = maxOf(peak, memory)
            if (i == first) continue
            val elapsed = times[i] - times[i - 1]
            val load = value(i, LiveStatsBatch.CPU)
            if (!load.isFinite() || load < 0) return unknown("CPU measurement unavailable")
            cpu += load * elapsed
            for (field in LiveStatsBatch.PROXY_DOWN..LiveStatsBatch.DIRECT_UP) {
                val rate = value(i, field)
                if (!rate.isFinite() || rate < 0) return unknown("Traffic measurement unavailable")
                bytes += rate * elapsed / 1000.0
            }
        }
        val delta = value(times.lastIndex, LiveStatsBatch.MEMORY) - value(first, LiveStatsBatch.MEMORY)
        val summary = java.lang.String.format(java.util.Locale.ROOT, "Observed %d s, mean CPU %.1f%%, peak memory %.1f MiB, change %+.1f MiB, combined traffic %.1f KiB/s (passive sample)", duration / 1000, cpu / duration, peak / 1048576, delta / 1048576, bytes * 1000 / duration / 1024)
        return DiagnosticProbeResult(DiagnosticStatus.PASS, summary)
    }
}
