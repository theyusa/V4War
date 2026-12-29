package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.database.ProxyEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow

/** Share the list's selection, including optimistic taps. A running service may still be switching. */
object AutoSelectorStatusLine {
    internal fun targetFor(selectors: List<ProxyEntity>, selectedId: Long, groupId: Long): ProxyEntity? =
        selectors.firstOrNull { it.id == selectedId }
            ?: selectors.firstOrNull { it.groupId == groupId }
            ?: selectors.firstOrNull()

    suspend fun follow(fragment: ConfigurationFragment, group: StateFlow<Long>, selection: StateFlow<Long>) {
        group.collectLatest { groupId ->
            val snapshots = flow {
                while (true) {
                    emit(SmartConnectHelper.loadSnapshot(groupId))
                    delay(30_000L)
                }
            }
            combine(snapshots, selection, AutoSelectorClient.status) { snapshot, selectedId, status ->
                Triple(snapshot, selectedId, status)
            }.collect { (snapshot, selectedId, status) ->
                if (selectedId != selection.value || groupId != group.value) return@collect
                val ctx = fragment.context ?: return@collect
                val target = targetFor(snapshot.selectors, selectedId, groupId)
                val selected = target != null && target.id == selectedId
                val live = selected && status.active && status.selectorId == selectedId
                val label = target?.let { AutoSelectorTexts.shortName(it.displayName()) }
                fragment.setRuntimeStatus(
                    text = ctx.getString(
                        if (selected && !fragment.switching) R.string.autosel_selected_idle else R.string.smart_connect_title
                    ),
                    subtitle = when {
                        live -> AutoSelectorTexts.summary(ctx, status)
                        fragment.switching && target == null -> ctx.getString(R.string.smart_connect_badge_setup)
                        fragment.switching && selected -> ctx.getString(R.string.smart_connect_badge_selected)
                        else -> label
                    },
                    active = selected,
                    onSelect = {
                        if (target != null) fragment.selectSmartConnect(target.id)
                        else fragment.activity?.let { SmartConnectHelper.open(it, groupId) }
                    },
                ) {
                    fragment.activity?.let { activity ->
                        if (target == null) SmartConnectHelper.open(activity, groupId)
                        else activity.startActivity(AutoSelectorStatusActivity.intent(activity, target.id)
                            .putExtra(SmartConnectHelper.EXTRA_GROUP, groupId))
                    }
                }
            }
        }
    }
}
