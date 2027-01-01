package io.nekohasekai.sagernet.bg

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.*
import android.widget.Toast
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.appwidget.Widgets
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime
import io.nekohasekai.sagernet.bg.proto.DeferredRuleSets
import io.nekohasekai.sagernet.bg.proto.LocalDnsFailedException
import io.nekohasekai.sagernet.bg.proto.ProxyInstance
import io.nekohasekai.sagernet.bg.proto.RuleSetDownloadFailedException
import io.nekohasekai.sagernet.bg.proto.exitsThroughVpn
import io.nekohasekai.sagernet.bg.proto.urlTestCurrent
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileOrder
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.utils.DefaultNetworkListener
import io.nekohasekai.sagernet.utils.HotspotGatewayAuthException
import io.nekohasekai.sagernet.utils.HotspotGatewayManager
import io.nekohasekai.sagernet.utils.PlatformNotifications
import io.nekohasekai.sagernet.utils.Socks5AuthFailure
import io.nekohasekai.sagernet.utils.WifiStateAccess
import io.v4war.mobile.Instance
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.utils.Util
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class BaseService {

    companion object {
        /**
         * The main core's build, start and close: blocking JNI and database work kept off the main looper, one at a
         * time, so a close never overlaps a start.
         */
        private val coreDispatcher = Executors.newSingleThreadExecutor { Thread(it, "CoreLifecycle") }.asCoroutineDispatcher()
    }

    internal data class StopTransitionDecision(val stopInstead: Boolean, val startInstead: Boolean)

    /**
     * Thread-safe state machine for concurrent stop/start signals arriving while the service is in [State.Stopping].
     * Guarantees [stopRequested] and [startRequested] are mutually exclusive and consumed atomically.
     */
    internal class StopTransitionState {
        private var stopRequested = false
        private var startRequested = false

        @Synchronized
        fun clear() {
            stopRequested = false
            startRequested = false
        }

        @Synchronized
        fun requestStop() {
            stopRequested = true
            startRequested = false
        }

        @Synchronized
        fun requestStart() {
            stopRequested = false
            startRequested = true
        }

        @Synchronized
        fun isStartRequested(): Boolean = startRequested

        @Synchronized
        fun isStopRequested(): Boolean = stopRequested

        @Synchronized
        fun consume(restart: Boolean): StopTransitionDecision {
            val decision = StopTransitionDecision(
                stopInstead = restart && stopRequested,
                startInstead = startRequested,
            )
            stopRequested = false
            startRequested = false
            return decision
        }
    }

    enum class State(
        val canStop: Boolean = false,
        val started: Boolean = false,
        val connected: Boolean = false,
    ) {
        /**
         * Idle state is only used by UI and will never be returned by BaseService.
         */
        Idle, Connecting(true, true, false), Connected(true, true, true), Stopping, Stopped,
    }

    interface ExpectedException

    class Data internal constructor(internal val service: Interface) {
        @Volatile
        var state = State.Stopped
        @Volatile
        var proxy: ProxyInstance? = null
        var notification: ServiceNotification? = null
        var wifiMonitor: WifiStateAccess.Monitor? = null

        // Pause and wake are JNI calls into the core: run them in order and off the main thread.
        private val idleLock = Mutex()
        private val idleRecovery = IdleRecovery<Instance>()

        @Volatile
        private var pausedBox: Instance? = null

        @Volatile
        private var screenOffAtMs: Long = 0L

        /** [box] is paused for device idle. */
        fun idlePaused(box: Instance): Boolean = pausedBox === box

        val receiver = broadcastReceiver { ctx, intent ->
            // Stopped behind the kill switch, only the switch going off matters.
            if (state == State.Stopped && !paused && intent.action != Action.KILL_SWITCH_OFF) return@broadcastReceiver
            when (intent.action) {
                Intent.ACTION_SHUTDOWN -> service.persistStats()
                Action.RELOAD -> if (!paused) service.reload()
                Action.CLOSE -> if (paused) service.endPause() else service.stopRunner()
                Action.RESUME -> if (paused) service.startProxy(NetworkActions.Start.HAND)
                Action.NETWORK_ACTIONS_CHANGED -> networkWatch.recheck()
                Action.SWITCH_NEXT -> service.switchRelative(1)
                Action.SWITCH_PREVIOUS -> service.switchRelative(-1)
                Action.SWITCH_PROFILE -> service.switchProfile(intent.getLongExtra(Action.EXTRA_PROFILE_ID, 0L))
                Action.REFRESH_WIFI_STATE -> {
                    networkWatch.recheck()
                    afterStart { refreshWifiState(ctx) }
                }
                Action.REFRESH_NOTIFICATION -> refreshNotification()
                Action.AUTO_SELECTOR_AUTOMATIC -> AutoSelectorRuntime.releasePin(intent.getLongExtra(Action.EXTRA_PROFILE_ID, 0L))
                Action.KILL_SWITCH_OFF -> {
                    service.killSwitchOff()
                    networkWatch.recheck()
                }
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> afterStart { applyIdleMode() }
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffAtMs = SystemClock.elapsedRealtime()
                }
                Intent.ACTION_SCREEN_ON -> {
                    val offAt = screenOffAtMs
                    screenOffAtMs = 0L
                    if (offAt > 0L) {
                        val elapsedMs = SystemClock.elapsedRealtime() - offAt
                        if (elapsedMs >= 30_000L) {
                            afterStart { recoverFromScreenIdle(elapsedMs / 1000L) }
                        }
                    }
                }

                Action.RESET_UPSTREAM_CONNECTIONS -> afterStart {
                    runOnDefaultDispatcher {
                        proxy?.boxOrNull?.resetNetworkManually()
                        runOnMainDispatcher {
                            Util.collapseStatusBar(ctx)
                            Toast.makeText(ctx, "Reset upstream connections done", Toast.LENGTH_SHORT)
                                .show()
                        }
                    }
                }
            }
        }

        private fun refreshNotification() {
            val shown = notification ?: return
            val running = proxy
            runOnMainDispatcher {
                var oldTitle: String? = null
                val newTitle = running?.let { p ->
                    oldTitle = p.displayProfileName
                    withContext(Dispatchers.IO) { ServiceNotification.genTitle(p.profile) }
                        .also { p.displayProfileName = it }
                }
                if (notification === shown) shown.reloadSettings(oldTitle, newTitle)
            }
        }

        /** Runs [block] once a start in progress is over: the box is never touched while it starts on another thread. */
        private fun afterStart(block: () -> Unit) {
            val job = connectingJob?.takeIf { it.isActive } ?: return block()
            runOnMainDispatcher {
                job.join()
                block()
            }
        }

        var closeReceiverRegistered = false

        val binder = Binder(this)
        @Volatile
        var connectingJob: Job? = null

        /** Synchronized start/stop transition flags while [State.Stopping] is in progress. */
        internal val stopTransition = StopTransitionState()

        var startOrigin = NetworkActions.Start.HAND
        var startedByNetwork = false
        var networkRetries = 0

        fun startsFor(network: Boolean) {
            startedByNetwork = network
            networkRetries = 0
        }

        /** The network that paused the service, as shown; [state] is Stopped then. */
        @Volatile
        var pausedOn = ""
        val paused: Boolean get() = pausedOn.isNotEmpty()

        val networkWatch = NetworkWatch(service)

        fun changeState(s: State, msg: String? = null) {
            if (state == s && msg == null) return
            state = s
            if (s != State.Connecting) binder.finishProgress()
            DataStore.serviceState = s
            binder.stateChanged(s, msg)
            Widgets.push(service as Context)
        }

        /** Reads the idle mode when the job runs, so the last of several quick events always wins. */
        private fun applyIdleMode() = runOnDefaultDispatcher {
            idleLock.withLock {
                val box = proxy?.boxOrNull ?: return@withLock
                if (SagerNet.power.isDeviceIdleMode) {
                    if (pausedBox !== box) {
                        box.pause()
                        pausedBox = box
                    }
                } else if (pausedBox === box) {
                    pausedBox = null
                    box.wake()
                    if (DataStore.wakeResetConnections) {
                        box.resetNetwork()
                        idleRecovery.recordDozeReset(box, SystemClock.elapsedRealtime())
                        Logs.i("Device idle exit: reset upstream connections")
                    }
                    runCatching { PluginProcessGuard.onNetworkChanged() }
                }
            }
        }

        private fun recoverFromScreenIdle(idleSec: Long) = runOnDefaultDispatcher {
            idleLock.withLock {
                val box = proxy?.boxOrNull ?: return@withLock
                val resume = idleRecovery.screenResume(
                    box = box,
                    nowMs = SystemClock.elapsedRealtime(),
                    inDoze = SagerNet.power.isDeviceIdleMode,
                    paused = pausedBox === box,
                    resetEnabled = DataStore.wakeResetConnections,
                )
                if (resume == IdleRecovery.Resume.NONE) return@withLock
                if (pausedBox === box) pausedBox = null
                box.wake()
                if (resume == IdleRecovery.Resume.RESET) {
                    box.resetNetwork()
                    Logs.i("Screen-on recovery after ${idleSec}s: reset upstream connections")
                }
                runCatching { PluginProcessGuard.onNetworkChanged() }
            }
        }

        private fun refreshWifiState(ctx: Context) = runOnDefaultDispatcher {
            val box = proxy?.boxOrNull ?: return@runOnDefaultDispatcher
            if (!box.needWIFIState()) return@runOnDefaultDispatcher
            box.updateWIFIState()
            if (WifiStateAccess.status(ctx) == WifiStateAccess.Status.OK) {
                PlatformNotifications.cancelWifiRulesInactive(ctx)
            }
        }
    }

    class Binder(private var data: Data? = null) : ISagerNetService.Stub(), CoroutineScope,
        AutoCloseable {
        /** Client binder -> connection id: a remote client's callback arrives as a new proxy object on every call. */
        private val callbackIds = ConcurrentHashMap<IBinder, Int>()

        private val callbacks = object : RemoteCallbackList<ISagerNetServiceCallback>() {
            override fun onCallbackDied(callback: ISagerNetServiceCallback?, cookie: Any?) {
                callback?.let { callbackIds.remove(it.asBinder()) }
            }
        }

        override val coroutineContext = Dispatchers.Main.immediate + Job()

        override fun getState(): Int = (data?.state ?: State.Idle).ordinal
        override fun getProfileName(): String = data?.proxy?.displayProfileName ?: "Idle"
        override fun getPausedOn(): String = data?.pausedOn.orEmpty()

        override fun registerCallback(cb: ISagerNetServiceCallback, id: Int) {
            if (id == SagerConnection.CONNECTION_ID_RESTART_BG) {
                data?.service?.stopRunner(false)
                return
            }
            val binder = cb.asBinder()
            synchronized(callbackIds) {
                if (callbackIds.put(binder, id) == null && !callbacks.register(cb)) callbackIds.remove(binder)
            }
            launch {
                if (visible && data?.state == State.Connecting && callbackIds.containsKey(binder)) {
                    latest?.let { runCatching { cb.cbStartProgress(it.title, it.detail, it.percent) } }
                }
            }
        }

        private data class Progress(val title: String, val detail: String, val percent: Int)
        private var latest: Progress? = null
        private var reveal: Job? = null
        private var visible = false

        // Serialize progress and state transitions on Main. Fast starts never show a transient bar.
        fun progress(owner: ProxyInstance, title: String, detail: String, percent: Int, adblockResult: Boolean = false) = launch {
            if (data?.proxy !== owner || data?.state != State.Connecting) return@launch
            val value = Progress(title, detail, percent)
            if (latest == value) return@launch
            latest = value
            // Deliver the summary even if preparation finishes before the reveal timer.
            // Keep the notification delay for fast starts.
            if (adblockResult && !visible) broadcast { it.cbStartProgress(title, detail, percent) }
            if (visible) publishProgress(value)
            else if (reveal == null) reveal = launch {
                delay(450)
                if (data?.proxy === owner && data?.state == State.Connecting) {
                    visible = true
                    latest?.let { publishProgress(it) }
                }
            }
        }

        private suspend fun publishProgress(value: Progress) {
            broadcast { it.cbStartProgress(value.title, value.detail, value.percent) }
            runCatching { data?.notification?.postStartProgress(value.title + " · " + value.detail, value.percent) }
        }

        fun finishProgress() {
            reveal?.cancel()
            reveal = null
            latest = null
            if (visible) {
                visible = false
                val notification = data?.notification
                launch { runCatching { notification?.postStartProgress(null, -1) } }
            }
        }

        private val broadcastMutex = Mutex()

        suspend fun broadcast(work: (ISagerNetServiceCallback) -> Unit) {
            broadcastMutex.withLock {
                val count = callbacks.beginBroadcast()
                try {
                    repeat(count) {
                        try {
                            work(callbacks.getBroadcastItem(it))
                        } catch (_: RemoteException) {
                        } catch (_: Exception) {
                        }
                    }
                } finally {
                    callbacks.finishBroadcast()
                }
            }
        }

        /** [work] for the callbacks registered with [id] only. */
        suspend fun broadcast(id: Int, work: (ISagerNetServiceCallback) -> Unit) =
            broadcast { if (callbackIds[it.asBinder()] == id) work(it) }

        fun hasCallback(id: Int): Boolean = callbackIds.containsValue(id)

        override fun unregisterCallback(cb: ISagerNetServiceCallback) {
            synchronized(callbackIds) {
                callbackIds.remove(cb.asBinder())
                callbacks.unregister(cb)
            }
        }

        override fun resetTraffic(profileIds: LongArray) {
            launch(Dispatchers.Default) {
                data?.proxy?.looper?.resetTraffic(profileIds)
            }
        }

        private val urlTestLock = Any()
        private var urlTestJob: Job? = null
        private val pendingUrlTestRequests = LinkedHashSet<Int>()

        override fun startUrlTest(requestId: Int) {
            val proxy = data?.proxy?.takeIf { it.isInitialized() }
            if (proxy == null) {
                launch(Dispatchers.Default) {
                    broadcast { it.cbUrlTestResult(requestId, -1, "core not started") }
                }
                return
            }
            synchronized(urlTestLock) {
                pendingUrlTestRequests.add(requestId)
                if (urlTestJob?.isActive == true) return
                urlTestJob = launch(Dispatchers.IO) {
                    var latencyMs = -1
                    var errorMsg = ""
                    Logs.i("UrlTest(current) start: profile='${proxy.displayProfileName}' url=${DataStore.testUrl}")
                    val checkStall = DataStore.urlTestCheckStall && proxy.profile.type != "byedpi"
                    val exitsViaVpn = exitsThroughVpn(proxy.profile)
                    suspend fun runProbe(): Int = urlTestCurrent(
                        proxy.box,
                        proxy.core,
                        DataStore.testUrl,
                        DataStore.urlTestTimeoutMs,
                        exitsViaVpn,
                        checkStall,
                    )
                    try {
                        latencyMs = runProbe()
                    } catch (e: CancellationException) {
                        synchronized(urlTestLock) {
                            if (urlTestJob === coroutineContext[Job]) {
                                urlTestJob = null
                                pendingUrlTestRequests.clear()
                            }
                        }
                        throw e
                    } catch (e: Exception) {
                        val firstErr = Protocols.genFriendlyMsg(e.readableMessage)
                        Logs.w("UrlTest(current) first attempt failed ($firstErr); resetting upstream connections and retrying once")
                        runCatching { proxy.box.resetNetworkManually() }
                        try {
                            latencyMs = runProbe()
                            errorMsg = ""
                        } catch (ce: CancellationException) {
                            synchronized(urlTestLock) {
                                if (urlTestJob === coroutineContext[Job]) {
                                    urlTestJob = null
                                    pendingUrlTestRequests.clear()
                                }
                            }
                            throw ce
                        } catch (retryErr: Exception) {
                            latencyMs = -1
                            errorMsg = Protocols.genFriendlyMsg(retryErr.readableMessage)
                        }
                    }
                    if (errorMsg.isEmpty() && latencyMs >= 0) {
                        Logs.i("UrlTest(current) ok: profile='${proxy.displayProfileName}' latency=${latencyMs}ms")
                    } else {
                        Logs.w("UrlTest(current) failed: profile='${proxy.displayProfileName}' error=${errorMsg.ifEmpty { "no result" }}")
                    }
                    while (true) {
                        val requestIds = synchronized(urlTestLock) {
                            if (pendingUrlTestRequests.isEmpty()) {
                                if (urlTestJob === coroutineContext[Job]) urlTestJob = null
                                emptyList()
                            } else {
                                pendingUrlTestRequests.toList().also { pendingUrlTestRequests.clear() }
                            }
                        }
                        if (requestIds.isEmpty()) break
                        for (id in requestIds) {
                            if (id >= 0) broadcast { it.cbUrlTestResult(id, latencyMs, errorMsg) }
                        }
                        if (latencyMs > 0) {
                            TileService.requestSync(SagerNet.application)
                            Widgets.onLatency(SagerNet.application, proxy.profile, latencyMs)
                        }
                    }
                }
            }
        }

        fun cancelUrlTest() {
            val job = synchronized(urlTestLock) {
                pendingUrlTestRequests.clear()
                urlTestJob.also { urlTestJob = null }
            }
            job?.cancel()
        }

        /**
         * Instance.updateRuleSets (core/internal/rulesets UpdateAll): every remote rule-set of the running instance,
         * at most 5 at a time within 60 s. Arrives on a binder thread, so blocking that long is fine.
         */
        override fun updateRuleSets(): String = try {
            val box = data?.takeIf { it.state.connected }?.proxy?.boxOrNull
            if (box == null) {
                ruleSetUpdateJson(0, "not running")
            } else {
                val update = box.updateRuleSets()
                ruleSetUpdateJson(update.updated, update.error ?: "")
            }
        } catch (e: Throwable) {
            ruleSetUpdateJson(0, e.readableMessage)
        }

        private fun ruleSetUpdateJson(updated: Int, error: String): String =
            jsonObjectOf("updated" to updated, "error" to error).toCompact()

        override fun vpnAuthState(): String = VpnAuthRuntime.stateJson()

        override fun submitVpnChallenge(tag: String?, id: String?, answerJson: String?): String =
            VpnAuthRuntime.submit(tag.orEmpty(), id.orEmpty(), answerJson.orEmpty())

        override fun cancelVpnChallenge(tag: String?, id: String?): String =
            VpnAuthRuntime.cancel(tag.orEmpty(), id.orEmpty())

        fun uiForeground() = hasCallback(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND) ||
            hasCallback(SagerConnection.CONNECTION_ID_VPN_AUTH)

        fun vpnAuthChanged(json: String) = launch { broadcast { it.cbVpnAuthUpdate(json) } }

        override fun autoSelectorStatus(withMembers: Boolean): String = AutoSelectorRuntime.statusJson(withMembers)

        override fun autoSelectorRecheck() = AutoSelectorRuntime.recheck()

        override fun autoSelectorSelect(memberProfileId: Long) = AutoSelectorRuntime.select(memberProfileId)

        override fun setConnectionHistory(minutes: Int, limit: Int, clear: Boolean): Boolean {
            val box = data?.proxy?.boxOrNull ?: return data?.state == State.Stopped
            return box.setConnectionHistory(minutes, limit, clear)
        }

        override fun liveStats(session: Long, afterSerial: Long): LiveStatsBatch = LiveStatsRecorder.batch(session, afterSerial)

        override fun reloadAdBlock(enabled: Boolean) {
            launch(Dispatchers.IO) {
                AdBlockController.syncFromBinder(SagerNet.application, enabled)
            }
        }

        override fun clearAdBlockStats() {
            launch(Dispatchers.IO) {
                AdBlockController.clearStatsFromBinder(SagerNet.application)
            }
        }

        fun selectionChanged(id: Long) = launch { broadcast { it.cbSelectorUpdate(id) } }

        fun stateChanged(s: State, msg: String?) = launch {
            val profileName = profileName
            broadcast { it.stateChanged(s.ordinal, profileName, msg) }
            TileService.requestSync(SagerNet.application)
        }

        override fun close() {
            cancelUrlTest()
            callbacks.kill()
            callbackIds.clear()
            cancel()
            data = null
        }
    }

    interface Interface {
        val data: Data
        val tag: String
        fun createNotification(profileName: String): ServiceNotification

        fun onBind(intent: Intent): IBinder? =
            if (intent.action == Action.SERVICE) data.binder else null

        /** The kill switch's tunnel is up (VpnService). */
        val trafficBlocked: Boolean get() = false

        /** A stop now would leave the kill switch's tunnel up. */
        fun keepsBlock(): Boolean = false

        /** VpnService puts the kill switch's tunnel up for the start; any other service ends a hold of it. */
        /** A network may pause this service: nothing holds the traffic while it is stopped. */
        val canPause: Boolean get() = !KillSwitch.enabled

        fun killSwitchBeforeStart() {
            KillSwitch.holder?.endBlock()
        }

        /** The kill switch was turned off, in the settings or from the notification. */
        fun killSwitchOff() {
            DataStore.killSwitch = false
        }

        fun reload() {
            if (DataStore.selectedProxy == 0L) {
                stopRunner(false, (this as Context).getString(R.string.profile_empty))
                return
            }
            val s = data.state
            when {
                s == State.Stopped -> startRunner()
                s.canStop -> {
                    data.startsFor(network = false)
                    AutoSelectorRuntime.restart(this) { stopRunner(true) }
                }
                else -> Logs.w("Illegal state $s when invoking use")
            }
        }

        /** Runs [id] instead of the current profile, staying in the foreground; the running profile is left alone. */
        fun switchProfile(id: Long) {
            if (id <= 0L) return
            DataStore.selectedProxy = id
            val s = data.state
            if (s.canStop && data.proxy?.profile?.id == id) return
            data.binder.selectionChanged(id)
            data.startsFor(network = false)
            // While stopping, a restart in flight starts whatever is selected once the old core is gone.
            if (s.canStop) AutoSelectorRuntime.restart(this) { stopRunner(true) } else Widgets.push(this as Context)
        }

        /** The neighbour [step] away in the group of the selected profile, wrapping around. */
        fun switchRelative(step: Int) {
            val current = DataStore.selectedProxy.takeIf { it > 0L } ?: data.proxy?.profile?.id ?: return
            val target = ProfileOrder.neighbour(current, step) ?: return
            switchProfile(target.id)
        }

        suspend fun startProcesses() {
            data.proxy!!.launch()
        }

        fun startRunner() {
            this as Context
            val intent = Intent(this, javaClass).putExtra(Action.EXTRA_START, NetworkActions.Start.RESTART.name)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        }

        suspend fun killProcesses(): Throwable? {
            val proxy = data.proxy
            val serviceId = Integer.toHexString(System.identityHashCode(data))
            val proxyId = proxy?.let { Integer.toHexString(System.identityHashCode(it)) } ?: "none"
            var cleanupError: Throwable? = null
            fun recordCleanupFailure(stage: String, error: Throwable) {
                if (cleanupError == null) {
                    cleanupError = error
                } else if (cleanupError !== error) {
                    cleanupError?.addSuppressed(error)
                }
                Logs.w(
                    "ServiceLifecycleTrace serviceId=$serviceId proxyId=$proxyId " +
                        "profileId=${proxy?.profile?.id ?: -1L} stage=$stage failed " +
                        "type=${error.javaClass.name} message=${error.message}"
                )
            }
            Logs.i(
                "ServiceLifecycleTrace serviceId=$serviceId proxyId=$proxyId " +
                    "profileId=${proxy?.profile?.id ?: -1L} stage=kill begin"
            )
            try {
                data.wifiMonitor?.stop()
            } catch (error: Throwable) {
                recordCleanupFailure("wifi-monitor-stop", error)
            } finally {
                data.wifiMonitor = null
            }

            // The hotspot gateway monitor (network callback + pending check) is released with the runner; a restart
            // re-arms it in preInit().
            HotspotGatewayManager.stopServiceMonitor()

            data.binder.cancelUrlTest()
            try {
                if (proxy != null) withContext(coreDispatcher) { proxy.close() }
                Logs.i(
                    "ServiceLifecycleTrace serviceId=$serviceId proxyId=$proxyId " +
                        "profileId=${proxy?.profile?.id ?: -1L} stage=proxy-close success"
                )
            } catch (error: Throwable) {
                recordCleanupFailure("proxy-close", error)
            }

            try {
                wakeLock?.let { if (it.isHeld) it.release() }
            } catch (error: Throwable) {
                recordCleanupFailure("wake-lock-release", error)
            } finally {
                wakeLock = null
            }

            try {
                DefaultNetworkListener.stop(this)
            } catch (error: Throwable) {
                recordCleanupFailure("network-listener-stop", error)
            }

            Logs.i(
                "ServiceLifecycleTrace serviceId=$serviceId proxyId=$proxyId " +
                    "profileId=${proxy?.profile?.id ?: -1L} stage=kill done " +
                    "hasCleanupError=${cleanupError != null}"
            )
            return cleanupError
        }

        /**
         * A restart keeps the service, its notification and the receiver: the new core starts in place, so a switch
         * from the notification or a widget never needs another foreground-service start from the background.
         */
        fun stopRunner(restart: Boolean = false, msg: String? = null, pausing: Boolean = false) {
            val serviceId = Integer.toHexString(System.identityHashCode(data))
            val proxy = data.proxy
            val proxyId = proxy?.let { Integer.toHexString(System.identityHashCode(it)) } ?: "none"
            val caller = Thread.currentThread().stackTrace.firstOrNull { frame ->
                frame.className != Thread::class.java.name && frame.methodName != "stopRunner"
            }?.let { frame -> "${frame.className}.${frame.methodName}:${frame.lineNumber}" }
                ?: "unknown"
            Logs.i(
                "ServiceStopTrace serviceId=$serviceId proxyId=$proxyId restart=$restart " +
                    "state=${data.state} profileId=${proxy?.profile?.id ?: -1L} " +
                    "hasMessage=${msg != null} caller=$caller"
            )
            if (data.state == State.Stopping) {
                // the old core now closes off the main thread, so a Stop can arrive in the middle of a restart
                if (!restart) {
                    data.stopTransition.requestStop()
                }
                Logs.i(
                    "ServiceStopTrace serviceId=$serviceId proxyId=$proxyId " +
                        "stage=ignored-already-stopping"
                )
                return
            }
            this as Service

            data.stopTransition.clear()
            leavePause()
            data.changeState(State.Stopping)
            val originalMessage = msg

            runOnMainDispatcher {
                var cleanupError: Throwable? = null
                fun recordCleanupFailure(stage: String, error: Throwable) {
                    if (cleanupError == null) {
                        cleanupError = error
                    } else if (cleanupError !== error) {
                        cleanupError?.addSuppressed(error)
                    }
                    Logs.w(
                        "ServiceStopTrace serviceId=$serviceId proxyId=$proxyId " +
                            "stage=$stage failed type=${error.javaClass.name} " +
                            "message=${error.message}"
                    )
                }

                try {
                    data.connectingJob?.cancelAndJoin() // ensure stop connecting first
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    recordCleanupFailure("connecting-job-cancel", error)
                } finally {
                    data.connectingJob = null
                }

                // A start that already came in keeps the notification too, so it needs no second startForeground; so
                // does a stop behind the kill switch, whose service stays.
                val switching = restart || data.stopTransition.isStartRequested()
                val keepNotification = (switching || keepsBlock()) && data.notification != null
                if (keepNotification) {
                    if (switching && !pausing) try {
                        data.notification?.postNotificationTitle(getString(R.string.notification_switching))
                    } catch (error: Throwable) {
                        recordCleanupFailure("notification-title", error)
                    }
                } else {
                    try {
                        data.notification?.destroy()
                    } catch (error: Throwable) {
                        recordCleanupFailure("notification-destroy", error)
                    } finally {
                        data.notification = null
                    }
                }

                try {
                    killProcesses()?.let { recordCleanupFailure("process-cleanup", it) }
                } catch (error: Throwable) {
                    recordCleanupFailure("process-cleanup-boundary", error)
                }

                val (stopInstead, startInstead) = data.stopTransition.consume(restart)
                val finishRestart = restart && !stopInstead
                // A start asked for meanwhile runs in place: on the kept notification or on the one it put up itself.
                val startInPlace = startInstead || (finishRestart && data.notification != null)

                // Behind the kill switch the notification and the receiver stay until the switch goes off.
                if (!startInPlace && !trafficBlocked) {
                    try {
                        data.notification?.destroy()
                    } catch (error: Throwable) {
                        recordCleanupFailure("notification-destroy", error)
                    } finally {
                        data.notification = null
                    }
                    if (!finishRestart) {
                        if (DataStore.baseService === this@Interface) DataStore.baseService = null
                        if (DataStore.vpnService === this@Interface) DataStore.vpnService = null
                    }
                    try {
                        if (data.closeReceiverRegistered) {
                            unregisterReceiver(data.receiver)
                        }
                    } catch (error: Throwable) {
                        recordCleanupFailure("receiver-unregister", error)
                    } finally {
                        data.closeReceiverRegistered = false
                    }
                }
                if (!startInPlace) PlatformNotifications.cancelWifiRulesInactive(this@Interface)
                if (!startInPlace && !finishRestart) data.networkWatch.stop()
                data.proxy = null

                cleanupError?.let { error ->
                    Logs.w(
                        "ServiceStopTrace serviceId=$serviceId proxyId=$proxyId " +
                            "stage=cleanup failed type=${error.javaClass.name} " +
                            "message=${error.message} suppressed=${error.suppressed.size} " +
                            "originalMessagePreserved=${originalMessage != null}"
                    )
                }

                try {
                    data.changeState(State.Stopped, originalMessage)
                } catch (error: Throwable) {
                    recordCleanupFailure("state-stopped", error)
                }
                Logs.i(
                    "ServiceStopTrace serviceId=$serviceId proxyId=$proxyId " +
                        "stage=stopped restart=$restart startInstead=$startInstead hasCleanupError=${cleanupError != null}"
                )
                if (!finishRestart) {
                    DeferredRuleSets.serviceStopped()
                    AutoSelectorRuntime.serviceStopped()
                    if (!startInPlace) {
                        runCatching { PluginProcessGuard.stopAll() }
                    }
                }

                try {
                    when {
                        startInPlace -> startProxy(if (startInstead) data.startOrigin else NetworkActions.Start.RESTART)
                        finishRestart -> startRunner()
                        trafficBlocked -> holdBlocked()
                        else -> stopSelf() // stop the service if nothing has bound to it
                    }
                } catch (error: Throwable) {
                    recordCleanupFailure("service-finish", error)
                    if (startInPlace) {
                        failRunner("${getString(R.string.service_failed)} ${error.readableMessage}")
                    }
                }
            }
        }

        /** Stopped behind the kill switch: the service stays in the foreground, its notification says so. */
        private suspend fun holdBlocked() {
            val notification = data.notification ?: createNotification("").also { data.notification = it }
            notification.postBlocking()
        }

        /** The network or the list changed: pauses, resumes, switches, or leaves things as they are. Main thread. */
        fun followNetwork() {
            val data = data
            val paused = data.paused
            if (!paused && !data.state.canStop) return
            val origin = if (paused) NetworkActions.Start.NETWORK else NetworkActions.Start.RESTART
            val decision = NetworkActions.decide(this, origin)
            if (decision != null && (decision.network.isNotEmpty() || !NetworkActions.inUse || paused && !canPause)) {
                if (paused) return startProxy(NetworkActions.Start.NETWORK)
                if (decision.pause) return stopRunner(true, pausing = true)
                if (NetworkActions.commit(decision)) {
                    data.binder.selectionChanged(decision.selected)
                    if (data.proxy?.profile?.id != decision.selected) AutoSelectorRuntime.restart(this) {
                        data.startsFor(network = true)
                        stopRunner(true)
                    }
                }
            }
            data.networkWatch.sync()
        }

        /** Stopped on [network] but still in the foreground: Android lets no VPN start from the background. */
        private fun pauseOn(network: String) {
            this as Context
            val data = data
            DataStore.baseService = null
            BootReceiver.enabled = DataStore.rememberEnable
            listenForActions()
            clearServiceError()
            PlatformNotifications.cancelWifiRulesInactive(this)
            DeferredRuleSets.serviceStopped()
            AutoSelectorRuntime.serviceStopped()
            NetworkActions.holder = this
            val name = NetworkActions.nameOf(this, network)
            val title = getString(R.string.network_actions_paused, name)
            val notification = data.notification ?: createNotification(title).also { data.notification = it }
            runOnMainDispatcher { notification.postPaused(title) }
            data.networkWatch.sync()
            if (data.pausedOn == name) return
            data.pausedOn = name
            data.binder.stateChanged(State.Stopped, null)
            Widgets.push(this)
        }

        private fun leavePause() {
            data.pausedOn = ""
            if (NetworkActions.holder === this) NetworkActions.holder = null
        }

        /** The user stops a paused service, or another one starts. Main thread. */
        fun endPause() {
            if (!data.paused) return
            leavePause()
            standDown()
            data.binder.stateChanged(State.Stopped, null)
        }

        /** What a stopped service still kept goes, and so does the service. Main thread. */
        fun standDown() {
            this as Service
            data.networkWatch.stop()
            data.notification?.destroy()
            data.notification = null
            if (data.closeReceiverRegistered) {
                runCatching { unregisterReceiver(data.receiver) }
                data.closeReceiverRegistered = false
            }
            stopSelf()
        }

        /**
         * A start that failed: MainActivity keeps showing [message] until the next start, also on a later visit, and
         * offers the DNS settings with it when [dnsSettings], the Xray geo asset settings when [geoSettings], a start
         * without the rule-sets when [ruleSets].
         */
        fun failRunner(message: String, dnsSettings: Boolean = false, geoSettings: Boolean = false, ruleSets: Boolean = false) {
            if (data.state != State.Stopping) {
                if (data.startedByNetwork && data.networkRetries < 3) {
                    data.networkRetries++
                    return stopRunner(true)
                }
                DataStore.serviceError = message
                DataStore.serviceErrorDns = dnsSettings
                DataStore.serviceErrorGeo = geoSettings
                DataStore.serviceErrorRuleSets = ruleSets
                if (data.startedByNetwork) PlatformNotifications.networkStartFailed(this as Context)
            }
            stopRunner(false, message)
        }

        /**
         * The EN/TR text of a refused hotspot start check ([HotspotGatewayAuthException]), handed to [failRunner].
         * A protocol, timeout or IO problem is deliberately not worded as a wrong password - it is a gateway problem.
         */
        private fun hotspotAuthMessage(reason: Socks5AuthFailure): String {
            this as Context
            return when (reason) {
                Socks5AuthFailure.AUTH_FAILED -> getString(R.string.hotspot_gateway_auth_failed)
                Socks5AuthFailure.UNSUPPORTED_AUTH -> getString(R.string.hotspot_gateway_auth_unsupported)
                Socks5AuthFailure.INVALID_CREDENTIALS -> getString(R.string.hotspot_gateway_auth_invalid_credentials)
                Socks5AuthFailure.CREDENTIALS_NOT_ENFORCED -> getString(R.string.hotspot_gateway_auth_not_enforced)
                Socks5AuthFailure.NOT_FOUND -> getString(R.string.hotspot_gateway_auth_not_found)
                else -> getString(R.string.hotspot_gateway_auth_gateway)
            }
        }

        fun persistStats() {
            // TODO NEW save app stats?
        }

        // networks
        var upstreamInterfaceName: String?

        suspend fun preInit() {
            withContext(Dispatchers.IO) {
                DataStore.initGlobal()
            }
            // Tracks the underlying network for VpnService.setUnderlyingNetworks only; the
            // "reset on network change" switch is applied by NativeInterface's monitor callback.
            DefaultNetworkListener.start(this) { network ->
                if (network == null) {
                    SagerNet.underlyingNetwork = null
                    DataStore.vpnService?.updateUnderlyingNetwork()
                    return@start
                }
                SagerNet.connectivity.getLinkProperties(network)?.also { link ->
                    SagerNet.underlyingNetwork = network
                    DataStore.vpnService?.updateUnderlyingNetwork()
                    val oldName = upstreamInterfaceName
                    if (oldName != link.interfaceName) {
                        Logs.d("Network changed: $oldName -> ${link.interfaceName}")
                        upstreamInterfaceName = link.interfaceName
                        runCatching { PluginProcessGuard.onNetworkChanged() }
                    }
                }
            }
            // The `:bg` process monitors the Wi-Fi gateway for its own lifetime: a restart re-arms it here, while
            // the main process keeps its own monitor for the settings screen.
            HotspotGatewayManager.startServiceMonitor()
        }

        var wakeLock: android.os.PowerManager.WakeLock?
        fun acquireWakeLock()

        suspend fun lateInit() {
            runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
            wakeLock = null
            if (DataStore.acquireWakeLock) {
                runCatching { acquireWakeLock() }.onFailure { Logs.w("acquireWakeLock failed", it) }
            }
            data.notification?.postConnected()
        }

        /** Wi-Fi rules (route, DNS or rule-set ones) need location access and a fresh Wi-Fi state on roaming. */
        fun watchWifiRules(proxy: ProxyInstance) {
            this as Context
            val box = proxy.boxOrNull ?: return
            if (!box.needWIFIState()) {
                PlatformNotifications.cancelWifiRulesInactive(this)
                return
            }
            data.wifiMonitor = WifiStateAccess.Monitor(this) { box.updateWIFIState() }.also { it.start() }
            if (WifiStateAccess.status(this) == WifiStateAccess.Status.OK) {
                PlatformNotifications.cancelWifiRulesInactive(this)
            } else {
                PlatformNotifications.wifiRulesInactive(this)
            }
        }

        /** Always-on VPN starts the service by itself; without a profile it can only explain why nothing connects. */
        fun onNoProfile() {}

        fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            DataStore.baseService = this

            when (data.state) {
                State.Stopped -> startProxy(NetworkActions.originOf(intent))
                // startForeground now, as this start requires; the stop then ends in a start instead of stopSelf.
                State.Stopping -> {
                    if (data.notification == null) {
                        val title = SagerDatabase.proxyDao.getById(DataStore.selectedProxy)?.let(ServiceNotification::genTitle) ?: ""
                        data.notification = createNotification(title)
                    }
                    data.stopTransition.requestStart()
                    data.startOrigin = NetworkActions.originOf(intent)
                }
                else -> {}
            }
            return Service.START_NOT_STICKY
        }

        /**
         * Starts the selected profile, or what Actions by network makes of that; the notification and the receiver of a
         * restart or a pause are reused.
         */
        fun startProxy(origin: NetworkActions.Start = NetworkActions.Start.HAND) {
            DataStore.baseService = this
            val data = data
            this as Context
            if (origin != NetworkActions.Start.RESTART) data.startsFor(network = origin == NetworkActions.Start.NETWORK)
            PlatformNotifications.cancelNetworkStartFailed(this)
            NetworkActions.holder?.takeIf { it !== this }?.endPause()
            val decision = NetworkActions.decide(this, origin)
            if (decision != null && NetworkActions.commit(decision)) data.binder.selectionChanged(decision.selected)
            if (decision?.pause == true) return pauseOn(decision.network)
            leavePause()
            data.networkWatch.sync()

            val profile = SagerDatabase.proxyDao.getById(DataStore.selectedProxy)
            if (profile == null) { // gracefully shutdown: https://stackoverflow.com/q/47337857/2245107
                if (data.notification == null) data.notification = createNotification("")
                onNoProfile()
                if (data.startedByNetwork) PlatformNotifications.networkStartFailed(this)
                stopRunner(false, getString(R.string.profile_empty))
                return
            }
            PlatformNotifications.cancelAlwaysOnNoProfile(this)

            val proxy = ProxyInstance(profile, this)
            proxy.deferRuleSets = DeferredRuleSets.consume() || DataStore.rulesetDownloadAfterVpn
            data.proxy = proxy
            BootReceiver.enabled = DataStore.rememberEnable
            listenForActions()
            clearServiceError()
            // Before this start's notification: a VpnService held by the kill switch shares its id and removes it.
            killSwitchBeforeStart()
            data.changeState(State.Connecting)
            // startForeground before anything can stop the service (see the link above).
            val title = ServiceNotification.genTitle(profile)
            val notification = data.notification
            if (notification == null) {
                data.notification = createNotification(title)
            } else {
                runOnMainDispatcher { notification.refresh(title) }
            }
            data.connectingJob = CoroutineScope(Dispatchers.Main).launch {
                try {
                    kotlinx.coroutines.delay(data.networkRetries * 5000L)
                    preInit()
                    withContext(coreDispatcher) { proxy.init() }
                    DataStore.currentProfile = profile.id
                    DataStore.runningProfiles = proxy.config.involvedProfileIds.map { it.toString() }
                    DataStore.runningRouteId = proxy.routeId

                    withContext(coreDispatcher) { startProcesses() }
                    data.changeState(State.Connected)
                    data.startsFor(network = false)
                    if (profile.type != io.nekohasekai.sagernet.bg.autoselector.AutoSelectorProfiles.TYPE &&
                        Widgets.hasWidgets(SagerNet.application)
                    ) {
                        runCatching { data.binder.startUrlTest(-1) }
                    }
                    withContext(Dispatchers.IO) {
                        try {
                            val used = profile.id.toString()
                            DataStore.recentProfiles = (listOf(used) + DataStore.recentProfiles).distinct().take(12)
                        } catch (e: android.database.sqlite.SQLiteException) {
                            // History is optional and must not tear down an established tunnel.
                            Logs.w(e)
                        }
                    }
                    runCatching { watchWifiRules(proxy) }.onFailure { Logs.w(it) }

                    lateInit()
                } catch (_: CancellationException) { // if the job was cancelled, it is canceller's responsibility to call stopRunner
                } catch (_: UnknownHostException) {
                    failRunner(getString(R.string.invalid_server))
                } catch (exc: LocalDnsFailedException) {
                    failRunner(
                        if (exc.servers.isEmpty()) getString(R.string.local_dns_failed_system)
                        else getString(R.string.local_dns_failed, exc.servers),
                        dnsSettings = true,
                    )
                } catch (exc: RuleSetDownloadFailedException) {
                    if (!proxy.deferRuleSets) {
                        Logs.w("rule-set download failed before VPN start (${exc.readableMessage}); retrying with deferred proxy download")
                        DataStore.startWithoutRuleSets = System.currentTimeMillis()
                        stopRunner(restart = true)
                    } else {
                        failRunner(
                            getString(R.string.rule_set_deferred_failed, DeferredRuleSets.describe(exc.readableMessage)),
                            ruleSets = true,
                        )
                    }
                } catch (exc: XrayGeoAssets.DownloadException) {
                    failRunner(
                        if (exc.fetchable) getString(R.string.xray_geo_start_download_failed, exc.readableMessage)
                        else exc.readableMessage,
                        geoSettings = true,
                    )
                } catch (exc: HotspotGatewayAuthException) {
                    // The managed profile's own start check refused the credential (or the method): an EN/TR message
                    // through the normal failure path - no reload loop, no generic "service failed" text.
                    failRunner(hotspotAuthMessage(exc.reason))
                } catch (exc: Throwable) {
                    // gomobile surfaces Go errors as go.Universe$proxyerror: message only, no stack worth logging
                    if (exc.javaClass.name.endsWith("proxyerror")) {
                        Logs.w(exc.readableMessage)
                    } else {
                        Logs.w(exc)
                    }
                    val geoFailure = XrayGeoAssets.describeFailure(exc.readableMessage, profile.displayName())
                    if (geoFailure != null) {
                        failRunner(geoFailure, geoSettings = true)
                    } else {
                        failRunner("${getString(R.string.service_failed)} ${exc.readableMessage}")
                    }
                } finally {
                    data.connectingJob = null
                }
            }
        }

        private fun listenForActions() {
            if (data.closeReceiverRegistered) return
            this as Context
            val filter = IntentFilter().apply {
                addAction(Action.RELOAD)
                addAction(Intent.ACTION_SHUTDOWN)
                addAction(Action.CLOSE)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Action.RESET_UPSTREAM_CONNECTIONS)
                addAction(Action.SWITCH_NEXT)
                addAction(Action.SWITCH_PREVIOUS)
                addAction(Action.SWITCH_PROFILE)
                addAction(Action.REFRESH_WIFI_STATE)
                addAction(Action.REFRESH_NOTIFICATION)
                addAction(Action.AUTO_SELECTOR_AUTOMATIC)
                addAction(Action.KILL_SWITCH_OFF)
                addAction(Action.RESUME)
                addAction(Action.NETWORK_ACTIONS_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    data.receiver,
                    filter,
                    "$packageName.SERVICE",
                    null,
                    Context.RECEIVER_EXPORTED
                )
            } else {
                registerReceiver(
                    data.receiver,
                    filter,
                    "$packageName.SERVICE",
                    null
                )
            }
            data.closeReceiverRegistered = true
        }

        private fun clearServiceError() {
            if (DataStore.serviceError.isEmpty()) return
            DataStore.serviceError = ""
            DataStore.serviceErrorDns = false
            DataStore.serviceErrorGeo = false
            DataStore.serviceErrorRuleSets = false
        }
    }

}
