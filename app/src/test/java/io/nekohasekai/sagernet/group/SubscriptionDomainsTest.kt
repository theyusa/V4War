package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.database.SubscriptionOptions
import io.nekohasekai.sagernet.outbound.types.Trojan
import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionDomainsTest {
    @Test fun optInSurvivesStorage() {
        assertEquals(false, SubscriptionOptions.parse("{}").resolveDomains)
        val options = SubscriptionOptions(resolveDomains = true)
        assertEquals(true, SubscriptionOptions.parse(options.toJsonString()).resolveDomains)
    }

    @Test fun resolvesOnceWithoutChangingExplicitNames() {
        fun endpoint() = Trojan().apply {
            server = "edge.example"
            tls.enabled = true
            getTransport().type = "ws"
        }
        val implicit = endpoint()
        val explicit = endpoint().apply {
            tls.server_name = "tls.example"
            getTransport().host = "ws.example"
        }
        val failed = endpoint().apply { server = "unresolved.example" }
        val literal = endpoint().apply { server = "192.0.2.3" }
        resolveSubscriptionDomains(listOf(implicit, explicit, failed, literal)) {
            assertEquals(listOf("edge.example", "unresolved.example"), it)
            mapOf("edge.example" to "2001:db8::1")
        }
        assertEquals("2001:db8::1", implicit.server)
        assertEquals("edge.example", implicit.tls.server_name)
        assertEquals("edge.example", implicit.getTransport().host)
        assertEquals("2001:db8::1", explicit.server)
        assertEquals("tls.example", explicit.tls.server_name)
        assertEquals("ws.example", explicit.getTransport().host)
        assertEquals("unresolved.example", failed.server)
        assertEquals("", failed.tls.server_name)
        assertEquals("192.0.2.3", literal.server)
        resolveSubscriptionDomains(listOf(implicit, literal)) { error("IP literals need no lookup") }
    }
}
