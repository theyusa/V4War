package io.nekohasekai.sagernet.bg

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher

class SagerConnection(
    private var connectionId: Int,
    private var listenForDeath: Boolean = false
) : ServiceConnection, IBinder.DeathRecipient {

    companion object {
        val serviceClass
            get() = when (DataStore.serviceMode) {
                Key.MODE_PROXY -> ProxyService::class
                Key.MODE_VPN -> VpnService::class
                Key.MODE_ROOT -> RootTunService::class
                else -> throw UnknownError()
            }.java

        const val CONNECTION_ID_SHORTCUT = 0
        const val CONNECTION_ID_TILE = 1
        const val CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND = 2
        const val CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND = 3

        @Volatile
        var activeService: ISagerNetService? = null
            private set
        const val CONNECTION_ID_RESTART_BG = 4
        const val CONNECTION_ID_AUTO_SELECTOR = 5
        const val CONNECTION_ID_VPN_AUTH = 6

        var restartingApp = false
    }

    interface Callback {
        // smaller ISagerNetServiceCallback

        fun cbSpeedUpdate(stats: SpeedDisplayData) {}
        suspend fun cbTrafficUpdate(data: TrafficDataBatch) {}
        fun cbSelectorUpdate(id: Long) {}

        /** The auto-selector status changed; [AutoSelectorClient] already holds it. */
        fun cbAutoSelectorUpdate(json: String) {}
        fun cbVpnAuthUpdate() {}
        fun cbStartProgress(title: String, detail: String, percent: Int) {}

        /** Async URL test result for [requestId]; non-empty [error] indicates failure. */
        fun cbUrlTestResult(requestId: Int, latencyMs: Int, error: String?) {}

        fun stateChanged(state: BaseService.State, profileName: String?, msg: String?)

        fun onServiceConnected(service: ISagerNetService)

        /**
         * Different from Android framework, this method will be called even when you call `detachService`.
         */
        fun onServiceDisconnected() {}
        fun onBinderDied() {}
    }

    private var connectionActive = false
    private var callbackRegistered = false
    private var callback: Callback? = null
    private val serviceCallback = object : ISagerNetServiceCallback.Stub() {

        override fun stateChanged(state: Int, profileName: String?, msg: String?) {
            if (state < 0) return // skip private
            val s = BaseService.State.values()[state]
            DataStore.serviceState = s
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.stateChanged(s, profileName, msg)
            }
        }

        override fun cbSpeedUpdate(stats: SpeedDisplayData) {
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.cbSpeedUpdate(stats)
            }
        }

        override fun cbTrafficUpdate(stats: TrafficDataBatch) {
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.cbTrafficUpdate(stats)
            }
        }

        override fun cbSelectorUpdate(id: Long) {
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.cbSelectorUpdate(id)
            }
        }

        override fun cbAutoSelectorUpdate(json: String?) {
            AutoSelectorClient.update(json)
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.cbAutoSelectorUpdate(json.orEmpty())
            }
        }

        override fun cbStartProgress(title: String, detail: String, percent: Int) {
            runOnMainDispatcher { callback?.cbStartProgress(title, detail, percent) }
        }

        override fun cbVpnAuthUpdate(json: String?) {
            VpnAuthClient.update(json)
            runOnMainDispatcher { callback?.cbVpnAuthUpdate() }
        }

        override fun cbUrlTestResult(requestId: Int, latencyMs: Int, error: String?) {
            val callback = callback ?: return
            runOnMainDispatcher {
                callback.cbUrlTestResult(requestId, latencyMs, error)
            }
        }

    }

    private var binder: IBinder? = null

    var service: ISagerNetService? = null

    fun updateConnectionId(id: Int) {
        connectionId = id
        try {
            service?.registerCallback(serviceCallback, id)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
        if (!connectionActive) return
        this.binder = binder
        val rawService = ISagerNetService.Stub.asInterface(binder)!!
        this.service = rawService
        activeService = rawService
        try {
            if (listenForDeath) binder.linkToDeath(this, 0)
            check(!callbackRegistered)
            rawService.registerCallback(serviceCallback, connectionId)
            callbackRegistered = true
        } catch (e: RemoteException) {
            e.printStackTrace()
        }
        runOnIoDispatcher {
            runCatching { rawService.vpnAuthState() }.onSuccess { json ->
                runOnMainDispatcher {
                    if (connectionActive && this@SagerConnection.binder === binder) {
                        VpnAuthClient.update(json)
                        callback?.cbVpnAuthUpdate()
                    }
                }
            }
            runCatching { rawService.autoSelectorStatus(false) }.onSuccess(AutoSelectorClient::update)
        }
        runOnIoDispatcher {
            val stateResult = runCatching { rawService.state }
            val profileNameResult = runCatching { rawService.profileName }
            runOnMainDispatcher {
                if (!connectionActive || this@SagerConnection.binder !== binder) return@runOnMainDispatcher
                val cachedService = object : ISagerNetService by rawService {
                    override fun getState(): Int = stateResult.getOrThrow()
                    override fun getProfileName(): String? = profileNameResult.getOrThrow()
                }
                callback?.onServiceConnected(cachedService)
            }
        }
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        unregisterCallback()
        AutoSelectorClient.reset()
        VpnAuthClient.reset()
        callback?.onServiceDisconnected()
        service = null
        binder = null
        activeService = null
    }

    override fun binderDied() {
        service = null
        activeService = null
        callbackRegistered = false
        AutoSelectorClient.reset()
        VpnAuthClient.reset()
        if (!restartingApp) {
            callback?.also { runOnMainDispatcher { it.onBinderDied() } }
        }
    }

    private fun unregisterCallback() {
        val service = service
        if (service != null && callbackRegistered) try {
            service.unregisterCallback(serviceCallback)
        } catch (_: RemoteException) {
        }
        callbackRegistered = false
    }

    fun connect(context: Context, callback: Callback?) {
        if (connectionActive) return
        connectionActive = true
        check(this.callback == null)
        this.callback = callback
        val intent = Intent(context, serviceClass).setAction(Action.SERVICE)
        context.bindService(intent, this, Context.BIND_AUTO_CREATE)
    }

    fun disconnect(context: Context) {
        unregisterCallback()
        if (connectionActive) try {
            context.unbindService(this)
        } catch (_: IllegalArgumentException) {
        }   // ignore
        connectionActive = false
        if (listenForDeath) try {
            binder?.unlinkToDeath(this, 0)
        } catch (_: NoSuchElementException) {
        }
        binder = null
        service = null
        activeService = null
        callback = null
    }
}
