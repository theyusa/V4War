package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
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
import io.nekohasekai.sagernet.ui.profile.profileSettingsIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified user-facing entry point and M3 Expressive control sheet for Auto Selector.
 */
object SmartConnectHelper {

    private const val TYPE_AUTO_SELECTOR = "autoselector"

    data class Snapshot(
        val runningStatus: AutoSelectorStatus,
        val runningSelectedPingMs: Int,
        val selectors: List<ProxyEntity>,
        val targetGroupId: Long,
        val targetGroupName: String,
        val serverCountInGroup: Int,
        val selectedProxyId: Long,
    )

    suspend fun loadSnapshot(preferredGroupId: Long = DataStore.currentGroupId()): Snapshot =
        withContext(Dispatchers.IO) {
            val runningStatus = AutoSelectorClient.status.value
            val runningPing = if (runningStatus.selectedId > 0L) {
                runCatching { ProfileManager.getProfile(runningStatus.selectedId)?.latency ?: 0 }.getOrDefault(0)
            } else {
                0
            }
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
                val selectedId = DataStore.selectedProxy
                entities.sortedWith(
                    compareByDescending<ProxyEntity> { it.id == selectedId }
                        .thenByDescending { it.groupId == targetGroupId }
                        .thenBy { it.userOrder }
                )
            }

            Snapshot(
                runningStatus = runningStatus,
                runningSelectedPingMs = runningPing,
                selectors = selectors,
                targetGroupId = targetGroupId,
                targetGroupName = targetGroupName,
                serverCountInGroup = serverCount,
                selectedProxyId = DataStore.selectedProxy,
            )
        }

    fun open(activity: FragmentActivity, preferredGroupId: Long = DataStore.currentGroupId()) {
        openControlSheet(activity, preferredGroupId)
    }

    fun openControlSheet(activity: FragmentActivity, preferredGroupId: Long = DataStore.currentGroupId()) {
        activity.lifecycleScope.launch {
            val snap = loadSnapshot(preferredGroupId)
            if (activity.isFinishing || activity.isDestroyed) return@launch
            showControlBottomSheet(activity, snap)
        }
    }

    private fun showControlBottomSheet(activity: FragmentActivity, snap: Snapshot) {
        val dp = activity.resources.displayMetrics.density
        val px = { v: Int -> (v * dp).toInt() }

        val onSurface = resolveThemeColor(activity, com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVar = resolveThemeColor(activity, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface)
        val outlineVar = resolveThemeColor(activity, com.google.android.material.R.attr.colorOutlineVariant)
        val primary = resolveThemeColor(activity, androidx.appcompat.R.attr.colorPrimary)
        val secondaryContainer = resolveThemeColor(activity, com.google.android.material.R.attr.colorSecondaryContainer)
        val onSecondaryContainer = resolveThemeColor(activity, com.google.android.material.R.attr.colorOnSecondaryContainer, com.google.android.material.R.attr.colorOnSurface)
        val cardBg = resolveThemeColor(
            activity,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
        )

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(20), px(20), px(18))
        }

        // Title
        root.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.smart_connect_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(onSurface)
                setPadding(px(2), 0, px(2), px(8))
            },
        )

        lateinit var dialog: android.app.Dialog

        val live = snap.runningStatus
        val isRunning = live.phase != AutoSelectorStatus.PHASE_IDLE && live.selectorId > 0L
        val groupLabel = snap.targetGroupName.ifBlank { activity.getString(R.string.group_default_name) }

        if (isRunning) {
            val summaryCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(14), px(12), px(14), px(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = px(12) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * dp
                    setColor(secondaryContainer)
                    setStroke(px(1).coerceAtLeast(1), primary)
                }
            }
            val summaryTitle = AutoSelectorTexts.summary(activity, live)
                ?: live.selectorName.ifEmpty { activity.getString(R.string.smart_connect_title) }
            val details = ArrayList<String>(4)
            if (live.selectedName.isNotEmpty()) details.add(live.selectedName)
            if (snap.runningSelectedPingMs > 0) details.add("${snap.runningSelectedPingMs} ms")
            if (live.strategy.isNotEmpty()) details.add(live.strategy)
            if (live.membersTotal > 0) details.add("${live.membersQualified}/${live.membersTotal}")

            summaryCard.addView(
                TextView(activity).apply {
                    text = summaryTitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(onSecondaryContainer)
                },
            )
            if (details.isNotEmpty()) {
                summaryCard.addView(
                    TextView(activity).apply {
                        text = details.joinToString(" · ")
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTextColor(onSecondaryContainer)
                        setPadding(0, px(4), 0, 0)
                    },
                )
            }
            root.addView(summaryCard)
        } else {
            val msg = if (snap.serverCountInGroup > 0) {
                activity.getString(R.string.smart_connect_onboarding_msg_group, groupLabel, snap.serverCountInGroup)
            } else {
                activity.getString(R.string.smart_connect_onboarding_msg)
            }
            root.addView(
                TextView(activity).apply {
                    text = msg
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(onSurfaceVar)
                    setPadding(px(4), 0, px(4), px(14))
                },
            )
        }

        val actionsList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun addActionCard(
            label: CharSequence,
            @DrawableRes iconRes: Int,
            highlighted: Boolean = false,
            onClick: () -> Unit,
        ) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(50)
                setPadding(px(14), px(10), px(14), px(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (actionsList.childCount > 0) topMargin = px(8)
                }
                background = createExpressiveCardBackground(
                    context = activity,
                    fillColor = if (highlighted) secondaryContainer else cardBg,
                    strokeColor = if (highlighted) primary else outlineVar,
                    strokeWidthDp = if (highlighted) 1.5f else 1f,
                    cornerRadiusDp = 14f,
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            row.addView(
                createTonalCircleBadge(
                    context = activity,
                    iconRes = iconRes,
                    iconTint = if (highlighted) onSecondaryContainer else primary,
                    circleFillColor = ColorUtils.setAlphaComponent(
                        if (highlighted) primary else onSurfaceVar,
                        if (highlighted) 40 else 24,
                    ),
                ),
            )
            row.addView(
                TextView(activity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, if (highlighted) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (highlighted) onSecondaryContainer else onSurface)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            actionsList.addView(row)
        }

        if (isRunning) {
            val runningEntity = snap.selectors.firstOrNull { it.id == live.selectorId }
            addActionCard(
                label = activity.getString(R.string.smart_connect_view_status),
                iconRes = R.drawable.ic_baseline_multiline_chart_24,
                highlighted = true,
            ) {
                activity.startActivity(AutoSelectorStatusActivity.intent(activity, live.selectorId))
            }
            if (runningEntity != null) {
                addActionCard(
                    label = activity.getString(R.string.smart_connect_configure),
                    iconRes = R.drawable.ic_action_settings,
                ) {
                    openEditEditor(activity, runningEntity)
                }
            }
            addActionCard(
                label = activity.getString(R.string.smart_connect_create_new),
                iconRes = R.drawable.ic_baseline_alt_route_24,
            ) {
                openCreateEditor(activity, snap.targetGroupId)
            }
        } else if (snap.selectors.isNotEmpty()) {
            val primarySelector = snap.selectors.first()
            if (primarySelector.id != snap.selectedProxyId) {
                addActionCard(
                    label = activity.getString(R.string.smart_connect_select_activate, primarySelector.displayName()),
                    iconRes = R.drawable.ic_baseline_check_circle_24,
                    highlighted = true,
                ) {
                    activateSelector(activity, primarySelector)
                }
            }
            addActionCard(
                label = activity.getString(R.string.smart_connect_configure),
                iconRes = R.drawable.ic_action_settings,
                highlighted = primarySelector.id == snap.selectedProxyId,
            ) {
                openEditEditor(activity, primarySelector)
            }
            addActionCard(
                label = activity.getString(R.string.smart_connect_view_status),
                iconRes = R.drawable.ic_baseline_multiline_chart_24,
            ) {
                activity.startActivity(AutoSelectorStatusActivity.intent(activity, primarySelector.id))
            }
            for (other in snap.selectors.drop(1)) {
                addActionCard(
                    label = activity.getString(R.string.smart_connect_select_activate, other.displayName()),
                    iconRes = R.drawable.ic_baseline_alt_route_24,
                ) {
                    activateSelector(activity, other)
                }
            }
            addActionCard(
                label = activity.getString(R.string.smart_connect_create_new),
                iconRes = R.drawable.ic_av_playlist_add,
            ) {
                openCreateEditor(activity, snap.targetGroupId)
            }
        } else {
            if (snap.targetGroupId >= 0) {
                addActionCard(
                    label = activity.getString(R.string.smart_connect_quick_create),
                    iconRes = R.drawable.ic_baseline_alt_route_24,
                    highlighted = true,
                ) {
                    quickCreateAndSelect(activity, snap.targetGroupId, groupLabel)
                }
            }
            addActionCard(
                label = activity.getString(R.string.smart_connect_customize),
                iconRes = R.drawable.ic_action_settings,
            ) {
                openCreateEditor(activity, snap.targetGroupId)
            }
        }

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            )
            isVerticalScrollBarEnabled = false
            addView(actionsList)
        }
        root.addView(scroll)

        dialog = createExpressiveFloatingDialog(activity, root)

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, px(16), 0, 0)
        }
        footer.addView(
            createExpressiveActionButton(
                context = activity,
                label = activity.getString(android.R.string.cancel),
                primary = false,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setOnClickListener { dialog.dismiss() }
            },
        )
        root.addView(footer)

        dialog.show()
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
