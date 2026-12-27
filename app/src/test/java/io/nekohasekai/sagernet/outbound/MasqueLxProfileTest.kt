package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.MasqueClient
import org.junit.Assert.*
import org.junit.Test

class MasqueLxProfileTest {
    private fun profile(extra: String = ""): MasqueClient {
        val json = JsonInput.parseObject("""{
            "type":"masque-client", "server":"example.com", "server_port":443,
            "profile":"cloudflare", "private_key":"test-private", "public_key":"test-public",
            "address":["172.16.0.2/32"], "network_list":["tcp","udp"],
            "tunnel_idle_timeout":"30s", "handshake_detour":"bootstrap" $extra
        }""")
        return MasqueClient().apply { assertTrue(parseFromJson(json)) }
    }

    @Test fun lxFieldsSurviveJsonAndRuntime() {
        val node = profile()
        val restored = MasqueClient().apply { assertTrue(parseFromJson(node.exportToJson())) }
        assertEquals("cloudflare", restored.profile)
        assertEquals("test-private", restored.private_key)
        assertEquals("test-public", restored.public_key)
        assertEquals(listOf("tcp", "udp"), restored.network_list)
        assertEquals("30s", restored.tunnel_idle_timeout)
        assertEquals("bootstrap", restored.handshake_detour)
        val runtime = restored.build(BuildContext.DEFAULT).json
        assertEquals("masque-client", runtime.string("type"))
        assertEquals("cloudflare", runtime.string("profile"))
        assertEquals("test-private", runtime.string("private_key"))
        assertEquals("test-public", runtime.string("public_key"))
        assertEquals("30s", runtime.string("tunnel_idle_timeout"))
        assertEquals("bootstrap", runtime.string("handshake_detour"))
        assertTrue(runtime.contains("network_list"))
    }

    @Test fun cloudflareCapsuleDefaultAndExplicitValues() {
        assertFalse(profile().capsule_include_context_id)
        assertTrue(profile().capsule_context_unspecified)
        assertFalse(profile().exportToJson().contains("capsule_include_context_id"))
        assertFalse(profile().exportToJson().contains("disable_capsule_context_id"))
        assertFalse(profile().build(BuildContext.DEFAULT).json.contains("capsule_include_context_id"))
        assertFalse(profile().build(BuildContext.DEFAULT).json.contains("disable_capsule_context_id"))

        val explicitFalse = profile(", \"capsule_include_context_id\":false")
        assertFalse(explicitFalse.capsule_context_unspecified)
        assertFalse(explicitFalse.capsule_include_context_id)
        assertTrue(explicitFalse.exportToJson().bool("disable_capsule_context_id"))
        assertTrue(explicitFalse.build(BuildContext.DEFAULT).json.bool("disable_capsule_context_id"))
        assertFalse(explicitFalse.build(BuildContext.DEFAULT).json.contains("capsule_include_context_id"))

        val explicitDisable = profile(", \"disable_capsule_context_id\":true")
        assertFalse(explicitDisable.capsule_context_unspecified)
        assertFalse(explicitDisable.capsule_include_context_id)
        assertTrue(explicitDisable.build(BuildContext.DEFAULT).json.bool("disable_capsule_context_id"))

        val node = profile(", \"capsule_include_context_id\":true")
        assertTrue(node.capsule_include_context_id)
        assertFalse(node.exportToJson().contains("disable_capsule_context_id"))
        assertFalse(node.build(BuildContext.DEFAULT).json.contains("capsule_include_context_id"))
        assertFalse(node.build(BuildContext.DEFAULT).json.contains("disable_capsule_context_id"))
    }

    @Test fun privateKeyRemovedWhenStrippingCredentials() {
        val node = profile()
        node.stripCredentials()
        assertEquals("", node.private_key)
        assertFalse(node.exportToJson().contains("private_key"))
        assertEquals("test-public", node.public_key)
    }

    @Test fun standardProfileDoesNotDialTcp() {
        val node = profile()
        node.profile = "standard"
        node.version = 0
        node.disable_version_fallback = false
        assertFalse(node.dialsTcp())
    }
    @Test fun advancedGenericLinkPreservesAllStoredFields() {
        val node = MasqueClient().apply {
            server = "example.com"
            username = "account"
            password = "secret"
            version = 3
            disable_version_fallback = true
            mtu = 1400
            quic.keep_alive_period = "20s"
            address.add("10.0.0.2/32")
        }
        val link = node.exportToLink()
        assertTrue(link.startsWith("v4war://add/"))
        val restored = OutboundFactory.parseLink(link) as MasqueClient
        assertEquals(node.exportToJson().toCompact(), restored.exportToJson().toCompact())
    }

    @Test fun warpIdentityDistinguishesRegistrationKeys() {
        val first = profile()
        val second = profile().apply { private_key = "another-key" }
        assertNotEquals(first.exportIdentity().toCompact(), second.exportIdentity().toCompact())
    }
}
