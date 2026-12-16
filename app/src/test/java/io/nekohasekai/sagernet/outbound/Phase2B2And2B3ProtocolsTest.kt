package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.OpenConnect
import io.nekohasekai.sagernet.outbound.types.OpenVpn
import io.nekohasekai.sagernet.outbound.types.TrustTunnel
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class Phase2B2And2B3ProtocolsTest {

    @Test
    fun trustTunnelTlvDeepLinkAndUrlRoundTripAndBuild() {
        val tlv = ByteArrayOutputStream().apply {
            fun add(tag: Int, value: ByteArray) {
                write(tag)
                write(value.size)
                write(value)
            }
            add(0x00, byteArrayOf(1))
            add(0x01, "tt.example.com".toByteArray())
            add(0x02, "198.51.100.10:8443".toByteArray())
            add(0x05, "alice".toByteArray())
            add(0x06, "s3cr3t".toByteArray())
            add(0x09, byteArrayOf(2))
            add(0x0C, "DeepTT".toByteArray())
        }.toByteArray()
        val deepLink = "tt://?" + Base64Strict.encode(tlv, urlSafe = true, padding = false)

        val deepParsed = ProfileImport.parse(deepLink)
        assertTrue("Expected no errors: ${deepParsed.reports}", deepParsed.reports.isEmpty())
        val tt = deepParsed.outbounds.first() as TrustTunnel
        assertEquals("DeepTT", tt.name)
        assertEquals("198.51.100.10", tt.server)
        assertEquals(8443, tt.serverPort)
        assertEquals("alice", tt.username)
        assertEquals("s3cr3t", tt.password)
        assertEquals("tt.example.com", tt.tls.server_name)
        assertTrue(tt.quic)

        // QUIC build drops utls/reality and never emits tls_fragment at root.
        tt.tls.reality.enabled = true
        tt.tls.reality.public_key = "pub"
        tt.congestion_control = "CUBIC"
        val builtQuic = tt.build(BuildContext.DEFAULT)
        assertTrue(builtQuic.ok)
        assertEquals("trusttunnel", builtQuic.json.string("type"))
        assertTrue(builtQuic.json.bool("quic"))
        assertEquals("cubic", builtQuic.json.string("quic_congestion_control"))
        assertFalse(builtQuic.json.contains("tls_fragment"))
        assertFalse(builtQuic.json.obj("tls").contains("utls"))
        assertFalse(builtQuic.json.obj("tls").contains("reality"))

        // TCP URL round-trip sets default Chrome uTLS on build when utls is unset.
        val urlParsed = ProfileImport.parse("trusttunnel://bob:pw@vpn.example.com:443?network=tcp&health_check=true&sni=vpn.example.com#TcpTT")
        assertTrue("Expected no errors: ${urlParsed.reports}", urlParsed.reports.isEmpty())
        val tcpTt = urlParsed.outbounds.first() as TrustTunnel
        assertEquals("tcp", tcpTt.network)
        assertTrue(tcpTt.health_check)
        assertFalse(tcpTt.quic)

        val builtTcp = tcpTt.build(BuildContext.DEFAULT)
        assertTrue(builtTcp.ok)
        assertEquals("tcp", builtTcp.json.string("network"))
        assertTrue(builtTcp.json.bool("health_check"))
        assertEquals("chrome", builtTcp.json.obj("tls").obj("utls").string("fingerprint"))

        val roundTrip = ProfileImport.parse(tcpTt.exportToLink()).outbounds.first() as TrustTunnel
        assertEquals(tcpTt.server, roundTrip.server)
        assertEquals(tcpTt.username, roundTrip.username)
        assertEquals(tcpTt.network, roundTrip.network)
        assertEquals(tcpTt.health_check, roundTrip.health_check)

        val fromJson = TrustTunnel()
        assertTrue(fromJson.parseFromJson(builtTcp.json))
        assertEquals("bob", fromJson.username)
        assertEquals("tcp", fromJson.network)
    }

    @Test
    fun openVpnOvpnImportAliasAndBuild() {
        val ovpnConfig = """
            client
            dev tun
            proto udp
            remote ovpn.example.com 1194
            cipher AES-256-GCM
            auth SHA256
            <ca>
            -----BEGIN CERTIFICATE-----
            MIICdummyCertificateData==
            -----END CERTIFICATE-----
            </ca>
        """.trimIndent()

        val imported = ProfileImport.parse(ovpnConfig)
        assertEquals(1, imported.outbounds.size)
        val ovpn = imported.outbounds.first() as OpenVpn
        assertEquals("openvpn", ovpn.type)
        assertTrue(ovpn.isEndpoint())
        assertEquals("ovpn.example.com", ovpn.server)
        assertEquals(1194, ovpn.serverPort)
        assertEquals("udp", ovpn.network)
        assertTrue(ovpn.tls.certificate.isNotEmpty())

        val built = ovpn.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("openvpn-client", built.json.string("type"))
        assertEquals("AES-256-GCM", built.json.string("data_ciphers_fallback"))
        assertEquals("SHA256", built.json.string("auth"))

        // Legacy / sing-box `openvpn-client` JSON alias resolves to OpenVpn
        val viaFactory = OutboundFactory.newByType("openvpn-client")
        assertTrue(viaFactory is OpenVpn)
        assertTrue(viaFactory.parseFromJson(built.json))
        assertEquals("ovpn.example.com", viaFactory.server)

        // ProxyEntity.isVpnProfile() true for openvpn
        val entity = ProxyEntity(type = "openvpn")
        assertTrue(entity.isVpnProfile())

        // Custom openvpn-client is an endpoint
        val customOvpn = Custom().apply {
            subtype = Custom.CUSTOM_OUTBOUND
            config = """{"type":"openvpn-client","server":"ovpn.example.com"}"""
        }
        assertTrue(customOvpn.isEndpoint())
    }

    @Test
    fun openConnectProfileAndCliImportAndBuild() {
        val ocConfig = """
            protocol=anyconnect
            user=alice
            authgroup=Corp
            mtu=1360
            https://oc.example.com/vpn
        """.trimIndent()

        val imported = ProfileImport.parse(ocConfig)
        assertEquals(1, imported.outbounds.size)
        val oc = imported.outbounds.first() as OpenConnect
        assertEquals("openconnect", oc.type)
        assertTrue(oc.isEndpoint())
        assertEquals("anyconnect", oc.flavor)
        assertEquals("alice", oc.username)
        assertEquals("Corp", oc.auth_group)
        assertEquals("oc.example.com", oc.server)
        assertEquals("/vpn", oc.server_path)
        assertEquals(1360, oc.mtu)

        val built = oc.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("openconnect", built.json.string("type"))
        assertTrue(built.json.string("server").contains("oc.example.com/vpn"))

        val cliImported = ProfileImport.parse("openconnect --protocol=gp --user=bob https://gp.example.com:8443/ssl")
        assertEquals(1, cliImported.outbounds.size)
        val gp = cliImported.outbounds.first() as OpenConnect
        assertEquals("gp", gp.flavor)
        assertEquals("bob", gp.username)
        assertEquals("gp.example.com", gp.server)
        assertEquals(8443, gp.serverPort)

        val entity = ProxyEntity(type = "openconnect")
        assertTrue(entity.isVpnProfile())

        val issues = mutableListOf<Issue>()
        oc.validate(issues, BuildContext.DEFAULT)
        assertTrue("Expected zero validation errors: $issues", issues.none { it.severity == io.nekohasekai.sagernet.validation.Severity.Error })
    }
}
