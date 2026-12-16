package io.nekohasekai.sagernet.ui.settings

import io.nekohasekai.sagernet.database.SettingValidators
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.Tags
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Vless
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsParityTest {

    private fun testVless(useXray: Boolean = false): Vless = Vless().apply {
        server = "185.157.217.124"
        serverPort = 443
        uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
        tls.enabled = true
        tls.server_name = "example.com"
        if (useXray) {
            coreType = "xray"
        }
    }

    @Test
    fun tunPrivateRangesAndCidrsValidateAndNormalize() {
        assertEquals("", SettingChecks.privateRange("10.0.0.0/8"))
        assertEquals("", SettingChecks.privateRange("fc00::/7"))
        assertTrue(SettingValidators.isPrivateRange("192.168.0.0/16"))
        assertFalse(SettingValidators.isPrivateRange("0.0.0.0/0"))
        assertFalse(SettingValidators.isPrivateRange("::/0"))

        assertEquals("192.168.1.5/32", SettingChecks.withPrefixLength("192.168.1.5"))
        assertEquals("fd00::1/128", SettingChecks.withPrefixLength("fd00::1/128"))
        assertEquals("10.0.0.0/8", SettingChecks.withPrefixLength("10.0.0.0/8"))

        assertTrue(SettingValidators.isCidr(SettingsRegistry.DEFAULT_TUN_IPV4_CIDR, ipv6 = false))
        assertTrue(SettingValidators.isCidr(SettingsRegistry.DEFAULT_TUN_IPV6_CIDR, ipv6 = true))
        assertFalse(SettingValidators.isCidr(SettingsRegistry.DEFAULT_TUN_IPV6_CIDR, ipv6 = false))
        assertFalse(SettingValidators.isCidr("172.19.0.1", ipv6 = false))
        assertTrue(SettingsRegistry.DEFAULT_PRIVATE_RANGES.all(SettingValidators::isPrivateRange))
    }

    @Test
    fun configGeneratorEmitsApiDashboardServiceWhenApiPortPositive() {
        val profile = testVless()
        val res = ConfigGenerator(
            profiles = ProfileProvider { if (it == 1L) profile else null },
            settings = GeneratorSettings(
                vpnMode = true,
                apiPort = 9095,
                apiSecret = "test-secret",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(res.error, res.ok)

        val root = JsonInput.parseObject(res.coreConfig)
        val services = root.array("services").filterIsInstance<JsonObject>()
        val api = services.firstOrNull { it.string("type") == "api" }
        assertNotNull(api)
        assertEquals("127.0.0.1", api?.string("listen"))
        assertEquals(9095, api?.int("listen_port"))
        assertEquals("test-secret", api?.string("secret"))
        val dashboard = api?.obj("dashboard")
        assertTrue(dashboard?.bool("enabled") == true)
    }

    @Test
    fun configGeneratorRespectsDisableMixedInboundCustomInboundAndXrayLogLevel() {
        val profile = testVless(useXray = true)
        val res = ConfigGenerator(
            profiles = ProfileProvider { if (it == 1L) profile else null },
            settings = GeneratorSettings(
                vpnMode = true,
                mixedInboundEnabled = false,
                customInboundJson = """{"inbounds":[{"type":"socks","tag":"custom-socks","listen":"127.0.0.1","listen_port":1088}]}""",
                xrayLogLevel = "debug",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(res.error, res.ok)

        val root = JsonInput.parseObject(res.coreConfig)
        val inbounds = root.array("inbounds").filterIsInstance<JsonObject>()
        assertNull(inbounds.firstOrNull { it.string("tag") == Tags.MIXED_IN })
        assertNotNull(inbounds.firstOrNull { it.string("tag") == Tags.TUN_IN })
        assertNotNull(inbounds.firstOrNull { it.string("tag") == "custom-socks" && it.int("listen_port") == 1088 })

        assertNotNull(res.xrayConfig)
        val xrayRoot = JsonInput.parseObject(res.xrayConfig!!)
        assertEquals("debug", xrayRoot.obj("log").string("loglevel"))
    }

    @Test
    fun configGeneratorAppliesPresetMuxCustomFragmentAndTlsTricks() {
        val profile = testVless()
        val res = ConfigGenerator(
            profiles = ProfileProvider { if (it == 1L) profile else null },
            settings = GeneratorSettings(vpnMode = true),
            buildContext = BuildContext(
                muxDefaultOn = true,
                muxProtocol = "h2mux",
                muxMode = "max_connections",
                muxMaxConnections = 6,
                muxMinStreams = 2,
                muxBrutal = true,
                muxBrutalUpMbps = 50,
                muxBrutalDownMbps = 100,
                fragmentImplementation = "custom",
                fragmentDefaultOn = true,
                fragmentSize = "12-40",
                fragmentSleep = "3-8",
                tlsTricksDefaultOn = true,
            ),
        ).build(1L)
        assertTrue(res.error, res.ok)

        val root = JsonInput.parseObject(res.coreConfig)
        val proxyOut = root.array("outbounds").filterIsInstance<JsonObject>()
            .firstOrNull { it.string("tag") == Tags.PROXY }
        assertNotNull(proxyOut)

        val mux = proxyOut?.obj("multiplex")
        assertTrue(mux?.bool("enabled") == true)
        assertEquals("h2mux", mux?.string("protocol"))
        assertEquals(6, mux?.int("max_connections"))
        assertEquals(2, mux?.int("min_streams"))
        val brutal = mux?.obj("brutal")
        assertTrue(brutal?.bool("enabled") == true)
        assertEquals(50, brutal?.int("up_mbps"))
        assertEquals(100, brutal?.int("down_mbps"))

        val dialFragment = proxyOut?.obj("tls_fragment")
        assertTrue(dialFragment?.bool("enabled") == true)
        assertEquals("12-40", dialFragment?.string("size"))
        assertEquals("3-8", dialFragment?.string("sleep"))

        val tls = proxyOut?.obj("tls")
        assertTrue(tls?.obj("tls_tricks")?.bool("mixedcase_sni") == true)
    }
}
