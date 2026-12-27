package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus

/** Only aggregate counters enter reports. Never include member names, tags, errors or history markers. */
internal object DiagnosticRuntimeSummary {
    private fun unknown(reason: String) = DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, reason)

    fun selector(state: AutoSelectorStatus): DiagnosticProbeResult {
        if (state.phase == AutoSelectorStatus.PHASE_MEASURING) return unknown("Smart Connect is measuring candidates")
        if (state.phase != AutoSelectorStatus.PHASE_RUNNING) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a running Smart Connect profile")
        if (state.suspended) return unknown("Smart Connect is suspended")
        if (state.corePhase == "sample_unavailable") return unknown("Smart Connect recent sample unavailable")
        if (state.corePhase != "ready") return unknown("Smart Connect core is starting or probing")
        val total = state.membersTotal
        if (total <= 0 || state.members.size != total || state.members.any { it.id <= 0 } || state.members.distinctBy { it.id }.size != total ||
            listOf(state.membersAlive, state.membersQualified, state.membersCooldown, state.membersSuspect).any { it !in 0..total }) {
            return unknown("Incomplete selector member data")
        }
        val selected = state.members.singleOrNull { it.id == state.selectedId }
        val details = "members=$total, alive=${state.membersAlive}, qualified=${state.membersQualified}, cooldown=${state.membersCooldown}, suspect=${state.membersSuspect}, balance=${state.balance}, upstream=${state.upstream}"
        if (state.exhaustedSinceMs > 0 || state.membersAlive == 0) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Selector pool unavailable, $details")
        if (selected == null || !selected.selected || state.members.count { it.selected } != 1) return unknown("No unambiguous active selector member, $details")
        if (state.pinnedId > 0 && state.pinnedId != selected.id) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Active member differs from pin, $details")
        if (!selected.isUsable || selected.hasProblem || !selected.qualified || state.membersQualified == 0) return DiagnosticProbeResult(DiagnosticStatus.WARN, "Active member needs attention, $details")
        return DiagnosticProbeResult(DiagnosticStatus.PASS, "Active member is healthy in the latest Smart Connect health sample (not protocol capability evidence), $details")
    }

    fun history(batch: LiveStatsBatch, nowMs: Long): DiagnosticProbeResult {
        val times = batch.times
        if (times.isEmpty() || times.size > 600 || batch.values.size != times.size * LiveStatsBatch.FIELDS || nowMs - times.last() !in 0L..5_000L) return unknown("Recent performance samples unavailable")
        val boundary = maxOf(nowMs - 300_000L, batch.markerTimes.maxOrNull() ?: 0L)
        var first = times.lastIndex
        while (first > 0 && times[first - 1] > boundary && times[first] - times[first - 1] in 1L..2_500L) first--
        val duration = times.last() - times[first]
        if (duration < 30_000L) return unknown("Requires 30 seconds of continuous samples since the last service change")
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
