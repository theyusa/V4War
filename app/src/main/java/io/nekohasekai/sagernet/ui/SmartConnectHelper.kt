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
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.ui.profile.AutoSelectorSettingsActivity
import io.nekohasekai.sagernet.ui.profile.profileSettingsIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified user-facing entry point for Smart Connect (Auto Selector).
 * - If a Smart Connect selector is currently running, opens its live status screen directly.
 * - If one or more Smart Connect profiles exist, offers 1-tap activation, live status, editing, or creating a new one.
 * - If none exist yet, offers 1-tap Quick Create for the active group or full customization.
 */
object SmartConnectHelper {

    private const val TYPE_AUTO_SELECTOR = "autoselector"

    data class Snapshot(
        val runningStatus: AutoSelectorStatus,
        val selectors: List<ProxyEntity>,
        val targetGroupId: Long,
        val targetGroupName: String,
        val serverCountInGroup: Int,
        val selectedProxyId: Long,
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

            val selectors = if (selectorIds.isEmpty()) {
                emptyList()
            } else {
                val entities = SagerDatabase.proxyDao.getEntities(selectorIds)
                // Prefer selectors in the active group first, then selected profile.
                val selectedId = DataStore.selectedProxy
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
                serverCountInGroup = serverCount,
                selectedProxyId = DataStore.selectedProxy,
            )
        }

    fun open(activity: FragmentActivity, preferredGroupId: Long = DataStore.currentGroupId()) {
        val live = AutoSelectorClient.status.value
        if (live.phase != AutoSelectorStatus.PHASE_IDLE && live.selectorId > 0) {
            activity.startActivity(AutoSelectorStatusActivity.intent(activity, live.selectorId))
            return
        }

        activity.lifecycleScope.launch {
            val snap = loadSnapshot(preferredGroupId)
            if (activity.isFinishing || activity.isDestroyed) return@launch

            if (snap.selectors.isEmpty()) {
                showOnboardingDialog(activity, snap)
            } else if (snap.selectors.size == 1) {
                showSingleSelectorDialog(activity, snap, snap.selectors.first())
            } else {
                showMultiSelectorDialog(activity, snap)
            }
        }
    }

    private fun showOnboardingDialog(activity: FragmentActivity, snap: Snapshot) {
        val groupLabel = snap.targetGroupName.ifBlank { activity.getString(R.string.group_default_name) }
        val message = if (snap.serverCountInGroup > 0) {
            activity.getString(R.string.smart_connect_onboarding_msg_group, groupLabel, snap.serverCountInGroup)
        } else {
            activity.getString(R.string.smart_connect_onboarding_msg)
        }

        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.smart_connect_title)
            .setMessage(message)
            .setNegativeButton(R.string.smart_connect_customize) { _, _ ->
                openCreateEditor(activity, snap.targetGroupId)
            }

        if (snap.targetGroupId >= 0) {
            builder.setPositiveButton(R.string.smart_connect_quick_create) { _, _ ->
                quickCreateAndSelect(activity, snap.targetGroupId, groupLabel)
            }
        }

        builder.showExpressive()
    }

    private fun showSingleSelectorDialog(
        activity: FragmentActivity,
        snap: Snapshot,
        selector: ProxyEntity,
    ) {
        val isSelected = selector.id == snap.selectedProxyId
        val items = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()

        if (!isSelected) {
            items.add(activity.getString(R.string.smart_connect_select_activate, selector.displayName()))
            actions.add { activateSelector(activity, selector) }
        }
        items.add(activity.getString(R.string.smart_connect_view_status))
        actions.add { activity.startActivity(AutoSelectorStatusActivity.intent(activity, selector.id)) }

        items.add(activity.getString(R.string.smart_connect_configure))
        actions.add { openEditEditor(activity, selector) }

        items.add(activity.getString(R.string.smart_connect_create_new))
        actions.add { openCreateEditor(activity, snap.targetGroupId) }

        MaterialAlertDialogBuilder(activity)
            .setTitle(selector.displayName())
            .setItems(items.toTypedArray()) { _, which -> actions[which]() }
            .showExpressive()
    }

    private fun showMultiSelectorDialog(activity: FragmentActivity, snap: Snapshot) {
        val items = ArrayList<String>(snap.selectors.size + 1)
        for (selector in snap.selectors) {
            val label = if (selector.id == snap.selectedProxyId) {
                "✓ ${selector.displayName()}"
            } else {
                selector.displayName()
            }
            items.add(label)
        }
        items.add("+ ${activity.getString(R.string.smart_connect_create_new)}")

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.smart_connect_title)
            .setItems(items.toTypedArray()) { _, which ->
                if (which == snap.selectors.size) {
                    openCreateEditor(activity, snap.targetGroupId)
                } else {
                    showSingleSelectorDialog(activity, snap, snap.selectors[which])
                }
            }
            .showExpressive()
    }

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
            activateSelector(activity, created, showCreatedToast = true)
        }
    }

    private fun activateSelector(
        activity: FragmentActivity,
        selector: ProxyEntity,
        showCreatedToast: Boolean = false,
    ) {
        val main = activity as? MainActivity
        if (main != null) {
            main.cbSelectorUpdate(selector.id)
        } else {
            DataStore.selectedProxy = selector.id
            DataStore.currentProfile = selector.id
        }
        if (DataStore.serviceState.started) {
            SagerNet.reloadService()
        }
        val msg = if (showCreatedToast) {
            activity.getString(R.string.smart_connect_created_selected, selector.displayName())
        } else {
            activity.getString(R.string.smart_connect_selected, selector.displayName())
        }
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    private fun openCreateEditor(activity: FragmentActivity, groupId: Long) {
        DataStore.editingGroup = groupId
        activity.startActivity(Intent(activity, AutoSelectorSettingsActivity::class.java))
    }

    private fun openEditEditor(activity: FragmentActivity, selector: ProxyEntity) {
        activity.lifecycleScope.launch {
            val isSub = withContext(Dispatchers.IO) {
                SagerDatabase.groupDao.getById(selector.groupId)?.isSubscription == true
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            activity.startActivity(selector.profileSettingsIntent(activity, isSub))
        }
    }
}
