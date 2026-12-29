package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.ui.profile.AutoSelectorSettingsActivity
import io.nekohasekai.sagernet.widget.ExitIp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens the selector dashboard, or offers initial setup when no selector exists.
 */
object SmartConnectHelper {

    private const val TYPE_AUTO_SELECTOR = "autoselector"

    data class Snapshot(
        val runningStatus: AutoSelectorStatus,
        val selectors: List<ProxyEntity>,
        val targetGroupId: Long,
        val targetGroupName: String,
        val groupNames: Map<Long, String>,
        val serverCountInGroup: Int,
        val selectedSelectorId: Long,
    )

    suspend fun loadSnapshot(preferredGroupId: Long = DataStore.currentGroupId()): Snapshot =
        withContext(Dispatchers.IO) {
            val runningStatus = AutoSelectorClient.status.value
            val groups = SagerDatabase.groupDao.allGroups()
            val targetGroup = groups.firstOrNull { it.id == preferredGroupId }
                ?: groups.firstOrNull()
            val targetGroupId = targetGroup?.id ?: preferredGroupId
            val targetGroupName = targetGroup?.displayName().orEmpty()

            val selectorIds = ArrayList<Long>()
            var serverCount = 0
            for (group in groups) {
                val names = SagerDatabase.proxyDao.getNamesByGroup(group.id)
                if (group.id == targetGroupId) {
                    serverCount = names.count { it.type != TYPE_AUTO_SELECTOR }
                }
                names.filter { it.type == TYPE_AUTO_SELECTOR }.forEach { selectorIds.add(it.id) }
            }

            val selectedId = DataStore.selectedProxy
            val selectors = if (selectorIds.isEmpty()) {
                emptyList()
            } else {
                val entities = SagerDatabase.proxyDao.getEntities(selectorIds)
                entities.sortedWith(
                    compareByDescending<ProxyEntity> { it.id == selectedId }
                        .thenByDescending { it.groupId == targetGroupId }
                        .thenBy { it.userOrder }
                )
            }

            Snapshot(
                runningStatus = runningStatus,
                selectors = selectors,
                targetGroupId = targetGroupId,
                targetGroupName = targetGroupName,
                groupNames = groups.associate { it.id to it.displayName() },
                serverCountInGroup = serverCount,
                selectedSelectorId = selectedId.takeIf { it in selectorIds } ?: -1L,
            )
        }

    fun open(activity: FragmentActivity, preferredGroupId: Long = DataStore.currentGroupId()) {
        activity.lifecycleScope.launch {
            val snap = loadSnapshot(preferredGroupId)
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val live = snap.runningStatus
            val target = snap.selectors.firstOrNull { it.id == snap.selectedSelectorId }
                ?: snap.selectors.firstOrNull { live.active && it.id == live.selectorId }
                ?: snap.selectors.firstOrNull()
            if (target != null) {
                activity.startActivity(AutoSelectorStatusActivity.intent(activity, target.id)
                    .putExtra(EXTRA_GROUP, snap.targetGroupId))
                return@launch
            }

            val label = snap.targetGroupName.ifBlank { activity.getString(R.string.group_default_name) }
            val setup = MaterialAlertDialogBuilder(activity)
                .setIcon(R.drawable.ic_baseline_alt_route_24)
                .setTitle(R.string.smart_connect_title)
                .setNegativeButton(android.R.string.cancel, null)
            if (snap.serverCountInGroup > 0) {
                setup.setMessage(activity.getString(R.string.smart_connect_onboarding_msg_group, label, snap.serverCountInGroup))
                    .setPositiveButton(R.string.smart_connect_quick_create) { _, _ ->
                        quickCreateAndSelect(activity, snap.targetGroupId, label)
                    }
                    .setNeutralButton(R.string.smart_connect_customize) { _, _ ->
                        openCreateEditor(activity, snap.targetGroupId)
                    }
            } else {
                setup.setMessage(activity.getString(R.string.autosel_empty_group, label))
                    .setPositiveButton(R.string.smart_connect_customize) { _, _ ->
                        openCreateEditor(activity, snap.targetGroupId)
                    }
            }
            setup.show()
        }
    }

    const val EXTRA_GROUP = "smartConnectGroup"

    private fun quickCreateAndSelect(activity: FragmentActivity, groupId: Long, groupLabel: String) {
        activity.lifecycleScope.launch {
            val created = withContext(Dispatchers.IO) {
                val outbound = AutoSelector().apply {
                    name = activity.getString(R.string.smart_connect_default_name, groupLabel)
                    gids = arrayListOf(groupId)
                    excludeUnavailable = true
                    passive = true
                }
                ProfileManager.createProfile(groupId, outbound)
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (activity is SwitchActivity) activity.returnProfile(created.id)
            else activateSelector(activity, created, showCreatedToast = true)
        }
    }

    internal fun activateSelector(
        activity: FragmentActivity,
        selector: ProxyEntity,
        showCreatedToast: Boolean = false,
    ) {
        val main = activity as? MainActivity
        if (main != null) {
            main.cbSelectorUpdate(selector.id)
        } else {
            if (DataStore.selectedProxy == selector.id) return
            DataStore.selectedProxy = selector.id
            ExitIp.clear()
            LiveHistory.clear()
        }
        if (DataStore.serviceState.started) {
            SagerNet.reloadService()
        }
        val msg = if (showCreatedToast) {
            activity.getString(R.string.smart_connect_created_selected, selector.displayName())
        } else {
            activity.getString(R.string.smart_connect_selected, selector.displayName())
        }
        showUserMessage(activity, msg, Toast.LENGTH_SHORT)
    }

    internal fun openCreateEditor(activity: FragmentActivity, groupId: Long) {
        DataStore.editingGroup = groupId
        activity.startActivity(Intent(activity, AutoSelectorSettingsActivity::class.java))
    }
}
