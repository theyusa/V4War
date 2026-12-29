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
        updateTile(DataStore.serviceState, null)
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
        // The binder returns "Idle" as a placeholder while there is no proxy.
        lastProfileName = if (serviceState.connected) profileName?.takeIf { it.isNotBlank() } else null
        qsTile?.apply {
            icon = tileIcon
            val appName = getString(R.string.app_name)
            val name = (lastProfileName ?: if (serviceState.connected) currentSelectedName() else null)
                ?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }
            val status = getString(when (serviceState) {
                BaseService.State.Connecting -> R.string.connecting
                BaseService.State.Connected -> R.string.widget_connected
                BaseService.State.Stopping -> R.string.stopping
                else -> R.string.not_connected
            })
            state = when (serviceState) {
                BaseService.State.Connected, BaseService.State.Connecting -> Tile.STATE_ACTIVE
                BaseService.State.Stopping -> Tile.STATE_UNAVAILABLE
                else -> Tile.STATE_INACTIVE
            }
            val detail = if (serviceState.connected) {
                val ms = lastLatencyMs.takeIf { it > 0 } ?: currentSelectedLatency()
                listOfNotNull(ms.takeIf { it > 0 }?.let { "$it ms" }, name ?: status).joinToString(" · ")
            } else status
            label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || !serviceState.started) appName else detail
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = detail
            contentDescription = if (serviceState.connected && name != null) "$appName, $status, $detail" else "$appName, $status"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) stateDescription = status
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
