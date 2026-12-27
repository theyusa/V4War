package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.NetworkCapabilities
import android.net.DnsResolver
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import android.os.Build
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.diagnostics.DiagnosticNetworkTransition
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Observes the already running VPN from this app's UID. Never starts, stops or bypasses a VPN. */
internal object DiagnosticVpnProbe {
    private const val TARGET = io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets.VPN_HTTPS
    private const val TIMEOUT_MS = 5_000

    private data class Snapshot(val service: VpnService, val running: CoreRuntime.RunningCore, val network: Network)

    private fun snapshot(): Snapshot? = runBlocking(Dispatchers.Main.immediate) {
        // Require a verified owner rather than guessing from a foreign or work-profile VPN.
        if (Build.VERSION.SDK_INT < 30 || DataStore.serviceMode != Key.MODE_VPN) return@runBlocking null
        val service = DataStore.vpnService ?: return@runBlocking null
        val running = CoreRuntime.running ?: return@runBlocking null
        if (service.data.state != BaseService.State.Connected || service.trafficBlocked ||
            service.data.proxy?.profile?.id != running.profileId || service.data.idlePaused(running.instance)) return@runBlocking null
        val network = SagerNet.connectivity.activeNetwork ?: return@runBlocking null
        val caps = SagerNet.connectivity.getNetworkCapabilities(network) ?: return@runBlocking null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || caps.ownerUid != Process.myUid()) return@runBlocking null
        Snapshot(service, running, network)
    }

    fun dnsA() = dns(false)
    fun dnsAaaa() = dns(true)

    private fun dns(ipv6: Boolean): DiagnosticProbeResult {
        if (Build.VERSION.SDK_INT < 30) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Verified VPN DNS requires Android 11 or newer")
        val before = try { snapshot() } catch (_: Exception) { null }
            ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a connected V4War VPN visible to this app UID")
        val result = resolve(before.network, ipv6)
        val after = try { snapshot() } catch (_: Exception) { null }
        if (after != before) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN or network changed during DNS lookup", result.trafficAttempted)
        return result
    }

    @RequiresApi(29)
    private fun resolve(network: Network, ipv6: Boolean): DiagnosticProbeResult = runBlocking {
        val signal = CancellationSignal()
        val outcome = CompletableDeferred<DiagnosticProbeResult>()
        var attempted = false
        try {
            val resolver = DnsResolver.getInstance()
            resolver.query(network, io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets.VPN_DNS_HOST,
                (if (ipv6) DnsResolver.TYPE_AAAA else DnsResolver.TYPE_A), DnsResolver.FLAG_NO_CACHE_LOOKUP or DnsResolver.FLAG_NO_CACHE_STORE,
                Executor { it.run() }, signal, object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        val count = answer.count { if (ipv6) it is Inet6Address else it is Inet4Address }
                        outcome.complete(if (ipv6) io.nekohasekai.sagernet.diagnostics.DiagnosticDnsVerdict.responseAaaa(rcode, count) else io.nekohasekai.sagernet.diagnostics.DiagnosticDnsVerdict.response(rcode, count))
                    }
                    override fun onError(error: DnsResolver.DnsException) {
                        outcome.complete(DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Android DNS resolver returned an error", true))
                    }
                })
            attempted = true
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { outcome.await() }
                ?: DiagnosticProbeResult(DiagnosticStatus.TIMEOUT, "VPN DNS lookup timed out", true)
        } catch (_: Exception) {
            DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN DNS lookup unavailable", attempted)
        } finally { signal.cancel() }
    }

    /** User changes connectivity manually; this never toggles Wi-Fi/mobile data or restarts a VPN. */
    fun recovery(shouldStop: () -> Boolean): DiagnosticProbeResult = runBlocking {
        suspend fun underlying() = withContext(Dispatchers.Main.immediate) { SagerNet.underlyingNetwork }
        fun observed() = runCatching { snapshot() }.getOrNull()
        fun cancelled(attempted: Boolean) = DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "Recovery observation cancelled", attempted)
        if (shouldStop()) return@runBlocking cancelled(false)
        val before = observed() ?: return@runBlocking DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Connect a verified V4War VPN before testing recovery")
        val initialNetwork = underlying() ?: return@runBlocking DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Underlying network unavailable")
        val baseline = https()
        if (shouldStop()) return@runBlocking cancelled(baseline.trafficAttempted)
        if (baseline.status != DiagnosticStatus.PASS || underlying() != initialNetwork || observed() != before) {
            return@runBlocking DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Stable baseline VPN HTTPS was not verified", baseline.trafficAttempted)
        }
        val deadline = SystemClock.elapsedRealtime() + 30_000
        val transition = DiagnosticNetworkTransition(initialNetwork, SystemClock.elapsedRealtime())
        while (SystemClock.elapsedRealtime() < deadline) {
            if (shouldStop()) return@runBlocking cancelled(true)
            val network = underlying()
            val now = SystemClock.elapsedRealtime()
            val settled = transition.sample(network, now)
            val active = observed()
            if (active != null && (active.service !== before.service || active.running.profileId != before.running.profileId)) {
                return@runBlocking DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN service or profile changed during observation", true)
            }
            if (settled && active != null) {
                val result = https()
                if (shouldStop()) return@runBlocking cancelled(true)
                if (underlying() != network || observed() != active) return@runBlocking DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Network changed during recovery verification", true)
                return@runBlocking result.copy(message = "Underlying network transition observed; post-transition ${result.message}", trafficAttempted = true)
            }
            delay(250)
        }
        DiagnosticProbeResult(if (transition.transitionSeen) DiagnosticStatus.TIMEOUT else DiagnosticStatus.INCONCLUSIVE,
            if (transition.transitionSeen) "Underlying network transition observed; no verified VPN recovery within 30 seconds" else "No underlying network transition observed within 30 seconds", true)
    }

    /** Automatically reloads the same profile and verifies the new core instance and post-restart HTTPS. */
    fun coreRestart(shouldStop: () -> Boolean): DiagnosticProbeResult = runBlocking {
        fun observed() = runCatching { snapshot() }.getOrNull()
        fun result(status: DiagnosticStatus, message: String, attempted: Boolean = false) = DiagnosticProbeResult(status, message, attempted)
        if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Core restart observation cancelled")
        val before = observed() ?: return@runBlocking result(DiagnosticStatus.BLOCKED, "Connect a verified V4War VPN before observing a restart")
        val profileId = before.running.profileId
        suspend fun sameSelection() = withContext(Dispatchers.Main.immediate) {
            DataStore.serviceMode == Key.MODE_VPN && DataStore.selectedProxy == profileId && CoreRuntime.running.let { it == null || it.profileId == profileId }
        }
        fun profileStamp() = runCatching {
            io.nekohasekai.sagernet.database.SagerDatabase.proxyDao.getById(profileId)?.let {
                io.nekohasekai.sagernet.diagnostics.DiagnosticProfileTarget.stableStamp(it.id, it.groupId, it.type, it.outboundJson)
            }
        }.getOrNull()
        if (!sameSelection()) return@runBlocking result(DiagnosticStatus.BLOCKED, "The selected and running profiles must match")
        val stamp = profileStamp() ?: return@runBlocking result(DiagnosticStatus.BLOCKED, "Selected profile is unavailable")
        val baseline = https()
        if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Core restart observation cancelled", baseline.trafficAttempted)
        if (baseline.status != DiagnosticStatus.PASS || observed() != before || !sameSelection() || profileStamp() != stamp) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Stable pre-restart VPN HTTPS baseline was not verified", baseline.trafficAttempted)
        val started = SystemClock.elapsedRealtime()
        val transition = io.nekohasekai.sagernet.diagnostics.DiagnosticCoreRestartTransition<io.v4war.mobile.Instance, Snapshot>(before.running.instance, started)
        withContext(Dispatchers.Main.immediate) { SagerNet.reloadService() }
        while (SystemClock.elapsedRealtime() - started < 60_000) {
            if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Core restart observation cancelled", true)
            if (!sameSelection()) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Selected profile or service mode changed", true)
            val active = observed()
            if (active != null && active.running.profileId != profileId) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "A different running profile was observed", true)
            if (transition.sample(active?.running?.instance, active, SystemClock.elapsedRealtime()) && active != null) {
                if (!sameSelection() || profileStamp() != stamp || observed() != active) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Profile or VPN was not stable before restart verification", true)
                val after = https()
                if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Core restart observation cancelled", true)
                if (!sameSelection() || profileStamp() != stamp || observed() != active) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Profile or VPN changed during post-restart verification", true)
                return@runBlocking after.copy(message = "Automatic core reload verified for the same saved profile; post-restart ${after.message}", trafficAttempted = true)
            }
            delay(250)
        }
        result(if (transition.restartSeen) DiagnosticStatus.TIMEOUT else DiagnosticStatus.INCONCLUSIVE,
            if (transition.restartSeen) "New VPN core did not settle within 60 seconds" else "No distinct verified VPN core observed within 60 seconds", true)
    }

    /** Automatically switches to another Smart Connect member, verifies HTTPS, and restores the original selection. */
    fun selectorTransition(shouldStop: () -> Boolean): DiagnosticProbeResult = runBlocking {
        fun observed() = runCatching { snapshot() }.getOrNull()
        fun fullStatus() = runCatching { io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime.diagnosticSnapshot() }.getOrNull()
        fun selection() = fullStatus()?.let { io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorSample.from(it) }
        fun result(status: DiagnosticStatus, message: String, attempted: Boolean = false) = DiagnosticProbeResult(status, message, attempted)
        if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Selector observation cancelled")
        val before = observed() ?: return@runBlocking result(DiagnosticStatus.BLOCKED, "Requires a verified V4War VPN")
        val status = fullStatus()
        val initial = status?.let { io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorSample.from(it) }
            ?: return@runBlocking result(DiagnosticStatus.BLOCKED, "Requires a ready non-balancing selector with at least two members")
        if (observed() != before) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "VPN changed before selector observation")
        val baseline = https()
        if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Selector observation cancelled", baseline.trafficAttempted)
        if (baseline.status != DiagnosticStatus.PASS || observed() != before || selection() != initial) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Stable selector HTTPS baseline was not verified", baseline.trafficAttempted)
        val targetId = status.members
            .filter { it.id != initial.selected && it.id in initial.members }
            .sortedWith(compareByDescending<io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus.Member> { it.isUsable && it.averageMs > 0 }
                .thenBy { if (it.averageMs > 0) it.averageMs else Int.MAX_VALUE })
            .firstOrNull()?.id
            ?: return@runBlocking result(DiagnosticStatus.BLOCKED, "No alternate Smart Connect member available")
        val started = SystemClock.elapsedRealtime()
        val transition = io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorTransition(initial, started)
        try {
            io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime.select(targetId)
            while (SystemClock.elapsedRealtime() - started < 45_000) {
                if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Selector observation cancelled", true)
                if (observed() != before) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "VPN or core changed during selector observation", true)
                val sample = selection()
                if (observed() != before) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "VPN or core changed during selector observation", true)
                when (transition.sample(sample, SystemClock.elapsedRealtime())) {
                    io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorTransition.Verdict.CHANGED_CONTEXT -> return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Selector identity or membership changed", true)
                    io.nekohasekai.sagernet.diagnostics.DiagnosticSelectorTransition.Verdict.SETTLED -> {
                        val after = https()
                        if (shouldStop()) return@runBlocking result(DiagnosticStatus.CANCELLED, "Selector observation cancelled", true)
                        if (observed() != before || selection() != sample || observed() != before) return@runBlocking result(DiagnosticStatus.INCONCLUSIVE, "Selector or VPN changed during post-transition verification", true)
                        return@runBlocking after.copy(message = "Automatic selector member switch verified; post-transition ${after.message} (original selection restored)", trafficAttempted = true)
                    }
                    else -> delay(250)
                }
            }
            result(if (transition.transitionSeen) DiagnosticStatus.TIMEOUT else DiagnosticStatus.INCONCLUSIVE,
                if (transition.transitionSeen) "Selector transition did not settle within 45 seconds" else "No verified selector transition observed within 45 seconds", true)
        } finally {
            runCatching { io.nekohasekai.sagernet.bg.autoselector.AutoSelectorRuntime.select(initial.pinned) }
        }
    }

    fun dnsTransport(transport: io.nekohasekai.sagernet.diagnostics.DiagnosticDnsTransport, shouldStop: () -> Boolean): DiagnosticProbeResult {
        val before = runCatching { snapshot() }.getOrNull()
            ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a verified connected V4War VPN")
        val result = DiagnosticDnsTransportProbe.run(before.network, transport, shouldStop)
        if (runCatching { snapshot() }.getOrNull() != before) return result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "VPN or network changed during DNS transport probe")
        return result
    }

    fun http3(shouldStop: () -> Boolean): DiagnosticProbeResult {
        if (Build.VERSION.SDK_INT < 35) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "HTTP/3 probe requires Android 15 or newer")
        val before = runCatching { snapshot() }.getOrNull()
            ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a verified connected V4War VPN")
        val result = DiagnosticHttp3Probe.run(before.network, shouldStop)
        if (runCatching { snapshot() }.getOrNull() != before) return result.copy(status = DiagnosticStatus.INCONCLUSIVE, message = "VPN or network changed during HTTP/3 request")
        return result
    }

    fun https(): DiagnosticProbeResult {
        val before = try { snapshot() } catch (_: Exception) { null }
        if (before == null) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED,
            "Requires a connected V4War VPN visible to this app UID with a verified Android VPN owner")
        var attempted = false
        val result = try {
            // This Network is fixed. Do not fall back to the underlying/default network or follow redirects.
            val connection = before.network.openConnection(URL(TARGET), Proxy.NO_PROXY) as HttpsURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.requestMethod = "GET"
                connection.setRequestProperty("Cache-Control", "no-cache")
                connection.setRequestProperty("Connection", "close")
                attempted = true
                val code = connection.responseCode
                DiagnosticProbeResult(if (code == 204) DiagnosticStatus.PASS else DiagnosticStatus.FAIL,
                    "Expected HTTP 204; observed HTTP $code (app UID VPN network)", true)
            } finally { connection.disconnect() }
        } catch (_: SocketTimeoutException) {
            DiagnosticProbeResult(DiagnosticStatus.TIMEOUT, "HTTPS probe timed out", attempted)
        } catch (_: Exception) {
            DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "HTTPS probe could not reach or validate the endpoint", attempted)
        }
        val after = try { snapshot() } catch (_: Exception) { null }
        if (after == null || after.service !== before.service || after.running !== before.running || after.network != before.network) {
            return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN or network changed during the probe", attempted)
        }
        return result
    }
}
