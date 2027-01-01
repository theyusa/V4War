package io.nekohasekai.sagernet.appwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.text.format.Formatter
import android.view.View
import android.widget.RemoteViews
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.ui.VpnRequestActivity
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileOrder
import io.nekohasekai.sagernet.ui.SwitchActivity
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Home-screen widgets. Only :bg knows the service state, so every render happens there from that process's state;
 * the main process can only ask the providers to render ([requestUpdate]).
 */
object Widgets {

    const val ACTION_NEXT = "io.nekohasekai.sagernet.appwidget.NEXT"
    const val ACTION_PREVIOUS = "io.nekohasekai.sagernet.appwidget.PREVIOUS"
    const val ACTION_RESET = "io.nekohasekai.sagernet.appwidget.RESET"

    const val ACTION_TOGGLE = "io.nekohasekai.sagernet.appwidget.TOGGLE"

    private val lock = Mutex()
    private val renderKeys = mutableMapOf<Int, RenderKey>()
    private val speeds = WidgetSpeeds()
    private var download = "—"
    private var upload = "—"

    private fun RemoteViews.bindRates(key: RenderKey, compact: String? = speeds.text) {
        if (key.layout == R.layout.widget_status_large) {
            setTextViewText(R.id.widget_download, if (compact == null) "—" else download)
            setTextViewText(R.id.widget_upload, if (compact == null) "—" else upload)
        } else {
            setViewVisibility(R.id.widget_state, if (key.short && compact != null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_speed, if (compact == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.widget_speed, compact.orEmpty())
        }
    }
    @Volatile private var statusIds = intArrayOf()
    private var activeProfile: ProxyEntity? = null
    private var measuredMs = 0

    private data class RenderKey(
        val layout: Int,
        val state: BaseService.State,
        val title: String,
        val group: String?,
        val latency: String?,
        val canCycle: Boolean,
        val needsConsent: Boolean,
        val short: Boolean,
        val narrow: Boolean,
    )

    /** Main process: the providers in :bg re-render; nothing happens without widgets. */
    fun requestUpdate(context: Context) {
        try {
            val manager = AppWidgetManager.getInstance(context) ?: return
            for (provider in listOf(
                ToggleWidgetProvider::class.java, SquareWidgetProvider::class.java,
                StatusWidgetProvider::class.java, StripWidgetProvider::class.java,
            )) {
                val ids = manager.getAppWidgetIds(ComponentName(context, provider))
                if (ids.isEmpty()) continue
                // One provider is enough: a render covers every widget.
                context.sendBroadcast(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .setClass(context, provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                )
                return
            }
        } catch (e: Throwable) {
            Logs.w(e)
        }
    }

    /** Main process: a new selection shows on the widgets while the service is stopped. */
    fun watchSelection(context: Context) {
        val app = context.applicationContext
        DataStore.configurationStore.registerChangeListener(object : OnPreferenceDataStoreChangeListener {
            override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
                if (key == Key.PROFILE_ID) runOnDefaultDispatcher { requestUpdate(app) }
            }
        })
    }

    /** :bg / main: true if at least one V4War home-screen widget is placed. */
    fun hasWidgets(context: Context): Boolean = try {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        listOf(
            ToggleWidgetProvider::class.java, SquareWidgetProvider::class.java,
            StatusWidgetProvider::class.java, StripWidgetProvider::class.java,
        ).any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    } catch (_: Throwable) {
        false
    }

    /** :bg: renders every widget from the current state. */
    fun push(context: Context) {
        val app = context.applicationContext
        runOnDefaultDispatcher { render(app) }
    }

    /** :bg receivers: renders before the broadcast is finished. */
    fun push(context: Context, pending: BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        runOnDefaultDispatcher {
            try {
                render(app, force = true)
            } finally {
                pending.finish()
            }
        }
    }

    suspend fun onLatency(context: Context, profile: ProxyEntity, ms: Int) = lock.withLock {
        if (DataStore.baseService?.data?.proxy?.profile !== profile || !DataStore.serviceState.connected) return
        syncProfile(profile)
        measuredMs = ms
        renderLocked(context, false)
    }

    private fun syncProfile(profile: ProxyEntity?) {
        if (activeProfile !== profile) {
            activeProfile = profile
            measuredMs = 0
            speeds.reset()
        }
    }

    // TrafficLooper already sleeps with the screen off. Never poll or query the database here.
    suspend fun pushSpeed(context: Context, txRate: Long, rxRate: Long) {
        if (statusIds.isEmpty()) return
        lock.withLock {
            if (!DataStore.serviceState.connected || activeProfile == null ||
                activeProfile !== DataStore.baseService?.data?.proxy?.profile) return
            try {
                val now = SystemClock.elapsedRealtime()
                if (!speeds.due(now, txRate, rxRate)) return
                fun rate(bytes: Long) = context.getString(R.string.speed, Formatter.formatFileSize(context, bytes))
                val down = rate(rxRate)
                val up = rate(txRate)
                val speed = "↓ $down   ↑ $up"
                val manager = AppWidgetManager.getInstance(context) ?: return
                if (speed != speeds.text) {
                    download = down
                    upload = up
                    for (id in statusIds) {
                        val key = renderKeys[id] ?: continue
                        val views = RemoteViews(context.packageName, key.layout)
                        views.bindRates(key, speed)
                        manager.partiallyUpdateAppWidget(id, views)
                    }
                }
                speeds.record(now, txRate, rxRate, speed)
            } catch (e: RuntimeException) {
                Logs.w(e)
            }
        }
    }

    suspend fun render(context: Context, force: Boolean = false) = lock.withLock {
        renderLocked(context, force)
    }

    private fun renderLocked(context: Context, force: Boolean) {
        try {
            val manager = AppWidgetManager.getInstance(context) ?: return
            fun ids(provider: Class<*>) = manager.getAppWidgetIds(ComponentName(context, provider))
            val square = ids(SquareWidgetProvider::class.java)
            val toggle = ids(ToggleWidgetProvider::class.java) + square
            val strip = ids(StripWidgetProvider::class.java)
            val status = ids(StatusWidgetProvider::class.java) + strip
            statusIds = status
            renderKeys.keys.retainAll((toggle + status).toSet())
            val state = DataStore.serviceState.takeUnless { it == BaseService.State.Idle } ?: BaseService.State.Stopped
            val running = DataStore.baseService?.data?.proxy?.profile?.takeIf { state.started }
            syncProfile(running?.takeIf { state.connected })
            if (status.isEmpty()) speeds.reset()
            if (toggle.isEmpty() && status.isEmpty()) return
            val profile = running ?: SagerDatabase.proxyDao.getById(DataStore.selectedProxy)
            val autoStatus = if (state.connected && profile?.type == io.nekohasekai.sagernet.bg.autoselector.AutoSelectorProfiles.TYPE) {
                if (DataStore.baseService != null) {
                    io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime.diagnosticSnapshot()
                } else {
                    io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient.status.value
                }
            } else {
                null
            }
            val activeMember = autoStatus
                ?.takeIf { it.phase == io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus.PHASE_RUNNING && it.selectedId > 0L }
                ?.let { SagerDatabase.proxyDao.getById(it.selectedId) }
            val name = autoStatus?.selectedName?.takeIf { it.isNotBlank() }
                ?: activeMember?.displayName()
                ?: profile?.displayName()
                ?: context.getString(R.string.widget_no_profile)
            val countrySource = activeMember?.testCountry?.takeIf { it.matches(Regex("[a-zA-Z]{2}")) }
                ?: profile?.testCountry?.takeIf { it.matches(Regex("[a-zA-Z]{2}")) }
            val flag = countrySource?.let(ProxyEntity::countryFlag).orEmpty()
            val title = if (flag.isEmpty() || flag in name) name else "$flag  $name"
            val latencyMs = autoStatus?.selectedMs?.takeIf { it > 0 }
                ?: measuredMs.takeIf { it > 0 }
                ?: activeMember?.latency?.takeIf { it > 0 }
                ?: profile?.latency?.takeIf { it > 0 }
            val latency = latencyMs?.let { "$it ms" }
            val consent = state == BaseService.State.Stopped && DataStore.serviceMode == Key.MODE_VPN &&
                VpnService.prepare(context) != null
            val cycle = status.isNotEmpty() && profile != null && ProfileOrder.canCycle(profile.id)
            val group = if (status.isEmpty() || profile == null) null else GroupRepo.get(profile.groupId)?.displayName()
            val portrait = context.resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
            for (id in toggle + status) {
                val options = manager.getAppWidgetOptions(id)
                val width = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
                val height = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                val layout = when {
                    id in square -> if (height in 1..99) R.layout.widget_toggle else R.layout.widget_square
                    id in strip -> R.layout.widget_status
                    id in toggle -> if (width < 110) R.layout.widget_toggle_small else R.layout.widget_toggle
                    (height == 0 || height >= 126) && (width == 0 || width >= 220) -> R.layout.widget_status_large
                    else -> R.layout.widget_status
                }
                val key = RenderKey(layout, state, title, group, latency, cycle, consent,
                    short = height in 1..54, narrow = width in 1..229,
                )
                if (!force && renderKeys[id] == key) continue
                manager.updateAppWidget(id, views(context, key))
                renderKeys[id] = key
            }
        } catch (e: Exception) {
            Logs.w(e)
        }
    }

    private fun views(context: Context, key: RenderKey) = RemoteViews(context.packageName, key.layout).apply {
        val state = stateText(context, key.state)
        val detail = listOfNotNull(state, key.latency).joinToString(" · ")
        val toggle = if (key.needsConsent) PendingIntent.getActivity(
            context, 0, Intent(context, VpnRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ) else actionPendingIntent(context, ACTION_TOGGLE, 0)
        val small = key.layout == R.layout.widget_toggle_small
        val target = if (small) android.R.id.background else R.id.widget_toggle
        setOnClickPendingIntent(target, toggle)
        setContentDescription(target, "${context.getString(R.string.widget_toggle)}, ${key.title}, $detail")
        setImageViewResource(if (small) R.id.widget_icon else target, icon(key.state))
        if (small) return@apply

        val picker = PendingIntent.getActivity(
            context, 3, Intent(context, SwitchActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SwitchActivity.EXTRA_COMPACT, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        setOnClickPendingIntent(android.R.id.background, picker)
        setOnClickPendingIntent(R.id.widget_profile, picker)
        setTextViewText(R.id.widget_title, key.title)
        setTextViewText(R.id.widget_state, if (key.state.connected) "●  $state" else state)
        setTextColor(R.id.widget_state, context.getColor(
            if (key.state.connected) R.color.widget_accent else R.color.widget_text_secondary
        ))
        when (key.layout) {
            R.layout.widget_status_large -> {
                val cycle = if (key.canCycle) View.VISIBLE else View.GONE
                setViewVisibility(R.id.widget_previous, cycle)
                setViewVisibility(R.id.widget_next, cycle)
                setOnClickPendingIntent(R.id.widget_previous, actionPendingIntent(context, ACTION_PREVIOUS, 1))
                setOnClickPendingIntent(R.id.widget_next, actionPendingIntent(context, ACTION_NEXT, 2))
                setViewVisibility(R.id.widget_reset, if (key.state.connected) View.VISIBLE else View.GONE)
                setOnClickPendingIntent(R.id.widget_reset, actionPendingIntent(context, ACTION_RESET, 4))
                setTextViewText(R.id.widget_group, key.group ?: context.getString(R.string.app_name))
                setTextViewText(R.id.widget_latency, key.latency ?: "—")
                bindRates(key)
            }
            R.layout.widget_status -> {
                setViewVisibility(R.id.widget_change, if (key.narrow) View.GONE else View.VISIBLE)
                bindRates(key)
            }
        }
    }

    private fun icon(state: BaseService.State) = when (state) {
        BaseService.State.Connected -> R.drawable.ic_widget_on
        BaseService.State.Connecting, BaseService.State.Stopping -> R.drawable.ic_widget_busy
        else -> R.drawable.ic_widget_off
    }

    private fun stateText(context: Context, state: BaseService.State) = context.getString(
        when (state) {
            BaseService.State.Connected -> R.string.widget_connected
            BaseService.State.Connecting -> R.string.connecting
            BaseService.State.Stopping -> R.string.stopping
            else -> R.string.widget_stopped
        }
    )

    private fun actionPendingIntent(context: Context, action: String, requestCode: Int) = PendingIntent.getBroadcast(
        context, requestCode,
        Intent(context, WidgetActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
