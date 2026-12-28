package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.NetworkCapabilities
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.test.TestEngine
import io.nekohasekai.sagernet.bg.test.TestTags
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.bg.proto.CoreConfigs
import io.nekohasekai.sagernet.bg.test.collectPluginOutbounds
import io.nekohasekai.sagernet.outbound.config.PortLease
import io.nekohasekai.sagernet.diagnostics.DiagnosticProfileTarget
import io.nekohasekai.sagernet.diagnostics.DiagnosticProfileProbeConfig
import io.nekohasekai.sagernet.diagnostics.DiagnosticDirectDoq
import io.nekohasekai.sagernet.diagnostics.DiagnosticDirectConfig
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import io.v4war.mobile.Instance
import io.v4war.mobile.Mobile
import io.v4war.mobile.ResolveRequest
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

    fun direct(shouldStop: () -> Boolean): DiagnosticProbeResult = exclusive { stopped ->
        if (stopped.get() || shouldStop()) return@exclusive cancelled(false)
        val network = directNetwork() ?: return@exclusive blocked("Disconnect the VPN and disable any kill-switch hold before a Direct probe")
        val probe = DiagnosticDirectConfig.generate()
        TestTags.tryHolding(listOf(probe.tag)) {
            if (directNetwork() != network) return@tryHolding blocked("Network or VPN state changed before Direct probe")
            val request = request(probe.tag).apply { coreConfig = probe.config }
            val result = awaitProbe(null, request, probe.tag, stopped, shouldStop)
            if (result.status != DiagnosticStatus.CANCELLED && directNetwork() != network) result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Network or VPN state changed during Direct probe")
            else result
        } ?: blocked("Another test owns the Direct probe tag")
    }

    /** ResolveDomains uses the private box's sole QUIC transport, not the system resolver or running VPN. */
    fun directDoq(shouldStop: () -> Boolean): DiagnosticProbeResult = exclusive { stopped ->
        fun cancelled(attempted: Boolean) = DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Native DoQ lookup cancelled", attempted)
        if (stopped.get() || shouldStop()) return@exclusive cancelled(false)
        val network = directNetwork() ?: return@exclusive blocked("Disconnect VPN and disable any kill-switch hold before Direct DoQ")
        val config = DiagnosticDirectDoq.config()
        if (runCatching { Mobile.checkConfig(config) }.isFailure) return@exclusive blocked("Native core does not accept isolated DoQ configuration")
        if (stopped.get() || shouldStop()) return@exclusive cancelled(false)
        if (directNetwork() != network) return@exclusive blocked("Network or VPN state changed before DoQ lookup")
        val result = try {
            val request = ResolveRequest().apply {
                coreConfig = config
                addDomain(DiagnosticProbeTargets.VPN_DNS_HOST)
            }
            val results = Mobile.resolveDomains(null, CoreRuntime.platform, request)
            if (!results.hasNext()) DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native DoQ returned no result", true)
            else {
                val answer = results.next()
                val addresses = answer.addresses()
                val values = ArrayList<String>()
                while (addresses.hasNext() && values.size <= DiagnosticDirectDoq.MAX_ANSWERS) values.add(addresses.next())
                if (results.hasNext()) DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Unexpected native DoQ result count", true)
                else DiagnosticDirectDoq.response(answer.domain.orEmpty(), !answer.error.isNullOrEmpty(), values)
            }
        } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Isolated native DoQ lookup unavailable", true) }
        // Synchronous native resolve closes its box before returning. Do not give up ownership on cancellation.
        if (stopped.get() || shouldStop()) cancelled(true)
        else if (result.status != DiagnosticStatus.CANCELLED && directNetwork() != network) result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Network or VPN state changed during DoQ lookup")
        else result
    }

    /** Uses the normal test generator, not a service start or a change to the selected profile. */
    fun profile(profileId: Long, profileStamp: String, requireSelected: Boolean, shouldStop: () -> Boolean): DiagnosticProbeResult = exclusive { stopped ->
        if (stopped.get() || shouldStop()) return@exclusive cancelled(false)
        val target = runCatching { DiagnosticProfileTarget(profileId, profileStamp) }.getOrNull()
            ?: return@exclusive blocked("Profile authorization is unavailable")
        fun matches(): Boolean {
            if (requireSelected && DataStore.selectedProxy != target.id) return false
            val row = SagerDatabase.proxyDao.getById(target.id) ?: return false
            return DiagnosticProfileTarget.stamp(row.id, row.groupId, row.type, row.outboundJson) == target.stamp
        }
        if (!matches()) return@exclusive blocked("Authorized profile changed or is unavailable")
        val network = directNetwork() ?: return@exclusive blocked("Disconnect the VPN and disable any kill-switch hold before a selected profile probe")

        if (collectPluginOutbounds(listOf(profileId)).isNotEmpty()) return@exclusive blocked("External plugin profiles require the regular profile test")
        PortLease().use { ports ->
            val generated = CoreConfigs.buildTest(listOf(profileId), ports)
            val prepared = DiagnosticProfileProbeConfig.prepare(generated, profileId, ports.ports.toSet())
                ?: return@exclusive blocked("Profile needs unsupported runtime services or unsafe listeners")
            if (prepared.xray != null) {
                val assets = XrayGeoAssets.needed(listOf(prepared.xray))
                if (!DiagnosticProfileProbeConfig.supportedGeoAssets(assets) || XrayGeoAssets.missing(assets).isNotEmpty()) {
                    return@exclusive blocked("Xray probe requires installed standard geo assets")
                }
            }
            val tag = prepared.tag
            TestTags.tryHolding(listOf(tag)) {
                if (directNetwork() != network || !matches()) return@tryHolding blocked("Network or profile changed before probe")
                val request = request(tag).apply {
                    coreConfig = prepared.core
                    needXray = prepared.xray != null
                    xrayConfig = prepared.xray.orEmpty()
                    xrayOutboundDNSStrategy = prepared.xrayDnsStrategy
                }
                val outcome = awaitProbe(null, request, tag, stopped, shouldStop)
                val engine = if (prepared.xray != null) "Xray bridge" else "sing-box"
                val result = outcome.copy(message = "$engine: ${outcome.message}")
                if (result.status != DiagnosticStatus.CANCELLED && (directNetwork() != network || !matches())) {
                    result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Network or profile changed during probe")
                } else result
            } ?: blocked("Another test owns the selected profile outbound")
        }
    }

    fun currentOutbound(shouldStop: () -> Boolean): DiagnosticProbeResult = exclusive { stopped ->
        if (stopped.get() || shouldStop()) return@exclusive cancelled(false)
        val before = current() ?: return@exclusive blocked("Connect a V4War VPN profile before testing its core outbound")
        val tag = TestTags.ofCurrent(before.config)
        TestTags.tryHolding(listOf(tag, TestTags.CURRENT)) {
            if (current() != before) return@tryHolding blocked("Running core changed before probe")
            val request = request(tag).apply { testCurrent = true }
            val result = awaitProbe(before.running.instance, request, tag, stopped, shouldStop)
            if (result.status != DiagnosticStatus.CANCELLED && current() != before) result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "Running core or network changed during probe")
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

    private suspend fun awaitProbe(instance: Instance?, request: TestRequest, tag: String, stopped: AtomicBoolean, shouldStop: () -> Boolean): DiagnosticProbeResult {
        if (stopped.get() || shouldStop()) return cancelled(false)
        val done = CompletableDeferred<Unit>()
        val verdict = AtomicReference<DiagnosticProbeResult?>(null)
        Mobile.startURLTest(instance, CoreRuntime.platform, request, object : URLTestHandler {
            override fun onResult(resultTag: String?, latencyMs: Int, error: String?, inconclusive: Boolean) {
                if (resultTag != tag) return
                val result = when {
                    stopped.get() || shouldStop() || error == "test aborted" -> cancelled(true)
                    inconclusive -> DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Physical network changed during native probe", true)
                    !error.isNullOrEmpty() -> DiagnosticProbeResult(DiagnosticStatus.FAIL, "Native HTTPS probe failed", true)
                    latencyMs < 0 -> DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native probe returned no valid latency", true)
                    else -> DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTPS response received through core outbound in $latencyMs ms (HTTP status not checked)", true)
                }
                if (!verdict.compareAndSet(null, result)) verdict.set(DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Duplicate native result"))
            }
            override fun onStalled(tag: String?) = Unit
            override fun onVPNStatus(tag: String?, connected: Boolean, state: String?, err: String?) = Unit
            override fun onDone() { done.complete(Unit) }
        })
        // OnDone is called after native box cleanup. Keep test ownership until that point.
        done.await()
        val outcome = verdict.get() ?: DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Native probe returned no result")
        return if (stopped.get() || shouldStop()) cancelled(true) else outcome
    }

    private fun cancelled(attempted: Boolean) = DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Native probe cancelled", attempted)

    private fun blocked(message: String) = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, message)
}
