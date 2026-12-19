package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Direct
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.plugin.ProtocolPlugin
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for Phase 4 hardening fixes:
 * - Deterministic trusted-signer plugin sorting and `supportsConfigOnlySecrets` signer enforcement
 * - Standard `Tls.*_path` and Xray `certificateFile` / `keyFile` stripping in `stripForeignState`
 * - `OutboundFactory.fromJson` wrapping pure Xray non-VLESS JSON into `Custom(CUSTOM_XRAY_OUTBOUND)`
 * - `ConfigGenerator` forwarding `buildContext` into `AutoSelectorPlanner`
 * - `ConfigGenerator.buildTestLeased` rolling back partial state on empty custom Xray full config
 * - `ChainBuilder.buildSingboxChain` never emitting `detour` on a `direct` outbound
 */
class Phase4HardeningTest {

    // -------------------------------------------------------------------------
    // 1. PluginManager deterministic sorting & PluginProcessGuard signer check
    // -------------------------------------------------------------------------

    @Test
    fun pluginManagerSortsDeterministicallyBySignerActionVersionAndPackage() {
        val untrustedNew = ProtocolPlugin(
            packageName = "com.example.a",
            label = "Untrusted New",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "2.0",
            versionCode = 20L,
            trustedSigner = false,
        )
        val trustedLegacyAction = ProtocolPlugin(
            packageName = "io.v4war.lite.plugin.mieru",
            label = "Trusted Legacy",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "1.0",
            versionCode = 10L,
            trustedSigner = true,
        )
        val trustedOld = ProtocolPlugin(
            packageName = "tr.theyusa.v4war.plugin.mieru",
            label = "Trusted V4War Old",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "1.0",
            versionCode = 10L,
            trustedSigner = true,
        )
        val trustedNew = trustedOld.copy(
            packageName = "tr.theyusa.v4war.plugin.mieru.b",
            label = "Trusted V4War New",
            versionCode = 15L,
        )

        val priority = mapOf(
            (trustedLegacyAction.packageName to "mieru") to 1,
            (trustedOld.packageName to "mieru") to 0,
            (trustedNew.packageName to "mieru") to 0,
            (untrustedNew.packageName to "mieru") to 0,
        )

        val orderA = PluginManager.sortPlugins(
            listOf(untrustedNew, trustedLegacyAction, trustedOld, trustedNew),
            priority,
        )
        val orderB = PluginManager.sortPlugins(
            listOf(trustedNew, untrustedNew, trustedOld, trustedLegacyAction),
            priority,
        )

        assertEquals(orderA, orderB)
        assertEquals(
            listOf(
                trustedNew.packageName,
                trustedOld.packageName,
                trustedLegacyAction.packageName,
                untrustedNew.packageName,
            ),
            orderA.map { it.packageName },
        )
    }

    @Test
    fun supportsConfigOnlySecretsRequiresTrustedSignerAndOfficialPrefix() {
        val officialTrusted = ProtocolPlugin(
            packageName = "tr.theyusa.v4war.plugin.naive",
            label = "Naive",
            protocolType = "naive",
            schemes = listOf("naive"),
            binaryName = "libnaive.so",
            versionName = "1.0",
            trustedSigner = true,
        )
        val officialImpostor = officialTrusted.copy(trustedSigner = false)
        val thirdPartyTrusted = officialTrusted.copy(packageName = "com.example.naive")

        assertTrue(PluginProcessGuard.supportsConfigOnlySecrets(officialTrusted))
        assertFalse(PluginProcessGuard.supportsConfigOnlySecrets(officialImpostor))
        assertFalse(PluginProcessGuard.supportsConfigOnlySecrets(thirdPartyTrusted))
    }

    // -------------------------------------------------------------------------
    // 2. stripForeignState gaps (Tls.*_path & Xray certificateFile/keyFile)
    // -------------------------------------------------------------------------

    @Test
    fun baseOutboundStripForeignStateClearsTlsLocalPaths() {
        val vless = Vless().apply {
            server = "203.0.113.10"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true
            tls.certificate_path = "/etc/ssl/ca.pem"
            tls.client_certificate_path = "/etc/ssl/client.pem"
            tls.client_key_path = "/etc/ssl/client.key"
        }
        vless.stripForeignState(mutableListOf())

        assertEquals("", vless.tls.certificate_path)
        assertEquals("", vless.tls.client_certificate_path)
        assertEquals("", vless.tls.client_key_path)
    }

    @Test
    fun customXrayStripForeignStateRemovesCertificateFileAndKeyFile() {
        val custom = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = """
                {
                  "protocol": "vless",
                  "settings": {"vnext": [{"address": "203.0.113.10", "port": 443, "users": [{"id": "11111111-1111-1111-1111-111111111111"}]}]},
                  "streamSettings": {
                    "network": "raw",
                    "security": "tls",
                    "tlsSettings": {
                      "certificates": [
                        {
                          "certificateFile": "/data/local/tmp/cert.pem",
                          "keyFile": "/data/local/tmp/key.pem"
                        }
                      ]
                    }
                  }
                }
            """.trimIndent()
        }
        val issues = mutableListOf<Issue>()
        custom.stripForeignState(issues)

        val parsed = JsonInput.parseObject(custom.config)
        val cert = parsed.obj("streamSettings").obj("tlsSettings").array("certificates")[0] as JsonObject
        assertFalse(cert.contains("certificateFile"))
        assertFalse(cert.contains("keyFile"))
        assertTrue(issues.isNotEmpty())
    }

    // -------------------------------------------------------------------------
    // 2. OutboundFactory.fromJson pure Xray non-VLESS JSON
    // -------------------------------------------------------------------------

    @Test
    fun outboundFactoryFromJsonWrapsPureXrayVmessJsonAsCustomXrayOutbound() {
        val pureXrayVmess = JsonInput.parseObject(
            """
            {
              "tag": "xray-vmess-node",
              "protocol": "vmess",
              "settings": {
                "vnext": [
                  {
                    "address": "198.51.100.42",
                    "port": 443,
                    "users": [{"id": "11111111-1111-1111-1111-111111111111"}]
                  }
                ]
              },
              "streamSettings": {"network": "ws"}
            }
            """.trimIndent(),
        )
        val parsed = OutboundFactory.fromJson(pureXrayVmess)
        assertNotNull(parsed)
        assertTrue(parsed is Custom)
        val custom = parsed as Custom
        assertEquals(Custom.CUSTOM_XRAY_OUTBOUND, custom.subtype)
        assertEquals("xray-vmess-node", custom.name)
        assertTrue(custom.config.contains("198.51.100.42"))
    }

    // -------------------------------------------------------------------------
    // 2. ConfigGenerator forwards BuildContext to AutoSelectorPlanner
    // -------------------------------------------------------------------------

    @Test
    fun configGeneratorForwardsBuildContextToAutoSelectorPlanner() {
        val landingAuto = Vless().apply {
            name = "LandingAuto"
            server = "198.51.100.10"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.AUTO.value
        }
        val frontAuto = Vless().apply {
            name = "FrontAuto"
            server = "198.51.100.11"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.AUTO.value
        }
        val memberSingBoxOnly = Socks().apply {
            name = "Socks4Only"
            server = "198.51.100.12"
            serverPort = 1080
            version = 4
        }
        val selector = AutoSelector().apply {
            name = "Auto"
            gids = mutableListOf(10L)
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> selector
                101L -> memberSingBoxOnly
                201L -> landingAuto
                202L -> frontAuto
                else -> null
            }
        }
        val store = SelectorStore { gid ->
            if (gid == 10L) {
                SelectorGroup(
                    id = 10L,
                    name = "DualCorePool",
                    landingProxyId = 201L,
                    frontProxyId = 202L,
                    landingProxy = landingAuto,
                    frontProxy = frontAuto,
                    members = listOf(SelectorMember(101L, memberSingBoxOnly, latency = 30, latencyAt = 1000L, testCountry = "DE")),
                )
            } else {
                null
            }
        }
        val routing = RoutingInput(
            profile = RouteProfile.defaultProfile(),
            catalog = RuleSetCatalog(emptyList()),
            selectors = store,
        )

        val singBoxCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext(defaultCore = "sing-box"),
            routing = routing,
            clock = { 1010L },
        ).build(1L)
        assertTrue("Expected success under sing-box default: ${singBoxCfg.error}", singBoxCfg.ok)

        val xrayCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext(defaultCore = "xray"),
            routing = routing,
            clock = { 1010L },
        ).build(1L)
        assertFalse("Expected AutoSelector failure under defaultCore=xray due to >2 core transitions", xrayCfg.ok)
    }

    // -------------------------------------------------------------------------
    // 3. ConfigGenerator.buildTest rollback & ChainBuilder direct detour guard
    // -------------------------------------------------------------------------

    @Test
    fun buildTestSkipsEmptyXrayFullConfigWithoutLeakingState() {
        val validSocks = Socks().apply {
            name = "Valid"
            server = "198.51.100.50"
            serverPort = 1080
        }
        val emptyXrayFull = Custom().apply {
            name = "EmptyXrayFull"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = "{}"
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> emptyXrayFull
                2L -> validSocks
                else -> null
            }
        }
        val gen = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput.DEFAULT,
        )
        val result = gen.buildTest(listOf(TestCandidate(1L), TestCandidate(2L)))
        assertTrue("Valid candidate must still build cleanly: ${result.error}", result.ok)
        assertEquals(1, result.outboundTags.size)
        assertTrue(result.tagToProfileId.values.contains(2L))
    }

    @Test
    fun chainBuilderNeverAssignsDetourToDirectOutbound() {
        val directHop = Direct().apply { name = "DirectHop" }
        val exitHop = Socks().apply {
            name = "Exit"
            server = "198.51.100.60"
            serverPort = 1080
        }
        val chain = Chain().apply {
            name = "DirectBeforeExit"
            list = arrayListOf(10L, 20L)
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> chain
                10L -> directHop
                20L -> exitHop
                else -> null
            }
        }
        val gen = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(
                profile = RouteProfile.defaultProfile(),
                catalog = RuleSetCatalog(emptyList()),
                selectors = SelectorStore.NONE,
            ),
        )
        val cfg = gen.build(1L)
        assertTrue("Config build failed: ${cfg.error}", cfg.ok)
        val root = JsonInput.parseObject(cfg.coreConfig)
        for (item in root.array("outbounds")) {
            val obj = item as? JsonObject ?: continue
            if (obj.string("type") == "direct") {
                assertFalse(
                    "Direct outbound '${obj.string("tag")}' must never have a detour field",
                    obj.contains("detour"),
                )
            }
        }
    }
}
