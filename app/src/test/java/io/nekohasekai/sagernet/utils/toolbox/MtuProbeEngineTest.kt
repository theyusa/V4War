package io.nekohasekai.sagernet.utils.toolbox

import io.nekohasekai.sagernet.bg.AutoMtuResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MtuProbeEngineTest {

    @Test
    fun parsesPingSuccessAndRtt() {
        val ok = """
            PING 1.1.1.1 (1.1.1.1) 1464(1492) bytes of data.
            1472 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=14.6 ms
            --- 1.1.1.1 ping statistics ---
            1 packets transmitted, 1 received, 0% packet loss, time 0ms
        """.trimIndent()
        assertTrue(MtuProbeEngine.isProbeSuccess(0, ok))
        assertEquals(14.6, MtuProbeEngine.parseRttMs(ok) ?: 0.0, 0.01)

        val frag = "ping: local error: message too long, mtu=1492"
        assertFalse(MtuProbeEngine.isProbeSuccess(1, frag))
    }

    @Test
    fun buildsProtocolAwareRecommendationsFromMeasuredMtu() {
        val pppoe = MtuProbeEngine.buildRecommendation(
            measuredPathMtu = 1492,
            icmpBlocked = false,
            host = "1.1.1.1",
            networkKind = AutoMtuResolver.NetworkKind.WIFI,
            profileType = "wireguard",
            ipv6Enabled = true,
        )
        assertEquals(1412, pppoe.recommendedMtu)
        assertEquals(1492, pppoe.maxLineMtu)
        assertEquals(9000, pppoe.jumboMtu)
        assertFalse(pppoe.icmpBlocked)

        val blocked = MtuProbeEngine.buildRecommendation(
            measuredPathMtu = 0,
            icmpBlocked = true,
            host = "1.1.1.1",
            networkKind = AutoMtuResolver.NetworkKind.CELLULAR,
            profileType = "vless",
            ipv6Enabled = true,
        )
        assertEquals(1380, blocked.recommendedMtu)
        assertEquals(1420, blocked.maxLineMtu)
        assertTrue(blocked.icmpBlocked)
    }
}
