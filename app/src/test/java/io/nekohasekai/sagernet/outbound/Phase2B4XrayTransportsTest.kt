package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Vless
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2B4XrayTransportsTest {

    @Test
    fun vlessMkcpLinkUpgradesLegacyMaskAndRoundTrips() {
        val link = "vless://11111111-1111-1111-1111-111111111111@example.com:443?type=kcp&mtu=1200&tti=25&headerType=srtp&seed=myseed#mKCP"
        val vless = Vless().apply { assertTrue(parseFromLink(link)) }
        assertEquals(CoreType.XRAY, vless.effectiveCore(BuildContext.DEFAULT))
        assertEquals("kcp", vless.transport.type)
        assertEquals(1200L, vless.transport.kcp.mtu)
        assertEquals(25L, vless.transport.kcp.tti)

        val udpMasks = vless.transport.finalmask.array("udp").filterIsInstance<JsonObject>()
        assertTrue(udpMasks.any { it.string("type") == "mkcp-legacy" })

        val built = vless.buildXray(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        val stream = built.json.obj("streamSettings")
        assertEquals("kcp", stream.string("network"))
        assertEquals(1200L, stream.obj("kcpSettings").integer("mtu"))
        assertEquals(25L, stream.obj("kcpSettings").integer("tti"))
        assertTrue(stream.obj("finalmask").array("udp").isNotEmpty())

        // JSON export/parse round-trip
        val jsonRt = Vless().apply {
            assertTrue(parseFromJson(vless.exportToJson()))
        }
        assertEquals("kcp", jsonRt.transport.type)
        assertEquals(1200L, jsonRt.transport.kcp.mtu)
        assertEquals(25L, jsonRt.transport.kcp.tti)
        assertTrue(jsonRt.transport.finalmask.array("udp").isNotEmpty())

        // Link export/parse round-trip
        val linkRt = Vless().apply { assertTrue(parseFromLink(vless.exportToLink())) }
        assertEquals("kcp", linkRt.transport.type)
        assertEquals(1200L, linkRt.transport.kcp.mtu)
        assertEquals(25L, linkRt.transport.kcp.tti)
        assertTrue(linkRt.transport.finalmask.array("udp").isNotEmpty())
    }

    @Test
    fun vlessRawWithFinalmaskRoutesToXrayAndPreservesFinalmask() {
        val fm = """{"tcp":[{"type":"header-custom"}]}"""
        val encoded = java.net.URLEncoder.encode(fm, "UTF-8")
        val link = "vless://11111111-1111-1111-1111-111111111111@example.com:443?type=tcp&security=tls&sni=example.com&fm=$encoded#FM"
        val vless = Vless().apply { assertTrue(parseFromLink(link)) }
        assertEquals(CoreType.XRAY, vless.effectiveCore(BuildContext.DEFAULT))
        assertTrue(vless.transport.isRaw())
        assertTrue(vless.transport.finalmask.array("tcp").isNotEmpty())

        val exportedJson = vless.exportToJson()
        assertTrue(exportedJson.obj("transport").obj("finalmask").array("tcp").isNotEmpty())

        val built = vless.buildXray(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        val stream = built.json.obj("streamSettings")
        assertEquals("raw", stream.string("network"))
        assertTrue(stream.obj("finalmask").array("tcp").isNotEmpty())
    }

    @Test
    fun vlessXdriveS3BuildsXdriveSettingsFrontAddressAndRoundTripsJson() {
        val vless = Vless().apply {
            server = "s3.example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            transport.type = "xdrive"
            transport.xdrive.apply {
                service = "s3"
                remoteFolder = "tunnel/"
                secrets = mutableListOf("AKIA12345", "SECRET12345")
                s3Endpoint = "https://s3.us-east-1.amazonaws.com"
                s3Region = "us-east-1"
                s3Bucket = "v4war-bucket"
                s3PathStyle = true
                frontAddress = "104.18.0.1"
                frontPort = 8443
            }
        }
        assertEquals(CoreType.XRAY, vless.effectiveCore(BuildContext.DEFAULT))

        val built = vless.buildXray(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        val stream = built.json.obj("streamSettings")
        assertEquals("xdrive", stream.string("network"))
        assertEquals("104.18.0.1", stream.string("address"))
        assertEquals(8443, stream.int("port"))
        val xd = stream.obj("xdriveSettings")
        assertEquals("s3", xd.string("service"))
        assertEquals("tunnel/", xd.string("remoteFolder"))
        assertEquals("v4war-bucket", xd.obj("s3").string("bucket"))

        // JSON export/parse round-trip
        val rt = Vless().apply {
            assertTrue(parseFromJson(vless.exportToJson()))
        }
        assertEquals("xdrive", rt.transport.type)
        assertEquals("s3", rt.transport.xdrive.service)
        assertEquals("104.18.0.1", rt.transport.xdrive.frontAddress)
        assertEquals(8443, rt.transport.xdrive.frontPort)
        assertEquals(listOf("AKIA12345", "SECRET12345"), rt.transport.xdrive.secrets)

        // Xray streamSettings JSON import also works
        val xrayInbound = JsonInput.parseObject(
            """
            {
              "protocol": "vless",
              "settings": {"vnext":[{"address":"s3.example.com","port":443,"users":[{"id":"11111111-1111-1111-1111-111111111111"}]}]},
              "streamSettings": ${stream.toCompact()}
            }
            """.trimIndent(),
        )
        val fromXray = OutboundFactory.fromJson(xrayInbound) as? Vless
        assertNotNull(fromXray)
        assertEquals("xdrive", fromXray!!.transport.type)
        assertEquals("104.18.0.1", fromXray.transport.xdrive.frontAddress)
        assertEquals(8443, fromXray.transport.xdrive.frontPort)
    }

    @Test
    fun configGeneratorEndToEndProducesXrayMkcpAndFinalMask() {
        val vless = Vless().apply {
            assertTrue(
                parseFromLink(
                    "vless://11111111-1111-1111-1111-111111111111@203.0.113.5:8443?type=kcp&mtu=1280&tti=20&fm=%7B%22udp%22%3A%5B%7B%22type%22%3A%22xdns%22%7D%5D%7D#e2e-mkcp"
                )
            )
        }

        val result = io.nekohasekai.sagernet.outbound.config.ConfigGenerator(
            profiles = io.nekohasekai.sagernet.outbound.config.ProfileProvider { id -> if (id == 1L) vless else null },
            settings = io.nekohasekai.sagernet.outbound.config.GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)

        assertTrue("Expected ConfigGenerator success, got: ${result.error}", result.ok)
        assertTrue("Expected needXray == true for mKCP profile", result.needXray)
        assertNotNull("Expected xrayConfig to be non-null", result.xrayConfig)

        val xray = org.json.JSONObject(result.xrayConfig!!)
        val outbounds = xray.getJSONArray("outbounds")
        val vlessOutbound = (0 until outbounds.length())
            .map { outbounds.getJSONObject(it) }
            .firstOrNull { it.optString("protocol") == "vless" }
        assertNotNull("Expected vless outbound in generated xrayConfig", vlessOutbound)

        val streamSettings = vlessOutbound!!.getJSONObject("streamSettings")
        assertEquals("kcp", streamSettings.getString("network"))
        assertTrue(streamSettings.has("kcpSettings"))
        assertTrue(streamSettings.has("finalmask"))
        assertEquals(1280, streamSettings.getJSONObject("kcpSettings").getInt("mtu"))
        assertEquals(20, streamSettings.getJSONObject("kcpSettings").getInt("tti"))
        assertEquals(
            "xdns",
            streamSettings.getJSONObject("finalmask").getJSONArray("udp").getJSONObject(0).getString("type"),
        )
    }
}
