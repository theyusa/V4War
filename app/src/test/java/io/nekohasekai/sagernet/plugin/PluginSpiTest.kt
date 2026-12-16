package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.ui.profile.PluginSettingsActivity
import io.nekohasekai.sagernet.ui.profile.settingsActivityFor
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSpiTest {

    @After
    fun tearDown() {
        PluginManager.setPluginsForTest(null)
    }

    @Test
    fun unsupportedPluginSchemeWithoutInstalledPluginGivesClearMessage() {
        PluginManager.setPluginsForTest(emptyList())
        val result = ProfileImport.parse("mieru://token@example.com:443#MieruNode")
        assertTrue(result.outbounds.isEmpty())
        assertTrue(result.reports.isNotEmpty())
        val msg = result.reports.first().issues.joinToString { it.message }
        assertTrue("Expected installable plugin message, got: $msg", msg.contains("installable protocol plugin"))
    }

    @Test
    fun installedPluginImportsAndBridgesToSingBoxAndXray() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    packageName = "io.v4war.plugin.juicity",
                    label = "Juicity Plugin",
                    protocolType = "juicity",
                    schemes = listOf("juicity"),
                    binaryName = "libjuicity.so",
                    versionName = "1.0.0",
                ),
            ),
        )

        val imported = ProfileImport.parse("juicity://uuid:password@example.com:443#JuicityNode")
        assertEquals(1, imported.outbounds.size)
        val outbound = imported.outbounds.first() as PluginOutbound
        assertEquals("juicity", outbound.protocolType)
        assertEquals("JuicityNode", outbound.name)

        outbound.localPort = 41234
        val sb = outbound.build(BuildContext.DEFAULT)
        assertTrue(sb.ok)
        assertEquals("socks", sb.json.string("type"))
        assertEquals("127.0.0.1", sb.json.string("server"))
        assertEquals(41234, sb.json.int("server_port"))

        val xray = outbound.buildXray(BuildContext.DEFAULT)
        assertTrue(xray.ok)
        assertEquals("socks", xray.json.string("protocol"))
        val server0 = xray.json.obj("settings").array("servers")[0] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertEquals("127.0.0.1", server0.string("address"))
        assertEquals(41234, server0.int("port"))
    }

    @Test
    fun missingPluginRefusesBuildWithHelpfulError() {
        PluginManager.setPluginsForTest(emptyList())
        val outbound = PluginOutbound().apply {
            protocolType = "mieru"
            server = "example.com"
            serverPort = 443
            localPort = 41235
        }
        val sb = outbound.build(BuildContext.DEFAULT)
        assertFalse(sb.ok)
        assertTrue(sb.error.contains("installed protocol plugin"))
    }

    @Test
    fun metadataParserSupportsV4WarLiteAndSagernetManifestFormats() {
        val v4war = PluginManager.parsePluginMetadata(
            packageName = "tr.theyusa.v4war.plugin.mieru",
            label = "Mieru",
            values = mapOf(
                PluginManager.META_V4WAR_PROTOCOL_TYPE to "mieru",
                PluginManager.META_V4WAR_SCHEMES to "mieru,mierus",
                PluginManager.META_V4WAR_BINARY_NAME to "libmieru.so",
            ),
            versionName = "2.0.0",
        )
        assertNotNull(v4war)
        assertEquals("mieru", v4war!!.protocolType)
        assertEquals(listOf("mieru", "mierus"), v4war.schemes)
        assertEquals("libmieru.so", v4war.binaryName)

        val lite = PluginManager.parsePluginMetadata(
            packageName = "io.v4war.lite.plugin.dnstt",
            label = "DNSTT",
            values = mapOf(
                PluginManager.META_PROTOCOL_TYPE to "dnstt",
                PluginManager.META_SCHEMES to "dnst dnstt",
                PluginManager.META_BINARY_NAME to "libdnstt.so",
            ),
        )
        assertNotNull(lite)
        assertEquals("dnstt", lite!!.protocolType)
        assertEquals(listOf("dnst", "dnstt"), lite.schemes)

        val sagernet = PluginManager.parsePluginMetadata(
            packageName = "io.nekohasekai.sagernet.plugin.juicity",
            label = "Juicity (SagerNet)",
            values = mapOf(
                PluginManager.META_SAGERNET_ID to "juicity-plugin",
                PluginManager.META_SAGERNET_EXECUTABLE to "libjuicity.so",
            ),
        )
        assertNotNull(sagernet)
        assertEquals("juicity", sagernet!!.protocolType)
        assertEquals(listOf("juicity"), sagernet.schemes)
        assertEquals("libjuicity.so", sagernet.binaryName)
    }

    @Test
    fun missingPluginCatalogSchemesReportHelpfulPluginError() {
        PluginManager.setPluginsForTest(emptyList())
        val uris = listOf(
            "dnstt://dns.example.com:53#DnsttNode" to "DNSTT",
            "tor://snowflake?url=https://example.com#TorNode" to "Tor",
            "naive://user:pass@example.com:443#NaiveNode" to "NaiveProxy",
            "slipnet://example.com:53#SlipNode" to "SlipNet",
            "masterdns://example.com:53#MasterNode" to "MasterDNS",
        )
        for ((uri, expectedName) in uris) {
            val result = ProfileImport.parse(uri)
            assertTrue("Expected empty outbounds for uninstalled $uri", result.outbounds.isEmpty())
            val msg = result.reports.first().issues.joinToString { it.message }
            assertTrue("Expected $expectedName plugin notice for $uri, got: $msg", msg.contains(expectedName))
            assertTrue("Expected installable protocol plugin notice for $uri, got: $msg", msg.contains("installable protocol plugin"))
        }
    }

    @Test
    fun installedCatalogPluginsImportRoundTripJsonAndBuildViaConfigGenerator() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.dnstt",
                    label = "DNSTT",
                    protocolType = "dnstt",
                    schemes = listOf("dnst", "dnstt"),
                    binaryName = "libdnstt.so",
                    versionName = "1.0.0",
                ),
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.tor",
                    label = "Tor",
                    protocolType = "tor",
                    schemes = listOf("tor"),
                    binaryName = "libtor.so",
                    versionName = "1.0.0",
                ),
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.naive",
                    label = "NaiveProxy",
                    protocolType = "naive",
                    schemes = listOf("naive", "naive+https", "naive+quic"),
                    binaryName = "libnaive.so",
                    versionName = "1.0.0",
                ),
            ),
        )

        val dnsttImport = ProfileImport.parse("dnstt://resolver.example.com:53?pubkey=abcd#DnsttNode")
        assertEquals(1, dnsttImport.outbounds.size)
        val torImport = ProfileImport.parse("tor://bridge#TorNode")
        assertEquals(1, torImport.outbounds.size)

        val naiveImport = ProfileImport.parse("naive://user:pass@example.com:443#NaiveNode")
        assertEquals(1, naiveImport.outbounds.size)
        val outbound = (naiveImport.outbounds.first() as PluginOutbound).apply {
            localPort = 42345
            extraConfig = jsonObjectOf("concurrency" to 2)
        }

        val json = outbound.exportToJson()
        val parsed = OutboundFactory.fromJson(json) as? PluginOutbound
        assertNotNull(parsed)
        assertEquals("naive", parsed!!.protocolType)
        assertEquals("tr.theyusa.v4war.plugin.naive", parsed.pluginPackage)
        assertEquals(42345, parsed.localPort)
        assertEquals(2, parsed.extraConfig.int("concurrency"))

        val sbConfig = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) parsed else null },
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue("Expected sing-box ConfigGenerator success, got: ${sbConfig.error}", sbConfig.ok)
        val sbCore = JSONObject(sbConfig.coreConfig)
        val sbOutbounds = sbCore.getJSONArray("outbounds")
        val proxyOut = (0 until sbOutbounds.length())
            .map { sbOutbounds.getJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" }
        assertNotNull(proxyOut)
        assertEquals("socks", proxyOut!!.getString("type"))
        assertEquals("127.0.0.1", proxyOut.getString("server"))
        assertEquals(42345, proxyOut.getInt("server_port"))

        parsed.coreType = CoreType.XRAY.value
        val xrayConfig = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) parsed else null },
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue("Expected Xray ConfigGenerator success, got: ${xrayConfig.error}", xrayConfig.ok)
        assertTrue(xrayConfig.needXray)
        val xrayRoot = JSONObject(xrayConfig.xrayConfig!!)
        val xrayOutbounds = xrayRoot.getJSONArray("outbounds")
        val socksOut = (0 until xrayOutbounds.length())
            .map { xrayOutbounds.getJSONObject(it) }
            .firstOrNull { it.optString("protocol") == "socks" }
        assertNotNull(socksOut)
        val server0 = socksOut!!.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("127.0.0.1", server0.getString("address"))
        assertEquals(42345, server0.getInt("port"))

        assertEquals(PluginSettingsActivity::class.java, settingsActivityFor("plugin"))
    }
}
