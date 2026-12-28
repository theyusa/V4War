package io.nekohasekai.sagernet.bg

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService as BaseVpnService
import android.os.Build
import android.service.quicksettings.Tile
import androidx.annotation.RequiresApi
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ui.VpnRequestActivity
import android.service.quicksettings.TileService as BaseTileService

@RequiresApi(24)
class TileService : BaseTileService(), SagerConnection.Callback {
    private val tileIcon by lazy { Icon.createWithResource(this, R.drawable.ic_v4war_tile) }
    private var tapPending = false
    private var lastState: BaseService.State = BaseService.State.Idle
    private var lastProfileName: String? = null
    private var lastLatencyMs: Int = 0

    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_TILE)
    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        if (state != BaseService.State.Connected) lastLatencyMs = 0
        updateTile(state, profileName)
    }

    override fun onServiceConnected(service: ISagerNetService) {
        val state = BaseService.State.values()[service.state]
        if (state == BaseService.State.Connected && lastLatencyMs <= 0) {
            lastLatencyMs = currentSelectedLatency()
        }
        updateTile(state, service.profileName)
        if (tapPending) {
            tapPending = false
            onClick()
        }
    }

    override fun cbSelectorUpdate(id: Long) {
        val profile = SagerDatabase.proxyDao.getById(id) ?: return
        lastLatencyMs = profile.latency.takeIf { it > 0 } ?: 0
        updateTile(BaseService.State.Connected, profile.displayName())
    }

    override fun cbUrlTestResult(requestId: Int, latencyMs: Int, error: String?) {
        if (lastState != BaseService.State.Connected) return
        if (latencyMs > 0) {
            lastLatencyMs = latencyMs
            updateTile(lastState, lastProfileName)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        // Immediately reflect current persisted state/profile before the binder connects.
        updateTile(DataStore.serviceState, currentSelectedName())
        connection.connect(this, this)
    }

    override fun onStopListening() {
        connection.disconnect(this)
        super.onStopListening()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(this::toggle) else toggle()
    }

    private fun currentSelectedName(): String? {
        val id = DataStore.selectedProxy
        if (id <= 0L) return null
        return runCatching { SagerDatabase.proxyDao.getById(id)?.displayName() }.getOrNull()
    }

    private fun currentSelectedLatency(): Int {
        val id = DataStore.selectedProxy
        if (id <= 0L) return 0
        return runCatching { SagerDatabase.proxyDao.getById(id)?.latency?.takeIf { it > 0 } ?: 0 }.getOrDefault(0)
    }

    private fun updateTile(serviceState: BaseService.State, profileName: String?) {
        lastState = serviceState
        if (!profileName.isNullOrBlank()) lastProfileName = profileName
        qsTile?.apply {
            icon = tileIcon
            val appName = getString(R.string.app_name)
            val resolvedName = profileName?.takeIf { it.isNotBlank() } ?: currentSelectedName()
            when (serviceState) {
                BaseService.State.Idle, BaseService.State.Stopped -> {
                    state = Tile.STATE_INACTIVE
                    label = appName
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        subtitle = resolvedName ?: getString(R.string.not_connected)
                    }
                }

                BaseService.State.Connecting -> {
                    state = Tile.STATE_ACTIVE
                    label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) appName else (resolvedName ?: appName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        subtitle = getString(R.string.connecting)
                    }
                }

                BaseService.State.Connected -> {
                    state = Tile.STATE_ACTIVE
                    val latency = lastLatencyMs.takeIf { it > 0 } ?: currentSelectedLatency()
                    val detail = when {
                        resolvedName != null && latency > 0 -> "$resolvedName · $latency ms"
                        resolvedName != null -> resolvedName
                        latency > 0 -> "$latency ms"
                        else -> null
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        label = appName
                        subtitle = detail
                    } else {
                        label = detail ?: appName
                    }
                }

                BaseService.State.Stopping -> {
                    state = Tile.STATE_UNAVAILABLE
                    label = appName
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        subtitle = getString(R.string.stopping)
                    }
                }
            }
            updateTile()
        }
    }

    private fun toggle() {
        val service = connection.service
        if (service == null) tapPending =
            true else BaseService.State.values()[service.state].let { state ->
            when {
                state.canStop -> SagerNet.stopService()
                state == BaseService.State.Stopped -> start()
            }
        }
    }

    /** Without VPN consent the service could only stop again: the consent screen opens from the tile instead. */
    private fun start() {
        if (DataStore.serviceMode != Key.MODE_VPN || BaseVpnService.prepare(this) == null) {
            SagerNet.startService()
            return
        }
        val intent = Intent(this, VpnRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Ask Android to refresh the Quick Settings tile immediately when VPN state, profile, or latency changes. */
        fun requestSync(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            runCatching {
                requestListeningState(context, ComponentName(context, TileService::class.java))
            }
        }
    }
}
