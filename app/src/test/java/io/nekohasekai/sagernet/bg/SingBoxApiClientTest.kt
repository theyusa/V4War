package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.database.ConnectionHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class SingBoxApiClientTest {

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                break
            } else {
                out.write(b or 0x80)
            }
        }
    }

    private fun writeTag(out: ByteArrayOutputStream, fieldNumber: Int, wireType: Int) {
        writeVarint(out, ((fieldNumber shl 3) or wireType).toLong())
    }

    private fun writeString(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeTag(out, fieldNumber, 2)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeBytes(out: ByteArrayOutputStream, fieldNumber: Int, bytes: ByteArray) {
        writeTag(out, fieldNumber, 2)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeInt64(out: ByteArrayOutputStream, fieldNumber: Int, value: Long) {
        writeTag(out, fieldNumber, 0)
        writeVarint(out, value)
    }

    private fun encodeConnection(
        id: String,
        destination: String = "1.1.1.1:443",
        domain: String = "example.com",
        uplinkTotal: Long = 0L,
        downlinkTotal: Long = 0L,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, 1, id)
        writeString(out, 7, destination)
        if (domain.isNotEmpty()) writeString(out, 8, domain)
        if (uplinkTotal != 0L) writeInt64(out, 16, uplinkTotal)
        if (downlinkTotal != 0L) writeInt64(out, 17, downlinkTotal)
        return out.toByteArray()
    }

    private fun encodeEvent(
        type: Int,
        id: String = "",
        conn: ByteArray? = null,
        upDelta: Long = 0L,
        downDelta: Long = 0L,
        closedAt: Long = 0L,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeInt64(out, 1, type.toLong())
        if (id.isNotEmpty()) writeString(out, 2, id)
        if (conn != null) writeBytes(out, 3, conn)
        if (upDelta != 0L) writeInt64(out, 4, upDelta)
        if (downDelta != 0L) writeInt64(out, 5, downDelta)
        if (closedAt != 0L) writeInt64(out, 6, closedAt)
        return out.toByteArray()
    }

    private fun encodeBatch(events: List<ByteArray>, reset: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        for (ev in events) {
            writeBytes(out, 1, ev)
        }
        if (reset) {
            writeInt64(out, 2, 1L)
        }
        return out.toByteArray()
    }

    @Test
    fun newUpdateClosedLifecycleAccumulatesTrafficAndResetsRateOnClose() {
        var latest: List<SingBoxApiClient.ConnectionInfo> = emptyList()
        var totalSeen = 0
        val receivedEvents = ArrayList<Pair<SingBoxApiClient.EventType, String>>()

        val client = SingBoxApiClient(
            port = 1,
            secret = "",
            onConnectionsUpdated = { list, seen ->
                latest = list
                totalSeen = seen
            },
            onConnectionEvent = { type, conn ->
                receivedEvents.add(type to conn.id)
            },
        )

        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 0, conn = encodeConnection("c1", uplinkTotal = 100L, downlinkTotal = 200L)),
                )
            )
        )
        assertEquals(1, totalSeen)
        assertEquals(1, latest.size)
        assertEquals(100L, latest.first().uplinkTotal)
        assertEquals(200L, latest.first().downlinkTotal)

        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 1, id = "c1", upDelta = 50L, downDelta = 75L),
                )
            )
        )
        assertEquals(50L, latest.first().uplink)
        assertEquals(75L, latest.first().downlink)
        assertEquals(150L, latest.first().uplinkTotal)
        assertEquals(275L, latest.first().downlinkTotal)

        // CLOSED with omitted closedAtMs (0) must still mark closedAtMs > 0 and zero active speeds.
        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 2, id = "c1", closedAt = 0L),
                )
            )
        )
        assertTrue(latest.first().closedAtMs > 0L)
        assertEquals(0L, latest.first().uplink)
        assertEquals(0L, latest.first().downlink)
        assertEquals(listOf(SingBoxApiClient.EventType.NEW to "c1", SingBoxApiClient.EventType.CLOSED to "c1"), receivedEvents)
    }

    @Test
    fun resetFlagClearsConnectionsAndResetsTotalSeenWithoutDoubleCounting() {
        var latest: List<SingBoxApiClient.ConnectionInfo> = emptyList()
        var totalSeen = 0

        val client = SingBoxApiClient(
            port = 1,
            secret = "",
            onConnectionsUpdated = { list, seen ->
                latest = list
                totalSeen = seen
            },
            onConnectionEvent = { _, _ -> },
        )

        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 0, conn = encodeConnection("c1")),
                    encodeEvent(type = 0, conn = encodeConnection("c2")),
                )
            )
        )
        assertEquals(2, totalSeen)
        assertEquals(2, latest.size)

        // Duplicate NEW for existing connection must not double-increment totalSeen.
        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 0, conn = encodeConnection("c2")),
                )
            )
        )
        assertEquals(2, totalSeen)

        // Reset batch on stream reconnect must clear old rows and reset totalSeen.
        client.processEventsPayloadForTest(
            encodeBatch(
                events = listOf(
                    encodeEvent(type = 0, conn = encodeConnection("c2")),
                ),
                reset = true,
            )
        )
        assertEquals(1, latest.size)
        assertEquals("c2", latest.first().id)
        assertEquals(1, totalSeen)
    }

    @Test
    fun negativeDeltasAndOverflowAreClampedSafely() {
        assertEquals(100L, SingBoxApiClient.addClamped(100L, -50L))
        assertEquals(Long.MAX_VALUE, SingBoxApiClient.addClamped(Long.MAX_VALUE - 10L, 100L))

        var latest: List<SingBoxApiClient.ConnectionInfo> = emptyList()
        val client = SingBoxApiClient(
            port = 1,
            secret = "",
            onConnectionsUpdated = { list, _ -> latest = list },
            onConnectionEvent = { _, _ -> },
        )

        client.processEventsPayloadForTest(
            encodeBatch(
                listOf(
                    encodeEvent(type = 0, conn = encodeConnection("c1", uplinkTotal = Long.MAX_VALUE - 5L, downlinkTotal = 10L)),
                    encodeEvent(type = 1, id = "c1", upDelta = 100L, downDelta = -250L),
                )
            )
        )
        assertEquals(Long.MAX_VALUE, latest.first().uplinkTotal)
        assertEquals(10L, latest.first().downlinkTotal)
        assertEquals(0L, latest.first().downlink)
    }

    @Test
    fun historyExpiresClearsAndDisablesWithoutLosingActiveRows() {
        var rows = emptyList<SingBoxApiClient.ConnectionInfo>()
        val client = SingBoxApiClient(1, "", { list, _ -> rows = list }, { _, _ -> })
        val now = System.currentTimeMillis()
        fun batch() = encodeBatch(listOf(
            encodeEvent(type = 0, conn = encodeConnection("active")),
            encodeEvent(type = 0, conn = encodeConnection("closed")),
            encodeEvent(type = 2, id = "closed", closedAt = now - 100)
        ))
        client.processEventsPayloadForTest(batch())
        assertEquals(2, rows.size)
        client.expireHistory(now + 600_000)
        assertEquals("active", rows.single().id)
        client.processEventsPayloadForTest(batch())
        client.updateHistory(ConnectionHistory(), clear = true, now = now)
        assertEquals("active", rows.single().id)
        client.processEventsPayloadForTest(batch())
        assertEquals("active", rows.single().id)
        val disabled = ConnectionHistory(false, 60, 100)
        assertEquals(disabled, ConnectionHistory.parse(disabled.encoded))
        assertEquals(null, ConnectionHistory.parse("true,0,2001"))
        client.updateHistory(disabled, now = now - 1000)
        client.processEventsPayloadForTest(batch())
        assertEquals("active", rows.single().id)
    }

    @Test
    fun closedConnectionsAreEvictedAboveMaxTrackedCap() {
        var latest: List<SingBoxApiClient.ConnectionInfo> = emptyList()
        val client = SingBoxApiClient(
            port = 1,
            secret = "",
            onConnectionsUpdated = { list, _ -> latest = list },
            onConnectionEvent = { _, _ -> },
        )

        val events = ArrayList<ByteArray>()
        events.add(encodeEvent(type = 0, conn = encodeConnection("active-1")))
        val closedCount = 500 + 5
        for (i in 1..closedCount) {
            val id = "closed-$i"
            events.add(encodeEvent(type = 0, conn = encodeConnection(id)))
            events.add(encodeEvent(type = 2, id = id, closedAt = System.currentTimeMillis() - 10000L + i))
        }
        client.processEventsPayloadForTest(encodeBatch(events))

        val ids = latest.map { it.id }.toSet()
        assertEquals(501, latest.size)
        assertTrue("Active connection must never be evicted", "active-1" in ids)
        assertFalse("Oldest closed connection should be evicted", "closed-1" in ids)
        assertTrue("Newest closed connection should be retained", "closed-$closedCount" in ids)
    }

    @Test
    fun extractPortAndDisplayTargetHandleIpv4Ipv6AndDomain() {
        assertEquals("443", SingBoxApiClient.extractPort("1.2.3.4:443"))
        assertEquals("8443", SingBoxApiClient.extractPort("[2001:db8::1]:8443"))
        assertEquals("", SingBoxApiClient.extractPort("2001:db8::1"))
        assertEquals("", SingBoxApiClient.extractPort("[2001:db8::1]"))

        val ipv6WithDomain = SingBoxApiClient.ConnectionInfo(
            id = "1",
            destination = "2001:db8::1",
            domain = "example.org",
        )
        assertEquals("example.org", ipv6WithDomain.displayTarget)

        val bracketedIpv6 = SingBoxApiClient.ConnectionInfo(
            id = "2",
            destination = "[2001:db8::1]:443",
            domain = "example.org",
        )
        assertEquals("example.org:443", bracketedIpv6.displayTarget)
    }
}
