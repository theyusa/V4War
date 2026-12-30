package io.nekohasekai.sagernet.bg

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager

/**
 * Computes an optimal TUN MTU from the active physical network's link MTU / transport type
 * and the selected outbound protocol's encapsulation overhead, preventing silent PMTU blackholes
 * and fragmentation on cellular (4G/5G/CLAT) and PPPoE/restricted networks.
 */
object AutoMtuResolver {

    const val MIN_IPV6_MTU = 1280
    const val MIN_IPV4_MTU = 1200
    const val MAX_AUTO_MTU = 1500
    const val DEFAULT_WIFI_BASE_MTU = 1500
    const val DEFAULT_CELLULAR_BASE_MTU = 1420

    enum class NetworkKind {
        WIFI,
        CELLULAR,
        ETHERNET,
        OTHER,
    }

    data class Result(
        val mtu: Int,
        val baseMtu: Int,
        val overhead: Int,
        val networkKind: NetworkKind,
    )

    fun resolveFor(
        linkMtu: Int,
        networkKind: NetworkKind,
        profileType: String?,
        ipv6Enabled: Boolean,
    ): Result {
        val baseMtu = if (linkMtu in MIN_IPV4_MTU..MAX_AUTO_MTU) {
            linkMtu
        } else {
            when (networkKind) {
                NetworkKind.WIFI, NetworkKind.ETHERNET -> DEFAULT_WIFI_BASE_MTU
                NetworkKind.CELLULAR, NetworkKind.OTHER -> DEFAULT_CELLULAR_BASE_MTU
            }
        }
        val overhead = overheadFor(profileType)
        val floor = if (ipv6Enabled) MIN_IPV6_MTU else MIN_IPV4_MTU
        val mtu = (baseMtu - overhead).coerceIn(floor, MAX_AUTO_MTU)
        return Result(mtu = mtu, baseMtu = baseMtu, overhead = overhead, networkKind = networkKind)
    }

    fun overheadFor(profileType: String?): Int = when (profileType?.lowercase()) {
        "masque", "masque-client", "hysteria", "hysteria2", "tuic", "anytls", "juicity" -> 100
        "wireguard", "amneziawg", "tailscale", "openvpn", "openconnect" -> 80
        else -> 40
    }

    fun resolveCurrent(
        profileType: String? = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull(),
        ipv6Enabled: Boolean = DataStore.vpnIpv6,
    ): Result {
        val (linkMtu, kind) = probePhysicalNetwork()
        val measured = runCatching { DataStore.vpnMeasuredPathMtu }.getOrDefault(0)
        val effectiveBase = when {
            measured in MIN_IPV4_MTU..MAX_AUTO_MTU && linkMtu in MIN_IPV4_MTU..MAX_AUTO_MTU -> minOf(measured, linkMtu)
            measured in MIN_IPV4_MTU..MAX_AUTO_MTU -> measured
            else -> linkMtu
        }
        return resolveFor(effectiveBase, kind, profileType, ipv6Enabled)
    }

    fun effectiveTunMtu(
        profileType: String? = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull(),
        ipv6Enabled: Boolean = DataStore.vpnIpv6,
    ): Int {
        if (!DataStore.vpnAutoMtu) return DataStore.vpnMtu
        return resolveCurrent(profileType, ipv6Enabled).mtu
    }

    private fun probePhysicalNetwork(): Pair<Int, NetworkKind> = runCatching {
        val cm: ConnectivityManager = SagerNet.connectivity
        val net = SagerNet.underlyingNetwork ?: cm.activeNetwork ?: return@runCatching 0 to NetworkKind.OTHER
        val caps = cm.getNetworkCapabilities(net)
        val kind = when {
            caps == null -> NetworkKind.OTHER
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.ETHERNET
            else -> NetworkKind.OTHER
        }
        val linkMtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cm.getLinkProperties(net)?.mtu ?: 0
        } else {
            0
        }
        linkMtu to kind
    }.getOrDefault(0 to NetworkKind.OTHER)
}
