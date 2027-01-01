package io.nekohasekai.sagernet.appwidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileOrder
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher

/**
 * Service toggle and previous/next from the widgets, non-exported in :bg: a running service switches in place, a stopped one only
 * moves the selection.
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val step = when (intent.action) {
            Widgets.ACTION_TOGGLE -> {
                try {
                    when (val state = DataStore.serviceState) {
                        BaseService.State.Idle, BaseService.State.Stopped -> SagerNet.startService()
                        else -> if (state.canStop) SagerNet.stopService()
                    }
                } catch (e: RuntimeException) {
                    Logs.w(e)
                    Widgets.push(context, goAsync())
                }
                return
            }
            Widgets.ACTION_RESET -> {
                val service = DataStore.baseService
                val box = service?.data?.proxy?.boxOrNull
                if (service != null && service.data.state.connected && box != null) {
                    val pending = goAsync()
                    val app = context.applicationContext
                    runOnDefaultDispatcher {
                        try {
                            runCatching { box.resetNetworkManually() }.onFailure { Logs.w(it) }
                            runOnMainDispatcher {
                                Toast.makeText(app, R.string.reset_connections, Toast.LENGTH_SHORT).show()
                            }
                        } finally {
                            pending.finish()
                        }
                    }
                }
                return
            }
            Widgets.ACTION_NEXT -> 1
            Widgets.ACTION_PREVIOUS -> -1
            else -> return
        }
        val service = DataStore.baseService
        if (service != null && service.data.state.canStop) {
            service.switchRelative(step)
            return
        }
        val pending = goAsync()
        val app = context.applicationContext
        runOnDefaultDispatcher {
            try {
                ProfileOrder.neighbour(DataStore.selectedProxy, step)?.let { DataStore.selectedProxy = it.id }
                Widgets.render(app)
            } finally {
                pending.finish()
            }
        }
    }
}
