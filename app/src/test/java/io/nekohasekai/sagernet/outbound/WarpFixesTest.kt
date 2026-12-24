package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.bg.test.TestTags
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import io.nekohasekai.sagernet.outbound.types.Direct
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.utils.toolbox.WarpEndpointCandidate
import io.nekohasekai.sagernet.utils.toolbox.WarpEndpointScanner
import io.nekohasekai.sagernet.utils.toolbox.WarpScanMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WarpFixesTest {

    private class MapProfiles(private val map: Map<Long, Outbound>) : ProfileProvider {
        override fun get(id: Long): Outbound? = map[id]
    }

    @Test
    fun byedpiWithWarpMasqueForcesH2AndUpgradesDns() {
        val byedpi = ByeDpi().apply {
            name = "ByeDPI"
            args = "-o1 -s4"
        }
        val settings = GeneratorSettings(
            enableWarp = true,
            warpMode = "masque",
            warpMasqueEp = "162.159.198.1:443",
            warpMasquePrivateKey = "MIIBAgEAMA==",
            warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32"),
            warpMasqueHttpMode = 0, // auto
            remoteDns = "quic://dns.adguard-dns.com",
            directDns = "223.5.5.5",
        )
        val gen = ConfigGenerator(
            MapProfiles(mapOf(1L to byedpi)),
            settings,
            BuildContext.DEFAULT,
            RoutingInput(RouteProfile().apply { default_outbound_id = OutboundIds.PROXY }, RoutingInput.DEFAULT.catalog),
        )
        val built = gen.build(1L)
        assertTrue(built.error.orEmpty(), built.ok)
        val cfg = JsonInput.parseObject(built.coreConfig)
        val masque = cfg.array("endpoints").mapNotNull { it as? JsonObject }.first { it.string("tag") == "proxy" }
        assertEquals("masque-client", masque.string("type"))
        assertEquals(2, masque.int("version"))
        assertTrue(masque.bool("disable_version_fallback"))
        assertEquals("warp-bypass", masque.string("detour"))
        assertTrue(masque.string("public_key").isNotEmpty())

        val remoteDns = cfg.obj("dns").array("servers").mapNotNull { it as? JsonObject }.first { it.string("tag") == "dns-remote" }
        assertEquals("https", remoteDns.string("type"))
        assertEquals("proxy", remoteDns.string("detour"))
    }

    @Test
    fun warpBypassDefaultAlignsRouteFinalDnsRemoteAndUrlTest() {
        val vless = Vless().apply {
            name = "VLESS"
            server = "185.157.217.124"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
        }
        val settings = GeneratorSettings(
            enableWarp = true,
            warpMode = "masque",
            warpMasqueEp = "162.159.198.1:443",
            warpMasquePrivateKey = "MIIBAgEAMA==",
            warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32"),
            remoteDns = "https://dns.google/dns-query",
            directDns = "223.5.5.5",
        )
        val gen = ConfigGenerator(
            MapProfiles(mapOf(1L to vless)),
            settings,
            BuildContext.DEFAULT,
            RoutingInput(RouteProfile().apply { default_outbound_id = OutboundIds.WARP_BYPASS }, RoutingInput.DEFAULT.catalog),
        )
        val built = gen.build(1L)
        assertTrue(built.error.orEmpty(), built.ok)
        val cfg = JsonInput.parseObject(built.coreConfig)
        assertEquals("warp-bypass", cfg.obj("route").string("final"))
        val remoteDns = cfg.obj("dns").array("servers").mapNotNull { it as? JsonObject }.first { it.string("tag") == "dns-remote" }
        assertEquals("warp-bypass", remoteDns.string("detour"))
        assertEquals("warp-bypass", TestTags.ofCurrent(built.coreConfig))
    }

    @Test
    fun directEmptyProfileWithWarpBypassOmitsDnsRemoteDetour() {
        val emptyDirect = Direct().apply { name = "Empty" }
        val settings = GeneratorSettings(
            enableWarp = true,
            warpMode = "masque",
            warpMasqueEp = "162.159.198.2:443",
            warpMasquePrivateKey = "MIIBAgEAMA==",
            warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32"),
            remoteDns = "1.1.1.1",
            directDns = "8.8.8.8",
        )
        val gen = ConfigGenerator(
            MapProfiles(mapOf(1L to emptyDirect)),
            settings,
            BuildContext.DEFAULT,
            RoutingInput(RouteProfile().apply { default_outbound_id = OutboundIds.WARP_BYPASS }, RoutingInput.DEFAULT.catalog),
        )
        val built = gen.build(1L)
        assertTrue(built.error.orEmpty(), built.ok)
        val cfg = JsonInput.parseObject(built.coreConfig)
        val proxy = cfg.array("endpoints").mapNotNull { it as? JsonObject }.first { it.string("tag") == "proxy" }
        assertFalse(proxy.contains("detour"))
        val remoteDns = cfg.obj("dns").array("servers").mapNotNull { it as? JsonObject }.first { it.string("tag") == "dns-remote" }
        assertFalse(remoteDns.contains("detour"))
    }

    @Test
    fun directEmptyProfileOmitsDnsRemoteDetour() {
        val emptyDirect = Direct().apply { name = "Empty" }
        val settings = GeneratorSettings(
            remoteDns = "1.1.1.1",
            directDns = "8.8.8.8",
        )
        val gen = ConfigGenerator(
            MapProfiles(mapOf(1L to emptyDirect)),
            settings,
            BuildContext.DEFAULT,
            RoutingInput(RouteProfile().apply { default_outbound_id = OutboundIds.PROXY }, RoutingInput.DEFAULT.catalog),
        )
        val built = gen.build(1L)
        assertTrue(built.error.orEmpty(), built.ok)
        val cfg = JsonInput.parseObject(built.coreConfig)
        val proxy = cfg.array("outbounds").mapNotNull { it as? JsonObject }.first { it.string("tag") == "proxy" }
        assertEquals("direct", proxy.string("type"))
        assertEquals(2, proxy.size)
        val remoteDns = cfg.obj("dns").array("servers").mapNotNull { it as? JsonObject }.first { it.string("tag") == "dns-remote" }
        assertFalse(remoteDns.contains("detour"))
    }

    @Test
    fun xrayPinnedPeerCertSha256ConvertsBase64ToHex() {
        val base64Pin = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        val vless = Vless().apply {
            name = "VLESS-Pin"
            server = "example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true
            tls.server_name = "example.com"
            tls.certificate_sha256 = mutableListOf(base64Pin)
        }
        val res = vless.buildXray(BuildContext.DEFAULT)
        assertTrue(res.error.orEmpty(), res.ok)
        val pcs = res.json.obj("streamSettings").obj("tlsSettings").string("pinnedPeerCertSha256")
        assertEquals("0".repeat(64), pcs)
    }

    @Test
    fun warpEndpointScannerReportsOnlyTestedPort() = runBlocking {
        val results = WarpEndpointScanner.scan(
            mode = WarpScanMode.WIREGUARD,
            candidates = listOf(WarpEndpointCandidate("127.0.0.1", 8742)),
            rounds = 1,
            timeoutMs = 150,
            concurrency = 1,
        )
        assertEquals(1, results.size)
        assertEquals(443, results[0].port)
        assertEquals("127.0.0.1:443", results[0].endpoint)
    }
}
