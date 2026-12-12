package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Socks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM regression tests verifying that batch URL-test config generation
 * ([ConfigGenerator.buildTest]) shares a single listening Xray bridge across
 * all sing-box profiles in a group using a Custom Xray Config front proxy,
 * instead of overwriting `state.xrayConfig` per profile and leaving earlier
 * bridge ports closed (`connection refused`).
 */
class FrontProxyBatchTestFixTest {

    private fun makeCustomXrayFullConfig(tag: String = "front-xray"): Custom = Custom().apply {
        name = tag
        subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
        config = """
            {
              "inbounds": [
                {
                  "tag": "socks-in",
                  "listen": "127.0.0.1",
                  "port": 10808,
                  "protocol": "socks",
                  "settings": { "udp": true }
                }
              ],
              "outbounds": [
                {
                  "tag": "proxy",
                  "protocol": "freedom",
                  "settings": {}
                }
              ]
            }
        """.trimIndent()
    }

    private fun makeSingBoxSocks(host: String, port: Int): Socks = Socks().apply {
        name = "socks-$host"
        server = host
        serverPort = port
    }

    private fun makeCustomXrayOutbound(host: String, port: Int): Custom = Custom().apply {
        name = "xray-$host"
        subtype = Custom.CUSTOM_XRAY_OUTBOUND
        config = """
            {
              "protocol": "socks",
              "settings": {
                "servers": [
                  { "address": "$host", "port": $port }
                ]
              }
            }
        """.trimIndent()
    }

    @Test
    fun batchTestSharesSingleCustomXrayFrontProxyBridgeAcrossAllProfiles() {
        val frontProxyId = 500L
        val candidateIds = listOf(101L, 102L, 103L, 104L)
        val profilesById = linkedMapOf<Long, Outbound>(
            101L to makeSingBoxSocks("198.51.100.1", 1080),
            102L to makeSingBoxSocks("198.51.100.2", 1080),
            103L to makeSingBoxSocks("198.51.100.3", 1080),
            104L to makeSingBoxSocks("198.51.100.4", 1080),
        )
        // Return a fresh Custom instance per lookup to mirror DB-backed ProfileProvider behavior.
        val provider = ProfileProvider { id ->
            if (id == frontProxyId) makeCustomXrayFullConfig() else profilesById[id]
        }

        val generator = ConfigGenerator(provider, GeneratorSettings())
        val candidates = candidateIds.map { id ->
            TestCandidate(id = id, frontProxyId = frontProxyId, groupName = "openproxy")
        }
        val generated = generator.buildTest(candidates)

        assertTrue("Expected test config generation to succeed: ${generated.error}", generated.ok)
        assertTrue("Expected no skipped candidates, got: ${generated.skipped}", generated.skipped.isEmpty())
        assertEquals(candidateIds.size, generated.outboundTags.size)
        assertFalse("Shared front-proxy full config should live in xrayFullConfigs, not xrayConfig", generated.needXray)
        assertNull(generated.xrayConfig)
        assertEquals(
            "All profiles sharing one Custom Xray Config front proxy must share a single Xray instance",
            1,
            generated.xrayFullConfigs.size,
        )

        val xrayJson = JsonInput.parseObject(generated.xrayFullConfigs[0])
        val xrayInbounds = xrayJson.array("inbounds")
        assertEquals(1, xrayInbounds.size)
        val bridgeInbound = xrayInbounds[0] as JsonObject
        val listeningPort = bridgeInbound.int("port")
        assertTrue("Expected valid listening bridge port, got $listeningPort", listeningPort in 1..65535)
        val accounts = bridgeInbound.obj("settings").array("accounts")
        assertEquals(1, accounts.size)
        val bridgeAccount = accounts[0] as JsonObject
        val bridgeUser = bridgeAccount.string("user")
        val bridgePass = bridgeAccount.string("pass")
        assertTrue(bridgeUser.isNotEmpty())
        assertEquals(bridgeUser, bridgePass)

        val coreJson = JsonInput.parseObject(generated.coreConfig)
        val outboundsByTag = HashMap<String, JsonObject>()
        for (item in coreJson.array("outbounds")) {
            val obj = item as JsonObject
            outboundsByTag[obj.string("tag")] = obj
        }

        for (id in candidateIds) {
            val entryTag = "proxy-$id-0"
            val bridgeTag = "proxy-$id-1"
            val entry = outboundsByTag[entryTag]
            val bridge = outboundsByTag[bridgeTag]
            assertNotNull("Missing entry outbound $entryTag", entry)
            assertNotNull("Missing bridge outbound $bridgeTag", bridge)
            assertEquals(bridgeTag, entry!!.string("detour"))
            assertEquals("socks", bridge!!.string("type"))
            assertEquals("127.0.0.1", bridge.string("server"))
            assertEquals(listeningPort, bridge.int("server_port"))
            assertEquals(bridgeUser, bridge.string("username"))
            assertEquals(bridgePass, bridge.string("password"))
        }
    }

    @Test
    fun batchTestWithCustomXrayFrontProxyAndMixedXrayProfilesDoesNotClobberConfigs() {
        val frontProxyId = 500L
        val singBoxId1 = 201L
        val singBoxId2 = 202L
        val xrayInFrontGroupId = 203L
        val standaloneXrayId = 204L

        val provider = ProfileProvider { id ->
            when (id) {
                frontProxyId -> makeCustomXrayFullConfig()
                singBoxId1 -> makeSingBoxSocks("198.51.100.11", 1080)
                singBoxId2 -> makeSingBoxSocks("198.51.100.12", 1080)
                xrayInFrontGroupId -> makeCustomXrayOutbound("198.51.100.13", 1080)
                standaloneXrayId -> makeCustomXrayOutbound("198.51.100.14", 1080)
                else -> null
            }
        }

        val generator = ConfigGenerator(provider, GeneratorSettings())
        val generated = generator.buildTest(
            listOf(
                TestCandidate(id = singBoxId1, frontProxyId = frontProxyId, groupName = "openproxy"),
                TestCandidate(id = xrayInFrontGroupId, frontProxyId = frontProxyId, groupName = "openproxy"),
                TestCandidate(id = singBoxId2, frontProxyId = frontProxyId, groupName = "openproxy"),
                TestCandidate(id = standaloneXrayId, groupName = "other"),
            )
        )

        assertTrue("Expected mixed batch build to succeed: ${generated.error}", generated.ok)
        assertEquals(
            "Xray hop chained with Custom Xray full config must be skipped cleanly",
            setOf(xrayInFrontGroupId),
            generated.skipped.keys,
        )
        assertTrue(
            generated.skipped[xrayInFrontGroupId].orEmpty().contains("Custom Xray full config cannot be combined"),
        )
        assertEquals(
            setOf("proxy-$singBoxId1-0", "proxy-$singBoxId2-0", "proxy-$standaloneXrayId-0"),
            generated.outboundTags.toSet(),
        )

        // Independent Xray profile stays in xrayConfig, while shared front-proxy full config stays in xrayFullConfigs.
        assertTrue(generated.needXray)
        assertNotNull(generated.xrayConfig)
        assertEquals(1, generated.xrayFullConfigs.size)

        val frontXrayPort = (JsonInput.parseObject(generated.xrayFullConfigs[0]).array("inbounds")[0] as JsonObject).int("port")
        val regularXrayPort = (JsonInput.parseObject(generated.xrayConfig!!).array("inbounds")[0] as JsonObject).int("port")
        assertTrue(frontXrayPort > 0 && regularXrayPort > 0 && frontXrayPort != regularXrayPort)

        val coreOutbounds = JsonInput.parseObject(generated.coreConfig).array("outbounds")
            .map { it as JsonObject }
            .associateBy { it.string("tag") }
        assertEquals(frontXrayPort, coreOutbounds["proxy-$singBoxId1-1"]!!.int("server_port"))
        assertEquals(frontXrayPort, coreOutbounds["proxy-$singBoxId2-1"]!!.int("server_port"))
        assertEquals(regularXrayPort, coreOutbounds["proxy-$standaloneXrayId-0"]!!.int("server_port"))
    }
}
