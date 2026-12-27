package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.NetworkCapabilities
import android.net.DnsResolver
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import android.os.Build
import android.os.Process
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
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

    fun dnsA(): DiagnosticProbeResult {
        if (Build.VERSION.SDK_INT < 30) return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Verified VPN DNS requires Android 11 or newer")
        val before = try { snapshot() } catch (_: Exception) { null }
            ?: return DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Requires a connected V4War VPN visible to this app UID")
        val result = resolveA(before.network)
        val after = try { snapshot() } catch (_: Exception) { null }
        if (after != before) return DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN or network changed during DNS lookup", result.trafficAttempted)
        return result
    }

    @RequiresApi(29)
    private fun resolveA(network: Network): DiagnosticProbeResult = runBlocking {
        val signal = CancellationSignal()
        val outcome = CompletableDeferred<DiagnosticProbeResult>()
        var attempted = false
        try {
            val resolver = DnsResolver.getInstance()
            resolver.query(network, io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets.VPN_DNS_HOST,
                DnsResolver.TYPE_A, DnsResolver.FLAG_NO_CACHE_LOOKUP or DnsResolver.FLAG_NO_CACHE_STORE,
                Executor { it.run() }, signal, object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        val count = answer.count { it is Inet4Address }
                        outcome.complete(io.nekohasekai.sagernet.diagnostics.DiagnosticDnsVerdict.response(rcode, count))
                    }
                    override fun onError(error: DnsResolver.DnsException) {
                        outcome.complete(DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Android DNS resolver returned an error", true))
                    }
                })
            attempted = true
            withTimeoutOrNull(TIMEOUT_MS.toLong()) { outcome.await() }
                ?: DiagnosticProbeResult(DiagnosticStatus.TIMEOUT, "VPN DNS A lookup timed out", true)
        } catch (_: Exception) {
            DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "VPN DNS lookup unavailable", attempted)
        } finally { signal.cancel() }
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
