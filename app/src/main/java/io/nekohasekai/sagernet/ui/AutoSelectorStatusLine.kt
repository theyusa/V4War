package io.nekohasekai.sagernet.ui

import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorProfiles
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * Compact Auto Selector top bar on the profiles screen:
 * - Off / unconfigured: single-line bar ("Auto selector off" + quick "Configure" pill).
 * - Active: live summary + active server/latency/strategy subtitle + quick "Manage" pill.
 * Tapping the bar opens the M3 Expressive Auto Selector control sheet.
 */
object AutoSelectorStatusLine {

    private const val TICK_MS = 30_000L

    private data class BarModel(
        val title: String,
        val subtitle: String?,
        val actionLabel: String,
        val active: Boolean,
    )

    /** Keeps [fragment]'s top bar current until the calling coroutine is cancelled (the view stops). */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun follow(fragment: ConfigurationFragment) {
        if (fragment.select) return
        val selection = MutableStateFlow<Long?>(null)
        val listener = object : OnPreferenceDataStoreChangeListener {
            override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
                if (key == Key.PROFILE_ID) selection.value = DataStore.selectedProxy
            }
        }
        DataStore.configurationStore.registerChangeListener(listener)
        try {
            val initialSelected = withContext(Dispatchers.IO) { DataStore.selectedProxy }
            selection.compareAndSet(null, initialSelected)
            val selectedSelector = selection.filterNotNull().mapLatest { id ->
                withContext(Dispatchers.IO) {
                    runCatching { AutoSelectorProfiles.runningSelectorOf(ProfileManager.getProfile(id))?.id }.getOrNull()
                }
            }
            val ticks = flow {
                while (true) {
                    emit(Unit)
                    delay(TICK_MS)
                }
            }
            combine(AutoSelectorClient.status, selectedSelector, ticks) { status, _, _ ->
                val context = fragment.context ?: return@combine null
                val summary = AutoSelectorTexts.summary(context, status)
                if (summary != null && status.phase != AutoSelectorStatus.PHASE_IDLE) {
                    val pingMs = if (status.selectedId > 0L) {
                        withContext(Dispatchers.IO) {
                            runCatching { ProfileManager.getProfile(status.selectedId)?.latency ?: 0 }.getOrDefault(0)
                        }
                    } else {
                        0
                    }
                    val parts = ArrayList<String>(3)
                    if (status.selectedName.isNotEmpty()) parts.add(status.selectedName)
                    if (pingMs > 0) parts.add("$pingMs ms")
                    if (status.strategy.isNotEmpty()) parts.add(status.strategy)
                    BarModel(
                        title = summary,
                        subtitle = parts.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                        actionLabel = context.getString(R.string.autosel_bar_manage),
                        active = true,
                    )
                } else {
                    BarModel(
                        title = context.getString(R.string.autosel_bar_off),
                        subtitle = null,
                        actionLabel = context.getString(R.string.autosel_bar_configure),
                        active = false,
                    )
                }
            }.collect { model ->
                if (model == null) {
                    fragment.setRuntimeStatus(null)
                } else {
                    fragment.setRuntimeStatus(
                        text = model.title,
                        subtitle = model.subtitle,
                        actionLabel = model.actionLabel,
                        active = model.active,
                    ) {
                        fragment.activity?.let { act ->
                            SmartConnectHelper.openControlSheet(act, fragment.currentGroupId)
                        }
                    }
                }
            }
        } finally {
            DataStore.configurationStore.unregisterChangeListener(listener)
        }
    }
}
