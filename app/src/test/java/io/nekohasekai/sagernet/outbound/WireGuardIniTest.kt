package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.WireGuard
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class WireGuardIniTest {
    private fun key(seed: Int) = Base64.getEncoder().encodeToString(ByteArray(32) { (seed + it).toByte() })
    private val config = """
        [Interface]
        Address = 10.0.0.2, fd00::2/64
        PrivateKey = ${key(1)}
        Jc = 4
        H1 = 123-456
        I1 = <b 0x1234>
        [Peer]
        Endpoint = first.example.org:51820
        PublicKey = ${key(2)}
        AllowedIPs = 10.1.0.0/16
        AllowedIPs = fd01::/64
        [Peer]
        PublicKey = ${key(3)}
        PresharedKey = ${key(4)}
        Endpoint = [2001:db8::1]:443
        AllowedIPs = 10.2.0.0/16
        PersistentKeepalive = 25
    """.trimIndent()

    @Test fun retainsRoutesAndAwgOptionsAcrossSave() {
        val result = ProfileImport.parse(config)
        assertEquals(result.messages.toString(), 1, result.outbounds.size)
        val profile = WireGuard()
        assertTrue(profile.parseFromJson(result.outbounds.single().exportToJson()))
        assertEquals(listOf("10.0.0.2/32", "fd00::2/64"), profile.address)
        assertEquals(4, profile.jc)
        assertEquals("123-456", profile.h1)
        assertEquals("<b 0x1234>", profile.i1)
        val peers = profile.exportToJson().array("peers").filterIsInstance<JsonObject>()
        assertEquals(2, peers.size)
        assertEquals(listOf("10.1.0.0/16", "fd01::/64"), peers[0].array("allowed_ips").strings())
        assertEquals("2001:db8::1", peers[1].string("address"))
        assertEquals(443, peers[1].int("port"))
        assertEquals(key(4), peers[1].string("pre_shared_key"))
        assertEquals(25, peers[1].int("persistent_keepalive_interval"))
        assertEquals("", profile.exportToLink())
    }

    @Test fun singlePeerLinkPreservesListenPortAndAwgFields() {
        val single = config.substringBeforeLast("[Peer]")
            .replace("10.1.0.0/16", "0.0.0.0/0")
            .replace("fd01::/64", "::/0")
            .replace("Jc = 4", "ListenPort = 52000\nJc = 4")
        val profile = ProfileImport.parse(single).outbounds.single() as WireGuard
        val link = profile.exportToLink().replaceFirst("awg://", "amneziawg://")
        val restored = OutboundFactory.parseLink(link) as WireGuard
        assertEquals(52000, restored.listen_port)
        assertEquals(profile.i1, restored.i1)
        assertEquals(profile.h1, restored.h1)
        assertEquals(profile.private_key, restored.private_key)
        assertEquals(profile.peer_public_key, restored.peer_public_key)
        assertNull(OutboundFactory.parseLink(link.replace("52000", "65536")))
    }

    @Test fun invalidSecondPeerRejectsWholeProfileWithoutExposingSecrets() {
        for (bad in listOf("AllowedIPs = 10.2.0.0/16", "[2001:db8::1]:443", key(3), "10.2.0.0/16")) {
            val result = ProfileImport.parse(config.replace(bad, ""))
            assertTrue(result.outbounds.isEmpty())
            assertTrue(result.messages.isNotEmpty())
            assertFalse(result.messages.toString().contains(key(1)))
        }
    }

    @Test fun amneziaLinkTreatsPlusAsSpaceInSignaturePackets() {
        val link = "amneziawg://${key(2)}@example.org:51820?private_key=${key(1)}&i1=<b+0x1234>&i2=<r+8>"
        val restored = OutboundFactory.parseLink(link) as WireGuard
        assertEquals("<b 0x1234>", restored.i1)
        assertEquals("<r 8>", restored.i2)
    }

    @Test fun unsupportedOptionsAreReportedWithoutCopyingCommands() {
        val result = ProfileImport.parse(config.replace("[Interface]", "[Interface]\nPostUp = secret-command"))
        assertEquals(1, result.outbounds.size)
        assertTrue(result.messages.isNotEmpty())
        assertFalse(result.messages.toString().contains("secret-command"))
    }
}
