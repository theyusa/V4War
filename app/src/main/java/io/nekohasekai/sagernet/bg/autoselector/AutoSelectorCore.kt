package io.nekohasekai.sagernet.bg.autoselector

import io.nekohasekai.sagernet.outbound.config.AutoSelectorBuild
import io.v4war.mobile.Instance
import io.v4war.mobile.AutoSelectorStatus as CoreStatus

/**
 * The running core's hybrid auto-selector ([groupTag] outer `selector` + [urlTestTag] inner `urltest`) backed by
 * `core/mobile/autoselector.go` and `core/mobile/command.go`. Every call blocks: run it off the main thread.
 */
class AutoSelectorCore(val box: Instance, private val groupTag: String) {

    private val urlTestTag: String = AutoSelectorBuild.urlTestTag(groupTag)

    /** The group's state now, null when the core does not run it. */
    fun sample(): Sample? {
        val statuses = box.queryAutoSelectors() ?: return null
        var matched: CoreStatus? = null
        while (statuses.hasNext()) {
            val status = statuses.next() ?: continue
            if (status.tag == urlTestTag) {
                matched = status
                break
            }
            if (status.tag == groupTag && matched == null) {
                matched = status
            }
        }
        val status = matched ?: return null
        val selectorChoice = currentSelectorChoice()
        val pinnedTag = if (selectorChoice.isNotEmpty() && selectorChoice != urlTestTag) selectorChoice else ""
        return status.toSample(pinnedTag)
    }

    /** Pins [memberTag], "" hands the group back to automatic selection (`urltest`); throws the core's error. */
    fun select(memberTag: String) = box.selectOutbound(groupTag, memberTag.ifEmpty { urlTestTag })

    /** Re-probes every member now, in the background; throws the core's error. */
    fun recheck() = box.autoSelectorAction(urlTestTag, "recheck", "")

    private fun currentSelectorChoice(): String {
        val groups = box.groups() ?: return ""
        while (groups.hasNext()) {
            val group = groups.next() ?: continue
            if (group.tag == groupTag) return group.selected.orEmpty()
        }
        return ""
    }

    /** One status read in member tags; the runtime maps the tags to profiles. */
    class Sample(
        /** starting | probing | ready | suspended. */
        val phase: String,
        val selectedTag: String,
        /** "" = automatic; differs from [selectedTag] while the pinned member is not healthy. */
        val pinnedTag: String,
        val lastSwitchMs: Long,
        val lastSwitchReason: String,
        val suspended: Boolean,
        val membersProbed: Int,
        val membersAlive: Int,
        val membersQualified: Int,
        val membersCooldown: Int,
        val probesInFlight: Int,
        val roundsCompleted: Int,
        val lastRoundMs: Long,
        val nextRoundMs: Long,
        val balance: Boolean,
        /** latency | priority. */
        val strategy: String,
        /** Priority strategy: what a recovered higher-tier member must pass before the group moves back up to it. */
        val failbackChecks: Int,
        val failbackDelayMs: Long,
        /** Passive scoring is on; [sitesRemembered] counts sites holding a member that answered them. */
        val passive: Boolean,
        val sitesRemembered: Int,
        /** In rank order, by tag (id and name unset). */
        val members: List<AutoSelectorStatus.Member>,
    )

    private fun CoreStatus.toSample(pinnedOverride: String): Sample {
        val effectivePinned = pinnedOverride.ifEmpty { pinned }
        val effectiveSelected = effectivePinned.ifEmpty { selected }
        val iterator = members()
        val list = ArrayList<AutoSelectorStatus.Member>(iterator.len())
        while (iterator.hasNext()) {
            val member = iterator.next() ?: continue
            list.add(
                AutoSelectorStatus.Member(
                    id = -1,
                    tag = member.tag,
                    selected = member.tag == effectiveSelected,
                    selectedUdp = member.selectedUDP,
                    state = normalizeMemberState(member.state),
                    rank = member.rank,
                    qualified = member.qualified,
                    active = member.active,
                    averageMs = member.averageMs,
                    deviationMs = member.deviationMs,
                    minMs = member.minMs,
                    maxMs = member.maxMs,
                    samples = member.samples,
                    failures = member.failures,
                    probes = member.probes,
                    dialTotal = member.dialTotal,
                    dialFail = member.dialFail,
                    lastOkMs = member.lastOkMs,
                    lastProbeMs = member.lastProbeMs,
                    cooldownUntilMs = member.cooldownUntilMs,
                    lastError = member.lastError,
                    priority = member.priority,
                    streak = member.streak,
                    lastFailureMs = member.lastFailureMs,
                    firstByteMs = member.firstByteMs,
                    passiveAnswered = member.passiveAnswered,
                    passiveFailed = member.passiveFailed,
                    recentAnswered = member.recentAnswered,
                    recentFailed = member.recentFailed,
                    suspectUntilMs = member.suspectUntilMs,
                )
            )
        }
        return Sample(
            phase = normalizePhase(phase, membersProbed, probesInFlight, lastRoundMs, suspended),
            selectedTag = effectiveSelected,
            pinnedTag = effectivePinned,
            lastSwitchMs = lastSwitchMs,
            lastSwitchReason = lastSwitchReason,
            suspended = suspended,
            membersProbed = membersProbed,
            membersAlive = membersAlive,
            membersQualified = membersQualified,
            membersCooldown = membersCooldown,
            probesInFlight = probesInFlight,
            roundsCompleted = roundsCompleted,
            lastRoundMs = lastRoundMs,
            nextRoundMs = nextRoundMs,
            balance = balance,
            strategy = strategy,
            failbackChecks = failbackChecks,
            failbackDelayMs = failbackDelayMs,
            passive = passive,
            sitesRemembered = sitesRemembered,
            members = list,
        )
    }

    companion object {
        /** The URLTest gomobile bridge uses idle/alive; the Android selector view uses ready/ok. */
        internal fun normalizePhase(phase: String, probed: Int, inFlight: Int, lastRoundMs: Long, suspended: Boolean): String = when {
            suspended -> "suspended"
            phase == "idle" && inFlight > 0 -> "probing"
            phase == "idle" && probed > 0 && lastRoundMs > 0 -> "ready"
            phase == "idle" -> "starting"
            else -> phase
        }

        internal fun normalizeMemberState(state: String): String = when (state) {
            "alive" -> AutoSelectorStatus.STATE_OK
            else -> state
        }
    }
}
