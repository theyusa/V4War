package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.NetworkCapabilities
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.test.TestEngine
import io.nekohasekai.sagernet.bg.test.TestTags
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.diagnostics.DiagnosticDirectConfig
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import io.v4war.mobile.Instance
import io.v4war.mobile.Mobile
import io.v4war.mobile.TestRequest
import io.v4war.mobile.URLTestHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Uses the same native probe lifecycle and result-tag ownership as normal profile tests. No VPN/profile mutation. */
internal object DiagnosticCoreProbe {
    private const val TIMEOUT_MS = 5_000

    private data class Current(val service: VpnService, val running: CoreRuntime.RunningCore, val config: String, val network: Network?)

    private suspend fun current(): Current? = withContext(Dispatchers.Main.immediate) {
        if (DataStore.serviceMode != Key.MODE_VPN) return@withContext null
        val service = DataStore.vpnService ?: return@withContext null
        val running = CoreRuntime.running ?: return@withContext null
        val proxy = service.data.proxy ?: return@withContext null
        if (service.data.state != BaseService.State.Connected || service.trafficBlocked ||
            proxy.profile.id != running.profileId || !proxy.isInitialized() || service.data.idlePaused(running.instance)) return@withContext null
        Current(service, running, proxy.core.coreConfig, SagerNet.connectivity.activeNetwork)
    }

    @Suppress("DEPRECATION")
    private suspend fun directNetwork(): Network? = withContext(Dispatchers.Main.immediate) {
        if (DataStore.baseService != null || DataStore.vpnService != null || CoreRuntime.running != null || DataStore.killSwitch) return@withContext null
        val manager = SagerNet.connectivity
        val network = manager.activeNetwork ?: return@withContext null
        val caps = manager.getNetworkCapabilities(network) ?: return@withContext null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return@withContext null
        if (manager.allNetworks.any { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }) return@withContext null
        network
    }

    fun direct(): DiagnosticProbeResult = exclusive { stopped ->
        val network = directNetwork() ?: return@exclusive blocked("Disconnect the VPN and disable any kill-switch hold before a Direct probe")
        val probe = DiagnosticDirectConfig.generate()
        TestTags.tryHolding(listOf(probe.tag)) {
            if (stopped.get() || directNetwork() != network) return@tryHolding blocked("Network or VPN state changed before Direct probe")
            val request = request(probe.tag).apply { coreConfig = probe.config }
            val result = awaitProbe(null, request, probe.tag, stopped)
            if (directNetwork() != network) result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Network or VPN state changed during Direct probe")
            else result
        } ?: blocked("Another test owns the Direct probe tag")
    }

    fun currentOutbound(): DiagnosticProbeResult = exclusive { stopped ->
        val before = current() ?: return@exclusive blocked("Connect a V4War VPN profile before testing its core outbound")
        val tag = TestTags.ofCurrent(before.config)
        TestTags.tryHolding(listOf(tag, TestTags.CURRENT)) {
            if (stopped.get() || current() != before) return@tryHolding blocked("Running core changed before probe")
            val request = request(tag).apply { testCurrent = true }
            val result = awaitProbe(before.running.instance, request, tag, stopped)
            if (current() != before) result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Running core or network changed during probe")
            else result
        } ?: blocked("Another test owns the current outbound")
    }

    private fun request(tag: String) = TestRequest().apply {
        url = DiagnosticProbeTargets.VPN_HTTPS
        timeoutMs = TIMEOUT_MS
        maxConcurrency = 1
        addOutboundTag(tag)
    }

    private fun exclusive(block: suspend (AtomicBoolean) -> DiagnosticProbeResult): DiagnosticProbeResult = runBlocking {
        val stopped = AtomicBoolean(false)
        TestEngine.tryExclusive(onStop = { stopped.set(true) }) {
            try { block(stopped) } catch (_: Exception) {
                DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native probe could not be prepared")
            }
        } ?: blocked("Another profile test is running")
    }

    private suspend fun awaitProbe(instance: Instance?, request: TestRequest, tag: String, stopped: AtomicBoolean): DiagnosticProbeResult {
        if (stopped.get()) return DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Native probe cancelled before start")
        val done = CompletableDeferred<Unit>()
        val verdict = AtomicReference<DiagnosticProbeResult?>(null)
        Mobile.startURLTest(instance, CoreRuntime.platform, request, object : URLTestHandler {
            override fun onResult(resultTag: String?, latencyMs: Int, error: String?, inconclusive: Boolean) {
                if (resultTag != tag) return
                val result = when {
                    stopped.get() || error == "test aborted" -> DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Native probe cancelled")
                    inconclusive -> DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Physical network changed during native probe", true)
                    !error.isNullOrEmpty() -> DiagnosticProbeResult(DiagnosticStatus.FAIL, "Native HTTPS probe failed", true)
                    latencyMs < 0 -> DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native probe returned no valid latency", true)
                    else -> DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTPS response received through core outbound in $latencyMs ms (HTTP status not checked)", true)
                }
                if (!verdict.compareAndSet(null, result)) verdict.set(DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Duplicate native result"))
            }
            override fun onVPNStatus(tag: String?, connected: Boolean, state: String?, err: String?) = Unit
            override fun onDone() { done.complete(Unit) }
        })
        // OnDone is called after native box cleanup. Keep test ownership until that point.
        done.await()
        val outcome = verdict.get() ?: DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native probe returned no result")
        return if (stopped.get()) outcome.copy(status = DiagnosticStatus.CANCELLED, message = "Native probe cancelled") else outcome
    }

    private fun blocked(message: String) = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, message)
}
