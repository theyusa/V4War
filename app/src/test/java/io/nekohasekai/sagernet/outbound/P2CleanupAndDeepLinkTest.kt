package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.common.ResolverFlavor
import io.nekohasekai.sagernet.outbound.common.ResolverSource
import io.nekohasekai.sagernet.outbound.common.ResolverSources
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.types.Socks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P2CleanupAndDeepLinkTest {

    @Test
    fun v4warAndThroneAddLinksParseIdentically() {
        val source = Socks().apply {
            name = "DeepLinkNode"
            server = "198.51.100.10"
            serverPort = 1080
            username = "u"
            password = "p"
        }
        val v4warLink = source.exportJsonLink()
        assertTrue(v4warLink.startsWith("v4war://add/"))
        val throneLink = "throne://add/" + v4warLink.removePrefix("v4war://add/")

        val fromV4War = OutboundFactory.parseLink(v4warLink)
        val fromThrone = OutboundFactory.parseLink(throneLink)
        assertNotNull(fromV4War)
        assertNotNull(fromThrone)
        assertEquals("socks", fromV4War!!.type)
        assertEquals(fromV4War.type, fromThrone!!.type)
        assertEquals(source.server, fromV4War.server)
        assertEquals(source.server, fromThrone.server)
        assertEquals(source.serverPort, fromV4War.serverPort)
        assertEquals(source.serverPort, fromThrone.serverPort)

        val imported = ProfileImport.parse("$v4warLink\n$throneLink")
        assertEquals(2, imported.outbounds.size)
        assertEquals("DeepLinkNode", imported.outbounds[0].name)
        assertEquals("DeepLinkNode", imported.outbounds[1].name)
    }

    @Test
    fun xdnsResolverSourceRemainsFunctionalAfterDeadCodeCleanup() {
        // Explicit-scheme IP-literal URLs avoid error-path vtr()/app.getString calls in pure JVM tests.
        assertEquals("udp://1.1.1.1:53", ResolverSources.xdnsAddress("udp://1.1.1.1"))
        assertEquals("https://1.1.1.1/dns-query", ResolverSources.xdnsAddress("https://1.1.1.1/dns-query"))

        val built = ResolverSources.build(
            ResolverSource(lines = listOf("udp://1.1.1.1", "tcp://8.8.8.8:5353", "https://1.1.1.1/dns-query")),
            ResolverFlavor.Xdns,
            "test-xdns",
        )
        assertEquals("", built.error)
        assertEquals(3, built.resolvers.size)
        assertEquals("udp://1.1.1.1:53", built.resolvers[0])
        assertEquals("tcp://8.8.8.8:5353", built.resolvers[1])
        assertEquals("https://1.1.1.1/dns-query", built.resolvers[2])
    }
}
