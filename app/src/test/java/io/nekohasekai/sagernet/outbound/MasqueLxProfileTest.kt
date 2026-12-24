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

    @Test fun cloudflareCapsuleDefaultAndExplicitTrue() {
        assertFalse(profile().capsule_include_context_id)
        val node = profile(", \"capsule_include_context_id\":true")
        assertTrue(node.capsule_include_context_id)
        assertTrue(node.exportToJson().bool("capsule_include_context_id"))
        assertTrue(node.build(BuildContext.DEFAULT).json.bool("capsule_include_context_id"))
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
}