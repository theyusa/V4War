package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.database.DnsServerHistory
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.outbound.common.xrayNetworks
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.WarpHop
import io.nekohasekai.sagernet.outbound.import.CoreSupport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.Custom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P0SchemaAlignmentTest {

    @Test
    fun warpAmneziaFlattensAwgFieldsToEndpointRoot() {
        val settings = GeneratorSettings(
            enableWarp = true,
            warpMode = "amnezia",
            warpEp = "162.159.192.1:2408",
            warpPrivateKey = "privKey==",
            warpPublicKey = "pubKey==",
            warpIfcAddrs = listOf("172.16.0.2/32"),
            warpAmneziaPackets = listOf("<b 0xc0000001>", "<b 0xc0000002>"),
        )
        assertFalse(WarpHop.missing(settings))
        val result = WarpHop.outbound(settings).build(BuildContext.DEFAULT)
        assertTrue(result.ok)
        val obj = result.json
        assertEquals("wireguard", obj.string("type"))
        assertFalse("Must not wrap AWG fields in amnezia_wg", obj.contains("amnezia_wg"))
        assertEquals(4, obj.int("jc"))
        assertEquals(40, obj.int("jmin"))
        assertEquals(70, obj.int("jmax"))
        assertEquals("1", obj.string("h1"))
        assertEquals("4", obj.string("h4"))
        assertEquals("<b 0xc0000001>", obj.string("i1"))
        assertEquals("<b 0xc0000002>", obj.string("i2"))
    }

    @Test
    fun warpMasqueModeIsEnabledAndEmitsMasqueOutbound() {
        assertTrue("masque" in SettingsRegistry.WARP_MODES)
        val settings = GeneratorSettings(
            enableWarp = true,
            warpMode = "masque",
            warpMasqueEp = "162.159.198.1:443",
            warpMasquePrivateKey = "MIIBAgEAMA==",
            warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtesttesttest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32", "2606:4700:110::2/128"),
        )
        assertFalse(WarpHop.missing(settings))
        val outbound = WarpHop.outbound(settings)
        assertEquals("masque", outbound.type)
    }

    @Test
    fun dhcpDnsNeverEmitsDhcpTypeAndIsAbsentFromPresets() {
        val autoObj = DnsServers.buildDnsObj("dhcp://auto", forTest = true)
        assertEquals("local", autoObj.string("type"))

        val ifaceObj = DnsServers.buildDnsObj("dhcp://wlan0", forTest = true)
        assertEquals("local", ifaceObj.string("type"))

        assertFalse(DnsServerHistory.DIRECT_PRESETS.any { it.startsWith("dhcp://", ignoreCase = true) })
        assertFalse(DnsServerHistory.REMOTE_PRESETS.any { it.startsWith("dhcp://", ignoreCase = true) })
    }

    @Test
    fun liteXraySupportsKcpXdriveHttpAndLoopback() {
        assertTrue("kcp" in xrayNetworks)
        assertTrue("xdrive" in xrayNetworks)
        assertTrue("hysteria" in xrayNetworks)
        assertTrue("masque" in xrayNetworks)

        assertTrue(
            OutboundFactory.useXrayVless(
                "vless://11111111-1111-1111-1111-111111111111@example.com:443?type=kcp#kcp",
                OutboundFactory.XrayVlessPreference.XhttpAndReality,
            ),
        )
        assertTrue(
            OutboundFactory.useXrayVless(
                "vless://11111111-1111-1111-1111-111111111111@example.com:443?type=xdrive#xdrive",
                OutboundFactory.XrayVlessPreference.XhttpAndReality,
            ),
        )

        val xrayHttp = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = JsonInput.parseObject("""{"protocol":"http","settings":{}}""").toCompact()
        }
        assertNull(CoreSupport.problem(xrayHttp))

        val xrayLoopback = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = JsonInput.parseObject("""{"protocol":"loopback","settings":{}}""").toCompact()
        }
        assertNull(CoreSupport.problem(xrayLoopback))

        val xrayUnknown = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = JsonInput.parseObject("""{"protocol":"unknown_proto","settings":{}}""").toCompact()
        }
        assertNotNull(CoreSupport.problem(xrayUnknown))
    }
}
