package moe.matsuri.nb4a

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.RootTunService
import io.nekohasekai.sagernet.bg.root.RootAutoRedirect
import io.nekohasekai.sagernet.bg.root.RootClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.DefaultNetworkListener
import io.nekohasekai.sagernet.utils.DefaultNetworkMonitor
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.utils.WifiStateAccess
import go.Seq
import io.v4war.mobile.ConnectionOwner
import io.v4war.mobile.InterfaceUpdateListener
import io.v4war.mobile.LocalDNSTransport
import io.v4war.mobile.Mobile
import io.v4war.mobile.NetworkInterfaceIterator
import io.v4war.mobile.PlatformInterface
import io.v4war.mobile.StringIterator
import io.v4war.mobile.TunOptions
import io.v4war.mobile.WIFIState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import io.v4war.mobile.AutoRedirectHandler
import io.v4war.mobile.AutoRedirectSession
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.net.LocalResolverImpl
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.util.Collections
import io.v4war.mobile.NetworkInterface as CoreNetworkInterface
import io.v4war.mobile.Notification as CoreNotification

class NativeInterface internal constructor(
    private val networkMonitor: DefaultNetworkMonitor,
    retryDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    private val maxProbeAttempts: Int = MAX_PROBE_ATTEMPTS,
    private val interfaceProbe: ((Network) -> InterfaceSnapshot?)? = null,
    private val onLinkAddressesChanged: () -> Unit = {
        if (shouldResetConnectionsOnNetworkChange()) {
            DataStore.baseService?.data?.proxy?.boxOrNull?.resetNetworkIfAddressesChanged()
        }
    },
) : PlatformInterface {

    constructor() : this(DefaultNetworkListener)

    internal data class InterfaceSnapshot(
        val name: String,
        val index: Int,
        val isExpensive: Boolean,
        val addresses: List<String> = emptyList(),
        val defaultRoutes: List<String> = emptyList(),
        val validated: Boolean = false,
        val dnsServers: List<String> = emptyList(),
    )

    companion object {
        private fun shouldResetConnectionsOnNetworkChange(): Boolean =
            runCatching { DataStore.networkChangeResetConnections }.getOrDefault(true)

        private const val DEFAULT_RETRY_DELAY_MS = 100L
        private const val MAX_PROBE_ATTEMPTS = 10

        // 0 unknown, 1 unavailable, 2 configured (address and default route, not an Internet probe).
        internal fun physicalFamilyStates(
            addresses: List<InetAddress>, ipv4Route: Boolean, ipv6Route: Boolean, validated: Boolean,
        ): Pair<Int, Int> {
            val ipv4 = addresses.any { it is Inet4Address && !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress }
            val ipv6 = addresses.any { it is Inet6Address && (it.address[0].toInt() and 0xe0) == 0x20 }
            val hasNonLocalIPv6 = addresses.any { it is Inet6Address && !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress }
            val v4 = if (ipv4 && ipv4Route) 2 else if (validated && !ipv4 && !ipv4Route) 1 else 0
            val v6 = if (ipv6 && ipv6Route) 2 else if (validated && !hasNonLocalIPv6 && !ipv6Route) 1 else 0
            return v4 to v6
        }

        // Never infer ownership from a port alone. Retry only the original UDP tuple.
        internal inline fun lookupOwnerUid(udp: Boolean, lookup: () -> Int): Int {
            val uid = lookup()
            return if (uid == Process.INVALID_UID && udp) lookup() else uid
        }
    }

    private val retryScope = CoroutineScope(SupervisorJob() + retryDispatcher)

    override fun localDNSTransport(): LocalDNSTransport? = try {
        LocalResolverImpl
    } catch (_: Throwable) {
        null
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    // Test boxes run in this process while no VPN service exists; their sockets then take the plain
    // dial path, which is what those tests want, so a missing service is not an error.
    override fun autoDetectInterfaceControl(fd: Int) {
        val service = DataStore.vpnService ?: return
        check(service.protect(fd)) { "VpnService.protect failed" }
    }

    override fun openTun(options: TunOptions): Int {
        (DataStore.baseService as? RootTunService)?.let { return it.openTun(options) }
        val service = DataStore.vpnService ?: error("android: no VpnService")
        return service.openTun(options)
    }

    // VPN + root: sing-tun's auto-redirect runs in the root helper, never here.
    override fun usePlatformAutoRedirect(): Boolean = try {
        DataStore.serviceMode == Key.MODE_VPN && DataStore.rootVpnRedirect
    } catch (_: Throwable) {
        false
    }

    override fun createAutoRedirect(options: ByteArray, handler: AutoRedirectHandler): AutoRedirectSession =
        RootAutoRedirect.start(options, handler)

    override fun controlTransparentSocket(fd: Int, bindAddress: String, bindPort: Int) {
        ParcelFileDescriptor.fromFd(fd).use { RootClient.controlTransparentSocket(it, bindAddress, bindPort) }
    }

    override fun useProcFS(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val uid = if (DataStore.baseService is RootTunService) {
            // Only the active VpnService may ask ConnectivityManager; the root helper reads procfs instead.
            RootClient.findConnectionOwner(ipProtocol, sourceAddress, sourcePort, destinationAddress, destinationPort)
        } else {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                error("android: connection owner lookup requires API 29")
            }
            lookupOwnerUid(ipProtocol == android.system.OsConstants.IPPROTO_UDP) {
                SagerNet.connectivity.getConnectionOwnerUid(
                ipProtocol,
                InetSocketAddress(sourceAddress, sourcePort),
                InetSocketAddress(destinationAddress, destinationPort),
                )
            }
        }
        if (uid == Process.INVALID_UID) error("android: connection owner not found")
        return ConnectionOwner().apply {
            userId = uid
            setAndroidPackageNames(packageNamesOf(uid).toStringIterator())
        }
    }

    // Below API 29 the core finds the owner's uid through procfs and asks for its packages here.
    override fun packageNamesByUid(uid: Int): StringIterator = packageNamesOf(uid).toStringIterator()

    private fun packageNamesOf(uid: Int): List<String> {
        val appId = uid % PackageCache.PER_USER_RANGE
        if (appId <= 1000) return listOf("android")
        val packages = PackageCache.snapshot().packagesOf(uid)
        // The system's daemons (GPS, media) run under uids of their own without a package.
        return if (packages.isEmpty() && appId < Process.FIRST_APPLICATION_UID) listOf("android") else packages
    }

    internal fun monitorKey(listener: InterfaceUpdateListener): Any {
        if (listener is Seq.Proxy) {
            extractProxyRefnum(listener)?.let { return "go-iface:$it" }
        }
        return IdentityKey(listener)
    }

    private class IdentityKey(val ref: Any) {
        override fun equals(other: Any?): Boolean = other is IdentityKey && ref === other.ref
        override fun hashCode(): Int = System.identityHashCode(ref)
    }

    // Read gomobile's package-private proxy `refnum` without calling `incRefnum()` (which bumps Go refcounts).
    private fun extractProxyRefnum(proxy: Any): Int? {
        var cls: Class<*>? = proxy.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val field = cls.getDeclaredField("refnum")
                field.isAccessible = true
                return field.getInt(proxy)
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    // Registered synchronously so DefaultInterface() is populated before the box's first dial.
    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        val key = monitorKey(listener)
        synchronized(ifaceReportStates) {
            ifaceReportStates.remove(key)
        }?.let { oldState ->
            synchronized(oldState) {
                oldState.generation++
                oldState.retryJob?.cancel()
                oldState.retryJob = null
            }
        }
        runBlocking {
            networkMonitor.start(key) { network ->
                checkDefaultInterfaceUpdate(key, listener, network)
            }
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        val key = monitorKey(listener)
        try {
            runBlocking {
                networkMonitor.stop(key)
            }
        } finally {
            val removed = synchronized(ifaceReportStates) {
                ifaceReportStates.remove(key)
            }
            removed?.let { state ->
                synchronized(state) {
                    state.generation++
                    state.retryJob?.cancel()
                    state.retryJob = null
                }
            }
        }
    }

    private class IfaceReportState {
        var name: String? = null
        var index: Int = Int.MIN_VALUE
        var network: Network? = null
        var isExpensive: Boolean = false
        var addresses: List<String> = emptyList()
        var defaultRoutes: List<String> = emptyList()
        var validated: Boolean = false
        var dnsServers: List<String> = emptyList()

        // Survives clearInterface: the first network after a loss is a switch too, only the very first report is not.
        var reported = false
        var generation: Long = 0L
        var retryJob: Job? = null
    }

    private val ifaceReportStates = Collections.synchronizedMap(
        HashMap<Any, IfaceReportState>()
    )

    @Volatile
    private var lastResetNetwork: Network? = null

    private fun reportState(key: Any): IfaceReportState =
        synchronized(ifaceReportStates) {
            ifaceReportStates.getOrPut(key) { IfaceReportState() }
        }

    private fun isActiveState(key: Any, state: IfaceReportState): Boolean =
        synchronized(ifaceReportStates) { ifaceReportStates[key] === state }

    internal fun touchReportStateForTest(listener: InterfaceUpdateListener) {
        reportState(monitorKey(listener))
    }

    internal fun reportStateCountForTest(): Int = synchronized(ifaceReportStates) { ifaceReportStates.size }

    internal fun hasReportStateForTest(listener: InterfaceUpdateListener): Boolean =
        synchronized(ifaceReportStates) { ifaceReportStates.containsKey(monitorKey(listener)) }

    private fun clearInterface(listener: InterfaceUpdateListener, state: IfaceReportState) {
        state.name = null
        state.index = Int.MIN_VALUE
        state.network = null
        state.isExpensive = false
        state.addresses = emptyList()
        state.defaultRoutes = emptyList()
        state.validated = false
        state.dnsServers = emptyList()
        listener.updateDefaultInterface("", -1, false, false)
    }

    private fun probeInterface(network: Network): InterfaceSnapshot? {
        interfaceProbe?.let { return it(network) }
        val linkProperties = SagerNet.connectivity.getLinkProperties(network) ?: return null
        val interfaceName = linkProperties.interfaceName
        if (interfaceName.isNullOrEmpty()) return null
        val interfaceIndex = try {
            NetworkInterface.getByName(interfaceName)?.index
        } catch (_: Exception) {
            null
        } ?: return null
        val capabilities = SagerNet.connectivity.getNetworkCapabilities(network)
        val isExpensive = capabilities?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } ?: false
        return InterfaceSnapshot(interfaceName, interfaceIndex, isExpensive,
            linkProperties.linkAddresses.map { it.toString() }.sorted(),
            linkProperties.routes.filter { it.isDefaultRoute }.map { it.toString() }.sorted(),
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            linkProperties.dnsServers.mapNotNull { it.hostAddress },
        )
    }

    private fun applySnapshot(
        listener: InterfaceUpdateListener,
        state: IfaceReportState,
        network: Network,
        snapshot: InterfaceSnapshot,
    ): Boolean {
        val sameInterface = state.name == snapshot.name && state.index == snapshot.index &&
            (state.network === network || state.network == network)
        // Capability-change storms repeat the same interface; skip them without a JNI round trip. A metering change
        // alone (a Wi-Fi marked metered) or DNS server changes refresh the core snapshot without an address reset.
        if (sameInterface && state.isExpensive == snapshot.isExpensive && state.addresses == snapshot.addresses &&
            state.defaultRoutes == snapshot.defaultRoutes && state.validated == snapshot.validated &&
            state.dnsServers == snapshot.dnsServers) return true
        val addressesChanged = sameInterface && state.addresses != snapshot.addresses
        val changed = !sameInterface && state.reported
        try {
            listener.updateDefaultInterface(snapshot.name, snapshot.index, snapshot.isExpensive, false)
        } catch (e: Exception) {
            Logs.w("Core could not resolve interface ${snapshot.name}: ${e.message}")
            return false
        }
        state.reported = true
        state.name = snapshot.name
        state.index = snapshot.index
        state.network = network
        state.isExpensive = snapshot.isExpensive
        state.addresses = snapshot.addresses
        state.defaultRoutes = snapshot.defaultRoutes
        state.validated = snapshot.validated
        state.dnsServers = snapshot.dnsServers
        if (changed) onDefaultInterfaceChanged(network)
        if (addressesChanged) onLinkAddressesChanged()
        return true
    }

    private fun checkDefaultInterfaceUpdate(key: Any, listener: InterfaceUpdateListener, network: Network?) {
        val state = reportState(key)
        val generation = synchronized(state) {
            val nextGen = ++state.generation
            state.retryJob?.cancel()
            state.retryJob = null
            if (network == null) {
                clearInterface(listener, state)
                return
            }
            nextGen
        }
        val targetNetwork = network ?: return
        // Fast path: populate synchronously when LinkProperties & NetworkInterface are already ready.
        val immediate = probeInterface(targetNetwork)
        if (immediate != null) {
            synchronized(state) {
                if (state.generation != generation || !isActiveState(key, state)) return
                if (applySnapshot(listener, state, targetNetwork, immediate)) return
            }
        }
        // LinkProperties / NetworkInterface may lag behind the callback briefly: retry off the NetworkCallback actor.
        synchronized(state) {
            if (state.generation != generation || !isActiveState(key, state)) return
            state.retryJob = retryScope.launch {
                repeat((maxProbeAttempts - 1).coerceAtLeast(0)) {
                    delay(retryDelayMs)
                    if (!isActive) return@launch
                    val stillValid = synchronized(state) {
                        state.generation == generation && isActiveState(key, state)
                    }
                    if (!stillValid) return@launch
                    val snapshot = probeInterface(targetNetwork)
                    if (snapshot != null) {
                        synchronized(state) {
                            if (state.generation != generation || !isActiveState(key, state)) return@launch
                            if (applySnapshot(listener, state, targetNetwork, snapshot)) {
                                state.retryJob = null
                                return@launch
                            }
                        }
                    }
                }
                synchronized(state) {
                    if (state.generation != generation || !isActiveState(key, state)) return@launch
                    state.retryJob = null
                    Logs.w("checkDefaultInterfaceUpdate exhausted retries for $targetNetwork")
                    clearInterface(listener, state)
                }
            }
        }
    }

    // Every box in this process has its own listener, so the user's "reset on network change"
    // switch is applied once per new network to the running VPN instance only.
    private fun onDefaultInterfaceChanged(network: Network) {
        if (!resetConnectionsOnNetworkChange()) return
        if (lastResetNetwork === network || lastResetNetwork == network) return
        lastResetNetwork = network
        DataStore.baseService?.data?.proxy?.boxOrNull?.resetNetwork()
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        @Suppress("DEPRECATION") val networks = SagerNet.connectivity.allNetworks
        val networkInterfaces = NetworkInterface.getNetworkInterfaces().toList()
        val interfaces = mutableListOf<CoreNetworkInterface>()
        for (network in networks) {
            val linkProperties = SagerNet.connectivity.getLinkProperties(network) ?: continue
            val networkCapabilities = SagerNet.connectivity.getNetworkCapabilities(network) ?: continue
            val networkInterface = networkInterfaces.find { it.name == linkProperties.interfaceName } ?: continue
            val boxInterface = CoreNetworkInterface()
            boxInterface.name = linkProperties.interfaceName
            boxInterface.index = networkInterface.index
            runCatching { boxInterface.mtu = networkInterface.mtu }
                .onFailure { Logs.w("failed to get mtu for interface ${boxInterface.name}: $it") }
            boxInterface.addresses = networkInterface.interfaceAddresses.map { it.toPrefix() }.toStringIterator()
            boxInterface.dnsServer = linkProperties.dnsServers.mapNotNull { it.hostAddress }.toStringIterator()
            boxInterface.gateway = linkProperties.routes.filter { it.isDefaultRoute }
                .mapNotNull { it.gateway?.hostAddress }.toStringIterator()
            boxInterface.type = when {
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Mobile.InterfaceTypeWIFI
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Mobile.InterfaceTypeCellular
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Mobile.InterfaceTypeEthernet
                else -> Mobile.InterfaceTypeOther
            }
            var dumpFlags = 0
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                dumpFlags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (networkInterface.isLoopback) dumpFlags = dumpFlags or OsConstants.IFF_LOOPBACK
            if (networkInterface.isPointToPoint) dumpFlags = dumpFlags or OsConstants.IFF_POINTOPOINT
            if (networkInterface.supportsMulticast()) dumpFlags = dumpFlags or OsConstants.IFF_MULTICAST
            boxInterface.flags = dumpFlags
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                val routes = linkProperties.routes.filter { it.isDefaultRoute }
                val states = physicalFamilyStates(
                    linkProperties.linkAddresses.map { it.address },
                    routes.any { it.destination.address is Inet4Address },
                    routes.any { it.destination.address is Inet6Address },
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                )
                boxInterface.physicalIPv4 = states.first
                boxInterface.physicalIPv6 = states.second
            }
            boxInterface.metered =
                !networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            interfaces.add(boxInterface)
        }
        return InterfaceArray(interfaces.iterator())
    }

    private class InterfaceArray(
        private val iterator: Iterator<CoreNetworkInterface>,
    ) : NetworkInterfaceIterator {
        override fun hasNext(): Boolean = iterator.hasNext()
        override fun next(): CoreNetworkInterface = iterator.next()
    }

    // Callbacks whose generated Java method declares no exception must never throw: gomobile does not check or
    // clear a Java exception for them, so it would stay pending on the Go-owned JNI thread.
    override fun readWIFIState(): WIFIState? = try {
        val (ssid, bssid) = WifiStateAccess.read(app)
        WIFIState(ssid, bssid)
    } catch (_: Throwable) {
        null
    }

    override fun resetConnectionsOnNetworkChange(): Boolean = shouldResetConnectionsOnNetworkChange()

    override fun clearDNSCache() {
    }

    override fun sendNotification(notification: CoreNotification) {
        val channel = notification.typeName.ifBlank { "core" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            SagerNet.notification.createNotificationChannel(
                NotificationChannel(channel, channel, NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(false)
                }
            )
        }
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_v4war_tile)
            .setContentTitle(notification.title)
            .setContentText(listOf(notification.subtitle, notification.body).filter { it.isNotBlank() }.joinToString("\n"))
            .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .setNumber(0)
            .setAutoCancel(true)
        if (notification.openURL.isNotBlank()) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    app, 0, Intent(Intent.ACTION_VIEW, notification.openURL.toUri()),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        SagerNet.notification.notify(notification.identifier, notification.typeID, builder.build())
    }

    override fun cancelNotification(identifier: String, typeID: Int) {
        SagerNet.notification.cancel(identifier, typeID)
    }

}

private fun Iterable<String>.toStringIterator(): StringIterator {
    val values = toList()
    return object : StringIterator {
        private val it = values.iterator()
        override fun hasNext(): Boolean = it.hasNext()
        override fun next(): String = it.next()
        override fun len(): Int = values.size
    }
}

private fun InterfaceAddress.toPrefix(): String {
    return if (address is Inet6Address) {
        "${Inet6Address.getByAddress(address.address).hostAddress}/${networkPrefixLength}"
    } else {
        "${address.hostAddress}/${networkPrefixLength}"
    }
}
