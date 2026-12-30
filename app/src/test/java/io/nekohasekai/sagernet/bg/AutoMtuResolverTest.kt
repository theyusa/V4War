package io.nekohasekai.sagernet.bg

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoMtuResolverTest {

    @Test
    fun wifiAndCellularTcpProxiesChooseSafeMtu() {
        val wifi = AutoMtuResolver.resolveFor(0, AutoMtuResolver.NetworkKind.WIFI, "vless", ipv6Enabled = true)
        assertEquals(1460, wifi.mtu)

        val cellular = AutoMtuResolver.resolveFor(0, AutoMtuResolver.NetworkKind.CELLULAR, "vless", ipv6Enabled = true)
        assertEquals(1380, cellular.mtu)
    }

    @Test
    fun wireguardAndQuicSubtractProtocolOverhead() {
        val wgWifi = AutoMtuResolver.resolveFor(1500, AutoMtuResolver.NetworkKind.WIFI, "wireguard", ipv6Enabled = true)
        assertEquals(1420, wgWifi.mtu)

        val wgCell = AutoMtuResolver.resolveFor(0, AutoMtuResolver.NetworkKind.CELLULAR, "wireguard", ipv6Enabled = true)
        assertEquals(1340, wgCell.mtu)

        val hy2Cell = AutoMtuResolver.resolveFor(0, AutoMtuResolver.NetworkKind.CELLULAR, "hysteria2", ipv6Enabled = true)
        assertEquals(1320, hy2Cell.mtu)

        val masquePppoe = AutoMtuResolver.resolveFor(1492, AutoMtuResolver.NetworkKind.WIFI, "masque", ipv6Enabled = true)
        assertEquals(1392, masquePppoe.mtu)
    }

    @Test
    fun ipv6EnforcesRfcMinimum1280() {
        val restrictedV6 = AutoMtuResolver.resolveFor(1300, AutoMtuResolver.NetworkKind.CELLULAR, "hysteria2", ipv6Enabled = true)
        assertEquals(1280, restrictedV6.mtu)

        val restrictedV4 = AutoMtuResolver.resolveFor(1300, AutoMtuResolver.NetworkKind.CELLULAR, "hysteria2", ipv6Enabled = false)
        assertEquals(1200, restrictedV4.mtu)
    }
}
