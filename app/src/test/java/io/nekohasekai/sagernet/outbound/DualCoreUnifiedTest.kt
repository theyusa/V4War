package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.common.SING_BOX_TRANSPORTS
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.outbound.types.Vmess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualCoreUnifiedTest {

    @Test
    fun droppedProtocolsResolveToInvalidAndKeptTypesSucceed() {
        val dropped = listOf(
            "dnstt", "juicity", "masterdns",
            "mieru", "naive",
        )
        for (type in dropped) {
            assertTrue("$type should be InvalidOutbound", OutboundFactory.newByType(type).invalid)
        }
        val kept = listOf(
            "socks", "http", "shadowsocks", "trojan", "vmess", "vless", "xrayvless",
            "hysteria", "hysteria2", "tuic", "anytls", "trusttunnel", "snell", "masque",
            "shadowtls", "ssh", "wireguard", "openvpn", "openconnect",
            "chain", "autoselector", "custom", "direct", "plugin",
        )
        for (type in kept) {
            assertFalse("$type should construct cleanly", OutboundFactory.newByType(type).invalid)
        }
    }

    @Test
    fun fiveProtocolsSupportDualCoreAndAllowInsecure() {
        val socks = Socks().apply { server = "1.2.3.4"; serverPort = 1080; username = "u"; password = "p"; coreType = "xray" }
        assertTrue(socks.isXray(BuildContext.DEFAULT))
        val socksXray = socks.buildXray(BuildContext.DEFAULT)
        assertTrue(socksXray.ok)
        assertEquals("socks", socksXray.json.string("protocol"))

        val ss = Shadowsocks().apply { server = "1.2.3.4"; serverPort = 8388; method = "aes-256-gcm"; password = "secret"; coreType = "xray" }
        val ssXray = ss.buildXray(BuildContext.DEFAULT)
        assertTrue(ssXray.ok)
        assertEquals("shadowsocks", ssXray.json.string("protocol"))

        val trojan = Trojan().apply {
            server = "example.com"; serverPort = 443; password = "pw"
            tls.enabled = true; tls.insecure = true; tls.server_name = "example.com"
            coreType = "xray"
        }
        val trojanXray = trojan.buildXray(BuildContext.DEFAULT)
        assertTrue(trojanXray.ok)
        assertTrue(trojanXray.json.obj("streamSettings").obj("tlsSettings").bool("allowInsecure"))
        val trojanSb = trojan.build(BuildContext.DEFAULT)
        assertTrue(trojanSb.ok)
        assertTrue(trojanSb.json.obj("tls").bool("insecure"))

        val vmess = Vmess().apply {
            server = "example.com"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true; coreType = "auto"
        }
        assertFalse(vmess.isXray(BuildContext(defaultCore = "sing-box")))
        assertTrue(vmess.isXray(BuildContext(defaultCore = "xray")))
        val vmessSkipCert = vmess.buildXray(BuildContext(defaultCore = "xray", skipCert = true))
        assertTrue(vmessSkipCert.ok)
        assertTrue(vmessSkipCert.json.obj("streamSettings").obj("tlsSettings").bool("allowInsecure"))
    }

    @Test
    fun unifiedSixTransportsWorkAcrossSingBoxAndXrayAndOptionARoutesH2ToSingBox() {
        assertTrue("xhttp" in SING_BOX_TRANSPORTS)
        assertFalse("quic" in SING_BOX_TRANSPORTS)

        // XHTTP builds cleanly on both sing-box and Xray-core
        val vlessXhttp = Vless().apply {
            server = "example.com"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"
            transport.type = "xhttp"; transport.host = "cdn.example.com"; transport.path = "/xh"
            transport.xhttp.mode = "packet-up"; transport.xhttp.xPaddingBytes = "100-500"
            tls.enabled = true
        }
        val sbXhttp = vlessXhttp.build(BuildContext.DEFAULT)
        assertTrue(sbXhttp.ok)
        assertEquals("xhttp", sbXhttp.json.obj("transport").string("type"))
        assertEquals("packet-up", sbXhttp.json.obj("transport").string("mode"))
        assertEquals("100-500", sbXhttp.json.obj("transport").string("x_padding_bytes"))

        val xrayXhttp = vlessXhttp.buildXray(BuildContext(defaultCore = "xray"))
        assertTrue(xrayXhttp.ok)
        assertEquals("xhttp", xrayXhttp.json.obj("streamSettings").string("network"))
        assertEquals("packet-up", xrayXhttp.json.obj("streamSettings").obj("xhttpSettings").string("mode"))

        // Plaintext HTTP maps to Xray raw + HTTP header
        val plainHttp = Trojan().apply {
            server = "example.com"; serverPort = 80; password = "p"
            transport.type = "http"; transport.host = "cdn.example.com"; transport.path = "/api"
            tls.enabled = false
        }
        val xrayPlainHttp = plainHttp.buildXray(BuildContext(defaultCore = "xray"))
        assertTrue(xrayPlainHttp.ok)
        assertEquals("raw", xrayPlainHttp.json.obj("streamSettings").string("network"))
        assertEquals("http", xrayPlainHttp.json.obj("streamSettings").obj("rawSettings").obj("header").string("type"))

        // Option A: TLS + http (h2) stays on sing-box in AUTO mode even when global default is xray
        val tlsH2 = Vless().apply {
            server = "example.com"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"
            transport.type = "http"; transport.path = "/h2"
            tls.enabled = true
            coreType = "auto"
        }
        assertEquals(CoreType.SING_BOX, tlsH2.effectiveCore(BuildContext(defaultCore = "xray")))
    }

    @Test
    fun vlessMergesXrayVlessFeaturesAndMigratesLegacyRows() {
        val legacyJson = JsonInput.parseObject(
            """{"type":"xrayvless","tag":"X1","server":"1.2.3.4","server_port":443,"uuid":"u1","flow":"xtls-rprx-vision-udp443","encryption":"mlkem768x25519plus"}""",
        )
        val parsed = OutboundFactory.fromJson(legacyJson)
        assertNotNull(parsed)
        assertTrue(parsed is Vless)
        assertEquals(CoreType.XRAY, parsed!!.effectiveCore(BuildContext.DEFAULT))

        val v4warLink = parsed.exportJsonLink()
        assertTrue(v4warLink.startsWith("v4war://add/"))
        val roundTripped = OutboundFactory.parseLink(v4warLink)
        assertNotNull(roundTripped)
        assertEquals("X1", roundTripped!!.name)
    }

    @Test
    fun configGeneratorUsesGoAdblockHookWithoutSrsRuleSet() {
        val profile = Vless().apply {
            server = "1.2.3.4"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true
        }
        val provider = object : ProfileProvider {
            override fun get(id: Long): Outbound? = if (id == 1L) profile else null
        }
        val gen = ConfigGenerator(
            provider,
            GeneratorSettings(adblockEnable = true, vpnMode = false, trafficStats = false),
            BuildContext.DEFAULT,
            RoutingInput.DEFAULT,
        )
        val cfg = gen.build(1L)
        assertTrue("Config build failed: ${cfg.error}", cfg.ok)
        val root = JsonInput.parseObject(cfg.coreConfig)
        val servers = root.obj("dns").array("servers")
        assertTrue("AdBlock must use the core hook, not a separate DNS transport", servers.none {
            val server = it as? io.nekohasekai.sagernet.outbound.json.JsonObject
            server?.string("tag") == "adblock-dns" || server?.string("type") == "adblock"
        })

        val dnsRules = root.obj("dns").array("rules")
        assertTrue("DNS rules must not route to adblock-dns", dnsRules.none {
            (it as? io.nekohasekai.sagernet.outbound.json.JsonObject)?.string("server") == "adblock-dns"
        })

        assertEquals(true, root.obj("route")["find_process"])

        val ruleSets = root.obj("route").array("rule_set")
        assertTrue("No .srs rule_set should be emitted by default for AdBlock", ruleSets.isEmpty())
    }

    @Test
    fun processDetectionSupportsAdblockHotReloadInVpnMode() {
        val profile = Vless().apply {
            server = "1.2.3.4"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true
        }

        val provider = object : ProfileProvider {
            override fun get(id: Long): Outbound? =
                if (id == 1L) profile else null
        }

        for (vpnMode in listOf(false, true)) {
            for (adblockEnabled in listOf(false, true)) {
                for (statsEnabled in listOf(false, true)) {
                    val gen = ConfigGenerator(
                        provider,
                        GeneratorSettings(
                            vpnMode = vpnMode,
                            adblockEnable = adblockEnabled,
                            trafficStats = statsEnabled,
                        ),
                        BuildContext.DEFAULT,
                        RoutingInput.DEFAULT,
                    )

                    val cfg = gen.build(1L)
                    assertTrue("Config build failed: ${cfg.error}", cfg.ok)

                    val root = JsonInput.parseObject(cfg.coreConfig)
                    val expected = vpnMode || adblockEnabled || statsEnabled
                    val actual = root.obj("route")["find_process"] == true

                    assertEquals(
                        "vpn=$vpnMode adblock=$adblockEnabled stats=$statsEnabled",
                        expected,
                        actual,
                    )
                }
            }
        }
    }
}
