package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.types.Http
import io.nekohasekai.sagernet.outbound.types.MasqueClient
import org.junit.Assert.*
import org.junit.Test

class ProtocolCompatibilityTest {
    @Test fun basicMasqueLinksSelectGenericEndpoint() {
        val link = "masque://example.org:443?headers=%7B%22Authorization%22%3A%22Basic%20dTpw%22%7D"
        val client = OutboundFactory.parseLink(link) as MasqueClient
        assertTrue(client.isEndpoint())
        assertEquals("u", client.username)
        assertEquals("p", client.password)
        assertEquals("masque", OutboundFactory.typeForScheme("masque://example.org"))
    }

    @Test fun httpVersionAndFallbackRoundTrip() {
        val original = Http().apply {
            server = "example.org"
            serverPort = 443
            tls.enabled = true
            version = 2
            disable_version_fallback = true
        }
        val restored = Http()
        assertTrue(restored.parseFromJson(original.exportToJson()))
        assertEquals(2, restored.version)
        assertTrue(restored.disable_version_fallback)
    }
}
