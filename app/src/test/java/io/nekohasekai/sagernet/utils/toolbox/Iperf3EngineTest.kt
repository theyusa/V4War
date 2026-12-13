package io.nekohasekai.sagernet.utils.toolbox

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Iperf3EngineTest {

    @Test
    fun generatesValid37ByteNullTerminatedCookie() {
        val cookie = Iperf3Engine.generateCookie()
        assertEquals(37, cookie.size)
        assertEquals(0.toByte(), cookie[36])
        for (i in 0 until 36) {
            val ch = cookie[i].toInt().toChar()
            assertTrue("Unexpected cookie char: $ch", ch in 'a'..'z' || ch in '2'..'7')
        }
    }

    @Test
    fun buildsTcpAndUdpParamsJson() {
        val tcpJson = JSONObject(
            Iperf3Engine.buildParamsJson(
                protocol = Iperf3Protocol.TCP,
                direction = Iperf3Direction.DOWNLOAD,
                parallel = 4,
                durationSec = 10,
            ),
        )
        assertTrue(tcpJson.getBoolean("tcp"))
        assertTrue(tcpJson.getBoolean("reverse"))
        assertEquals(4, tcpJson.getInt("parallel"))
        assertEquals(10, tcpJson.getInt("time"))

        val udpJson = JSONObject(
            Iperf3Engine.buildParamsJson(
                protocol = Iperf3Protocol.UDP,
                direction = Iperf3Direction.UPLOAD,
                parallel = 2,
                durationSec = 5,
                udpBandwidthMbps = 25,
            ),
        )
        assertTrue(udpJson.getBoolean("udp"))
        assertEquals(25_000_000L, udpJson.getLong("bandwidth"))
        assertEquals(2, udpJson.getInt("parallel"))
        assertEquals(5, udpJson.getInt("time"))
    }

    @Test
    fun parsesHostAndPortVariants() {
        assertEquals("iperf3.moji.fr" to 5201, Iperf3Engine.parseHostPort("iperf3.moji.fr"))
        assertEquals("192.168.1.10" to 5202, Iperf3Engine.parseHostPort("192.168.1.10:5202"))
        assertEquals("2001:db8::1" to 5205, Iperf3Engine.parseHostPort("[2001:db8::1]:5205"))
    }

    @Test
    fun formatsReadableReport() {
        val report = Iperf3Engine.formatReport(
            Iperf3Progress(
                phase = Iperf3Phase.DONE,
                host = "iperf3.moji.fr",
                port = 5201,
                protocol = Iperf3Protocol.TCP,
                direction = Iperf3Direction.UPLOAD,
                parallel = 4,
                durationSec = 5,
                elapsedSec = 5.0,
                currentMbps = 82.4,
                avgMbps = 79.1,
                peakMbps = 88.2,
                totalBytes = 49_437_500L,
                intervals = listOf(Iperf3Interval(1, 82.4, 10_300_000L)),
            ),
        )
        assertTrue(report.contains("iPerf3 (TCP UPLOAD) -> iperf3.moji.fr:5201"))
        assertTrue(report.contains("Avg: 79.10 Mbps"))
        assertTrue(report.contains("[ 1s] 82.40 Mbps"))
    }
}
