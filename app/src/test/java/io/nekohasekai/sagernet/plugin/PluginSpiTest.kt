package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val result = ProfileImport.parse("masque://token@example.com:443#MasqueNode")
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
}
