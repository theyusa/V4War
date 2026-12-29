package io.nekohasekai.sagernet.utils.toolbox

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.ByteBuffer

class NetworkChecksTest {
    @Test fun eachServiceHasADistinctIconWithinItsCategory() {
        val services = NetworkChecks.extras + ConnectivityChecker.SERVICES
        for ((group, entries) in services.groupBy { it.category }) {
            assertTrue(group.name, entries.all { it.iconRes != 0 })
            assertEquals(group.name, entries.size, entries.distinctBy { it.iconRes }.size)
        }
    }

    @Test fun catalogAndProxyBoundary() {
        val specs = NetworkChecks.extras + ConnectivityChecker.SERVICES
        assertEquals(specs.size, specs.distinctBy { it.id }.size)
        assertEquals(6, specs.count { it.category == ConnectivityCategory.CDN })
        assertEquals(5, specs.count { it.category == ConnectivityCategory.DNS })
        val protocols = specs.filter { it.category == ConnectivityCategory.PROTOCOL }
        assertEquals(7, protocols.size)
        assertEquals(setOf("http", "https", "doh"), protocols.filterNot(NetworkChecks::directOnly).map { it.id }.toSet())
        assertTrue(specs.filter { it.category == ConnectivityCategory.DNS }.all(NetworkChecks::directOnly))
    }

    @Test fun partialNeedsAtLeastOneReply() {
        val ok = ProbeSample("a", true, 1, "")
        val fail = ok.copy(ok = false)
        assertEquals(ConnectivityStatus.AVAILABLE, NetworkChecks.status(listOf(ok)))
        assertEquals(ConnectivityStatus.PARTIAL, NetworkChecks.status(listOf(ok, fail)))
        assertEquals(ConnectivityStatus.ERROR, NetworkChecks.status(listOf(fail)))
        assertEquals(ConnectivityStatus.ERROR, NetworkChecks.status(emptyList()))
    }

    @Test fun dnsRejectsUnmatchedAndPrivateAnswers() {
        val query = DnsWireCodec.encodeQuery("example.com", DnsRecordType.A, 42)
        val reply = query + byteArrayOf(-64, 12, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4, 1, 1, 1, 1)
        reply[2] = -127
        reply[7] = 1
        assertTrue(ProtocolChecks.answer(query, reply).contains("1.1.1.1"))
        reply[reply.size - 4] = 10
        assertTrue(runCatching { ProtocolChecks.answer(query, reply) }.exceptionOrNull() is UnexpectedDnsAnswer)
        reply[1] = 43
        assertTrue(runCatching { ProtocolChecks.answer(query, reply) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun versionNegotiationMustEchoConnectionIds() {
        val ids = ByteArray(16) { it.toByte() }
        val reply = ByteBuffer.allocate(27).put(-128).putInt(0).put(8).put(ids, 8, 8)
            .put(8).put(ids, 0, 8).putInt(1).array()
        assertTrue(ProtocolChecks.versionReply(reply, ids))
        reply[6] = 0
        assertFalse(ProtocolChecks.versionReply(reply, ids))
        assertFalse(ProtocolChecks.versionReply(ByteArray(3), ids))
    }

    @Test fun proxySocketIsNeverShownAsDestination() {
        val call = OkHttpClient().newCall(Request.Builder().url("https://example.com").build())
        val trace = WebTraceListener(true)
        trace.callStart(call)
        trace.connectStart(call, InetSocketAddress(InetAddress.getLoopbackAddress(), 1080), Proxy.NO_PROXY)
        trace.secureConnectStart(call)
        assertNull(trace.snapshot()?.ip)
        assertNull(trace.snapshot()?.tcp)
    }
}
