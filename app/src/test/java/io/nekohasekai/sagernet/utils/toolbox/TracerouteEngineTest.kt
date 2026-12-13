package io.nekohasekai.sagernet.utils.toolbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracerouteEngineTest {

    @Test
    fun parsesIntermediateTtlExceededHop() {
        val out = "From 192.168.1.1 icmp_seq=1 Time to live exceeded"
        val hop = TracerouteEngine.parsePingOutput(1, out, 4.2, "1.1.1.1")
        assertEquals(1, hop.ttl)
        assertEquals("192.168.1.1", hop.address)
        assertFalse(hop.reachedTarget)
        assertFalse(hop.timedOut)
        assertEquals(4.2, hop.rttMs!!, 0.01)
    }

    @Test
    fun parsesFinalTargetReply() {
        val out = "64 bytes from one.one.one.one (1.1.1.1): icmp_seq=1 ttl=58 time=12.4 ms"
        val hop = TracerouteEngine.parsePingOutput(5, out, 18.0, "1.1.1.1")
        assertEquals(5, hop.ttl)
        assertEquals("1.1.1.1", hop.address)
        assertTrue(hop.reachedTarget)
        assertFalse(hop.timedOut)
        assertEquals(12.4, hop.rttMs!!, 0.01)
    }

    @Test
    fun parsesTimedOutHop() {
        val out = "1 packets transmitted, 0 received, 100% packet loss"
        val hop = TracerouteEngine.parsePingOutput(3, out, 2000.0, "1.1.1.1")
        assertEquals("*", hop.address)
        assertTrue(hop.timedOut)
        assertFalse(hop.reachedTarget)
        assertNull(hop.rttMs)
    }

    @Test
    fun sanitizesHostUrls() {
        assertEquals("1.1.1.1", TracerouteEngine.sanitizeHost("https://1.1.1.1:443/path"))
        assertEquals("example.com", TracerouteEngine.sanitizeHost("  example.com/test "))
    }

    @Test
    fun parsesIntermediateTtlExceededWithInterfaceBanner() {
        val out = """
            PING 1.1.1.1 (1.1.1.1) from 192.168.1.102 wlan0: 56(84) bytes of data.
            From 192.168.1.1: icmp_seq=1 Time to live exceeded
        """.trimIndent()
        val hop = TracerouteEngine.parsePingOutput(1, out, 36.6, "1.1.1.1")
        assertEquals("192.168.1.1", hop.address)
        assertFalse(hop.reachedTarget)
        assertFalse(hop.timedOut)
    }

    @Test
    fun buildsPingCommandWithPhysicalIfaceAndIpv6() {
        assertEquals(
            listOf("/system/bin/ping", "-I", "wlan0", "-c", "1", "-t", "3", "-W", "2", "1.1.1.1"),
            TracerouteEngine.buildPingCommand("1.1.1.1", ttl = 3, timeoutSec = 2, physicalIface = "wlan0"),
        )
        assertEquals(
            listOf("/system/bin/ping6", "-c", "1", "-t", "1", "-W", "1", "2606:4700:4700::1111"),
            TracerouteEngine.buildPingCommand("2606:4700:4700::1111", ttl = 1, timeoutSec = 0, physicalIface = null),
        )
    }

    @Test
    fun computesMultiProbeSummaryAndReport() {
        val hops = listOf(
            TracerouteHop(1, "192.168.1.1", 2.0, reachedTarget = false, timedOut = false, sent = 3, received = 3, bestMs = 1.5, worstMs = 2.5),
            TracerouteHop(2, "*", null, reachedTarget = false, timedOut = true, sent = 3, received = 0, bestMs = null, worstMs = null),
            TracerouteHop(3, "1.1.1.1", 14.0, reachedTarget = true, timedOut = false, sent = 3, received = 2, bestMs = 12.0, worstMs = 16.0),
        )
        val summary = TracerouteEngine.computeSummary(hops)
        assertEquals(3, summary.totalHops)
        assertEquals(2, summary.respondingHops)
        assertTrue(summary.reachedTarget)
        assertEquals(8.0, summary.avgRttMs!!, 0.01)
        assertEquals(14.0, summary.peakRttMs!!, 0.01)
        assertEquals(33.33, hops[2].lossPercent, 0.1)
        val report = TracerouteEngine.formatReport("1.1.1.1", hops)
        assertTrue(report.contains("Traceroute -> 1.1.1.1 (3 hops)"))
        assertTrue(report.contains("loss=33%"))
    }
}
