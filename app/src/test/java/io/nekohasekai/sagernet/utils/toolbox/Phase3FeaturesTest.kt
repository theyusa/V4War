package io.nekohasekai.sagernet.utils.toolbox

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.outbound.types.Socks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class Phase3FeaturesTest {

    @After
    fun tearDown() {
        Socks.gatewayResolver = { null }
    }

    @Test
    fun socksUseGatewayParsesExportsAndBuildsDynamicGateway() {
        val s = Socks()
        assertTrue(s.parseFromLink("socks5://user1:pw1@?gateway=1#Hotspot"))
        assertTrue(s.useGateway)
        assertEquals(1080, s.serverPort)
        assertTrue(s.serverAddressOptional())
        assertEquals("gateway:1080", s.displayAddress())

        val link = s.exportToLink()
        assertTrue(link.contains("gateway=1"))

        val json = s.exportToJson()
        assertTrue(json.bool("use_gateway"))
        val roundTripped = OutboundFactory.fromJson(json) as Socks
        assertTrue(roundTripped.useGateway)

        // Fails cleanly when gatewayResolver returns null
        Socks.gatewayResolver = { null }
        val noGw = roundTripped.build(BuildContext.DEFAULT)
        assertFalse(noGw.ok)
        assertTrue(noGw.error.contains("gateway"))

        // Resolves dynamic gateway into server / address for both sing-box & Xray
        Socks.gatewayResolver = { "192.168.43.1" }
        val sb = roundTripped.build(BuildContext.DEFAULT)
        assertTrue("sing-box build failed: ${sb.error}", sb.ok)
        assertEquals("192.168.43.1", sb.json.string("server"))
        assertEquals(1080, sb.json.int("server_port"))
        assertFalse("use_gateway must not leak into sing-box JSON", sb.json.contains("use_gateway"))

        val xray = roundTripped.buildXray(BuildContext.DEFAULT)
        assertTrue("Xray build failed: ${xray.error}", xray.ok)
        val server0 = xray.json.obj("settings").array("servers")[0] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertEquals("192.168.43.1", server0.string("address"))
        assertEquals(1080, server0.int("port"))
    }

    @Test
    fun resolverScannerBuildsEdnsQueryParsesResponseAndExpandsCidrs() {
        val txId = 0x1234
        val q = ResolverScannerEngine.buildEdnsQuery("t.cloudflare.com", ResolverScannerEngine.QTYPE_TXT, txId)
        assertTrue(q.size > 20)
        assertEquals(0x12, q[0].toInt() and 0xFF)
        assertEquals(0x34, q[1].toInt() and 0xFF)
        assertEquals(1, q[11].toInt() and 0xFF) // ARCOUNT=1 for EDNS0 OPT

        // Valid NOERROR + QR=1 + RA=1 + TC=0 response with 1 answer
        val validReply = ByteArray(12)
        validReply[0] = 0x12
        validReply[1] = 0x34
        validReply[2] = 0x81.toByte() // QR=1, RD=1, TC=0
        validReply[3] = 0x80.toByte() // RA=1, RCODE=0
        validReply[7] = 0x01 // ANCOUNT=1
        val parsed = ResolverScannerEngine.parseDnsResponse(validReply, validReply.size, txId)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.rcode)
        assertTrue(parsed.recursionAvailable)
        assertFalse(parsed.truncated)
        assertEquals(1, parsed.answerCount)

        // Mismatched TXID rejected
        assertNull(ResolverScannerEngine.parseDnsResponse(validReply, validReply.size, 0x9999))

        // Truncated flag detected
        val tcReply = validReply.copyOf()
        tcReply[2] = 0x83.toByte() // QR=1, TC=1, RD=1
        assertTrue(ResolverScannerEngine.parseDnsResponse(tcReply, tcReply.size, txId)!!.truncated)

        // CIDR expansion (/29 skips network + broadcast = 6 hosts) + single IP + dedup
        val expanded = ResolverScannerEngine.expandCandidates("1.1.1.1\n1.1.1.1:53\n9.9.9.0/29")
        assertEquals(7, expanded.size)
        assertTrue("1.1.1.1:53" in expanded)
        assertTrue("9.9.9.1:53" in expanded)
        assertTrue("9.9.9.6:53" in expanded)
        assertFalse("9.9.9.0:53" in expanded)
        assertFalse("9.9.9.7:53" in expanded)
    }

    @Test
    fun warpEndpointScannerGeneratesValidatesCustomAndSortsCandidates() {
        val wg = WarpEndpointScanner.generateCandidates(WarpScanMode.WIREGUARD, count = 20, random = Random(1))
        assertEquals(20, wg.size)
        assertTrue(wg.all { c -> WarpEndpointScanner.WIREGUARD_IPV4_PREFIXES.any { c.ip.startsWith("$it.") } })
        assertTrue(wg.all { it.port in WarpEndpointScanner.WIREGUARD_PORTS })

        val masque = WarpEndpointScanner.generateCandidates(WarpScanMode.MASQUE, count = 16, random = Random(2))
        assertEquals(16, masque.size)
        assertTrue(masque.any { it.endpoint == "162.159.198.1:443" })
        assertTrue(masque.any { it.endpoint == "162.159.198.2:443" })
        assertTrue(masque.all { c -> WarpEndpointScanner.MASQUE_IPV4_PREFIXES.any { c.ip.startsWith("$it.") } })
        assertTrue(masque.all { it.port in WarpEndpointScanner.MASQUE_PORTS })

        val customMasque = WarpEndpointScanner.parseCustomCandidates(
            "162.159.198.1:443\n162.159.198.2\n162.159.198.0/29",
            WarpScanMode.MASQUE,
        )
        assertTrue(customMasque.any { it.endpoint == "162.159.198.1:443" })
        assertTrue(customMasque.any { it.endpoint == "162.159.198.2:443" })
        assertTrue(customMasque.any { it.endpoint == "162.159.198.6:443" })
        assertFalse(customMasque.any { it.endpoint == "162.159.198.7:443" })

        val probe = WarpEndpointScanner.buildQuicVersionNegotiationProbe(Random(7))
        assertEquals(1200, probe.size)
        assertEquals(0xC0.toByte(), probe[0])
        assertEquals(0x0A.toByte(), probe[1])
        assertEquals(8.toByte(), probe[5])
        assertEquals(8.toByte(), probe[14])

        val validQuicReply = ByteArray(20).apply { this[0] = 0x80.toByte() }
        assertTrue(WarpEndpointScanner.isValidQuicResponse(validQuicReply, validQuicReply.size))
        assertFalse(WarpEndpointScanner.isValidQuicResponse(byteArrayOf(0x80.toByte()), 10))
        assertFalse(WarpEndpointScanner.isValidQuicResponse(ByteArray(20), 20))

        val sorted = WarpEndpointScanner.sortResults(
            listOf(
                WarpEndpointResult("1.1.1.1:443", "1.1.1.1", 443, avgRttMs = 15, lossPercent = 0, reachable = false),
                WarpEndpointResult("162.159.192.2:2408", "162.159.192.2", 2408, avgRttMs = 45, lossPercent = 0, reachable = true),
                WarpEndpointResult("162.159.192.3:2408", "162.159.192.3", 2408, avgRttMs = 20, lossPercent = 33, reachable = true),
                WarpEndpointResult("162.159.192.4:2408", "162.159.192.4", 2408, avgRttMs = 25, lossPercent = 0, reachable = true),
            ),
        )
        assertEquals("162.159.192.4:2408", sorted[0].endpoint)
        assertEquals("162.159.192.2:2408", sorted[1].endpoint)
        assertEquals("162.159.192.3:2408", sorted[2].endpoint)
        assertEquals("1.1.1.1:443", sorted[3].endpoint)
    }
}
