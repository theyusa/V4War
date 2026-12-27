package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.NetworkCapabilities
import android.net.LinkProperties
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.diagnostics.DiagnosticDeviceVerdict
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import io.nekohasekai.sagernet.diagnostics.DiagnosticVpnObservation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** User-selected observations only: no sockets, native test box or service lifecycle changes. */
internal object DiagnosticDeviceProbe {
    private data class Snapshot(
        val service: VpnService?,
        val running: CoreRuntime.RunningCore?,
        val network: Network?,
        val link: LinkProperties?,
        val facts: DiagnosticVpnObservation,
    )

    private suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
        val service = DataStore.vpnService
        val running = CoreRuntime.running
        val state = service?.data?.state
        val network = SagerNet.connectivity.activeNetwork
        val caps = network?.let { SagerNet.connectivity.getNetworkCapabilities(it) }
        val owned = Build.VERSION.SDK_INT >= 30 && caps != null &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.ownerUid == Process.myUid()
        // Do not read link metadata from a foreign network.
        val link = if (owned) SagerNet.connectivity.getLinkProperties(network) else null
        Snapshot(service, running, network, link, DiagnosticVpnObservation(
            connected = DataStore.serviceMode == Key.MODE_VPN && state == BaseService.State.Connected,
            transitioning = state == BaseService.State.Connecting || state == BaseService.State.Stopping,
            blockedByKillSwitch = service?.trafficBlocked == true,
            coreMatchesService = running != null && service?.data?.proxy?.profile?.id == running.profileId,
            vpnOwnerVerified = owned,
            linkAvailable = link != null,
            addressCount = link?.linkAddresses?.size ?: 0,
            dnsServerCount = link?.dnsServers?.size ?: 0,
            interfacePresent = !link?.interfaceName.isNullOrBlank(),
            mtu = if (Build.VERSION.SDK_INT >= 29) link?.mtu ?: 0 else 0,
        ))
    }

    fun vpnState(): DiagnosticProbeResult = try {
        runBlocking {
            val before = snapshot()
            delay(200)
            val after = snapshot()
            DiagnosticDeviceVerdict.vpn(after.facts, before == after)
        }
    } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Android VPN state unavailable") }

    fun resources(): DiagnosticProbeResult = try {
        runBlocking {
            val beforePss = Debug.getPss()
            val cpu = Process.getElapsedCpuTime()
            val started = SystemClock.elapsedRealtime()
            delay(1_000)
            val elapsed = SystemClock.elapsedRealtime() - started
            val cpuElapsed = Process.getElapsedCpuTime() - cpu
            DiagnosticDeviceVerdict.resources(elapsed, cpuElapsed, beforePss, Debug.getPss())
        }
    } catch (_: Exception) { DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Background process sample unavailable") }
}
