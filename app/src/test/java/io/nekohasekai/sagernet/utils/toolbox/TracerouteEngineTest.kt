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
}
