package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.AnyTls
import io.nekohasekai.sagernet.outbound.types.Hysteria
import io.nekohasekai.sagernet.outbound.types.Hysteria2
import io.nekohasekai.sagernet.outbound.types.Tuic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification for P4a native protocols: Hysteria, Hysteria2, TUIC, and AnyTLS. */
class P4aQuicAndAnyTlsTest {

    @Test
    fun hysteriaV1LinkJsonClashAndBuildMatchSingBoxSchema() {
        val link = "hysteria://hy1.example.com:443?protocol=udp&auth=mysecret&peer=sni.example.com&insecure=1&upmbps=20&downmbps=100&alpn=h3&obfs=xplus&obfsParam=obfskey&mport=10000-20000#HY1"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is Hysteria)
        val hy = parsed as Hysteria
        assertEquals("HY1", hy.name)
        assertEquals("hy1.example.com", hy.server)
        assertEquals(443, hy.serverPort)
        assertEquals("STRING", hy.auth_type)
        assertEquals("mysecret", hy.auth)
        assertEquals("obfskey", hy.obfs)
        assertEquals(20, hy.up_mbps)
        assertEquals(100, hy.down_mbps)
        assertEquals(listOf("10000:20000"), hy.server_ports)
        assertTrue(hy.tls.enabled)
        assertTrue(hy.tls.insecure)
        assertEquals("sni.example.com", hy.tls.server_name)
        assertEquals(listOf("h3"), hy.tls.alpn)

        val built = hy.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("hysteria", built.json.string("type"))
        assertEquals("mysecret", built.json.string("auth_str"))
        assertEquals("obfskey", built.json.string("obfs"))
        assertEquals(20, built.json.int("up_mbps"))
        assertEquals(100, built.json.int("down_mbps"))
        assertEquals("10000:20000", built.json.array("server_ports")[0])
        assertTrue(built.json.obj("tls").bool("enabled"))
        assertFalse("QUIC protocol must not emit uTLS", built.json.obj("tls").contains("utls"))

        // JSON round-trip
        val exported = hy.exportToJson()
        val fromJson = OutboundFactory.fromJson(exported)
        assertTrue(fromJson is Hysteria)
        assertEquals("mysecret", (fromJson as Hysteria).auth)
        assertEquals("STRING", fromJson.auth_type)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashHY1","type":"hysteria","server":"1.2.3.4","port":8443,"auth-str":"pw1","up":"30 Mbps","down":"120 Mbps","sni":"c.example.com","skip-cert-verify":true}""",
        )
        val clashHy = Hysteria()
        assertTrue(clashHy.parseFromClash(clashNode))
        assertEquals("ClashHY1", clashHy.name)
        assertEquals("pw1", clashHy.auth)
        assertEquals(30, clashHy.up_mbps)
        assertEquals(120, clashHy.down_mbps)
    }

    @Test
    fun hysteria2LinkJsonClashAndBuildMatchSingBoxSchema() {
        val link = "hy2://pass123@hy2.example.com:8443?sni=hy2.example.com&insecure=1&obfs=salamander&obfs-password=salpass&mport=20000-30000&hop_interval=30s&bbr_profile=aggressive&disable_chrome_parrot=1#HY2"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is Hysteria2)
        val hy2 = parsed as Hysteria2
        assertEquals("HY2", hy2.name)
        assertEquals("pass123", hy2.password)
        assertEquals("salamander", hy2.obfs_type)
        assertEquals("salpass", hy2.obfs_password)
        assertEquals(listOf("20000:30000"), hy2.server_ports)
        assertEquals("30s", hy2.hop_interval)
        assertEquals("aggressive", hy2.bbr_profile)
        assertTrue(hy2.disable_chrome_parrot)

        val built = hy2.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("hysteria2", built.json.string("type"))
        assertEquals("pass123", built.json.string("password"))
        assertEquals("salamander", built.json.obj("obfs").string("type"))
        assertEquals("salpass", built.json.obj("obfs").string("password"))
        assertEquals("30s", built.json.string("hop_interval"))
        assertEquals("aggressive", built.json.string("bbr_profile"))
        assertTrue(built.json.bool("disable_chrome_parrot"))
        assertTrue(built.json.obj("tls").bool("enabled"))
        assertFalse("QUIC protocol must not emit uTLS", built.json.obj("tls").contains("utls"))

        // hysteria2:// scheme alias + export round-trip
        val exportedLink = hy2.exportToLink()
        assertTrue(exportedLink.startsWith("hy2://"))
        val reparsed = OutboundFactory.parseLink(exportedLink) as? Hysteria2
        assertNotNull(reparsed)
        assertEquals("pass123", reparsed!!.password)
        assertEquals("salamander", reparsed.obfs_type)
        assertEquals("salpass", reparsed.obfs_password)

        val altScheme = OutboundFactory.parseLink("hysteria2://u:p@hy2.example.com:443#Alt") as? Hysteria2
        assertNotNull(altScheme)
        assertEquals("u:p", altScheme!!.password)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashHY2","type":"hysteria2","server":"2.3.4.5","port":443,"password":"p2","obfs":"salamander","obfs-password":"op2","sni":"h2.example.com"}""",
        )
        val clashHy2 = Hysteria2()
        assertTrue(clashHy2.parseFromClash(clashNode))
        assertEquals("p2", clashHy2.password)
        assertEquals("salamander", clashHy2.obfs_type)
        assertEquals("op2", clashHy2.obfs_password)
    }

    @Test
    fun hysteria2PinSha256OmitsUnsupportedCertificateSha256InSingBoxBuild() {
        val hexPin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val link = "hy2://pass123@hy2.example.com:443?sni=hy2.example.com&pinSHA256=$hexPin#PinnedHY2"
        val hy2 = OutboundFactory.parseLink(link) as? Hysteria2
        assertNotNull(hy2)
        assertTrue("pinSHA256 should be preserved on model for round-trip", hy2!!.tls.certificate_sha256.isNotEmpty())
        assertTrue("exportToJson should keep certificate_sha256 for storage/Xray", hy2.exportToJson().obj("tls").contains("certificate_sha256"))

        val built = hy2.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        val tlsObj = built.json.obj("tls")
        assertTrue(tlsObj.bool("enabled"))
        assertEquals("hy2.example.com", tlsObj.string("server_name"))
        assertFalse(
            "sing-box OutboundTLSOptions does not accept certificate_sha256",
            tlsObj.contains("certificate_sha256"),
        )

        // Verify supported certificate_public_key_sha256 still builds cleanly
        hy2.tls.certificate_public_key_sha256 = arrayListOf("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        val builtWithSpki = hy2.build(BuildContext.DEFAULT)
        assertTrue(builtWithSpki.ok)
        assertTrue(builtWithSpki.json.obj("tls").contains("certificate_public_key_sha256"))
        assertFalse(builtWithSpki.json.obj("tls").contains("certificate_sha256"))
    }

    @Test
    fun tuicLinkJsonClashAndBuildMatchSingBoxSchema() {
        val uuid = "11111111-2222-3333-4444-555555555555"
        val link = "tuic://$uuid:tuicpass@tuic.example.com:443?congestion_control=bbr&alpn=h3&sni=tuic.example.com&udp_relay_mode=native&reduce_rtt=1&heartbeat=10s#TUIC5"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is Tuic)
        val tuic = parsed as Tuic
        assertEquals("TUIC5", tuic.name)
        assertEquals(uuid, tuic.uuid)
        assertEquals("tuicpass", tuic.password)
        assertEquals("bbr", tuic.congestion_control)
        assertEquals("native", tuic.udp_relay_mode)
        assertTrue(tuic.zero_rtt_handshake)
        assertEquals("10s", tuic.heartbeat)

        val built = tuic.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("tuic", built.json.string("type"))
        assertEquals(uuid, built.json.string("uuid"))
        assertEquals("tuicpass", built.json.string("password"))
        assertEquals("bbr", built.json.string("congestion_control"))
        assertEquals("native", built.json.string("udp_relay_mode"))
        assertTrue(built.json.bool("zero_rtt_handshake"))
        assertEquals("10s", built.json.string("heartbeat"))
        assertTrue(built.json.obj("tls").bool("enabled"))
        assertFalse("QUIC protocol must not emit uTLS", built.json.obj("tls").contains("utls"))

        // Link round-trip
        val reparsed = OutboundFactory.parseLink(tuic.exportToLink()) as? Tuic
        assertNotNull(reparsed)
        assertEquals(uuid, reparsed!!.uuid)
        assertEquals("tuicpass", reparsed.password)
        assertEquals("bbr", reparsed.congestion_control)
        assertTrue(reparsed.zero_rtt_handshake)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashTUIC","type":"tuic","server":"3.4.5.6","port":8443,"uuid":"$uuid","password":"tp","congestion-controller":"cubic","udp-relay-mode":"quic","reduce-rtt":true,"heartbeat-interval":10000,"disable-sni":true}""",
        )
        val clashTuic = Tuic()
        assertTrue(clashTuic.parseFromClash(clashNode))
        assertEquals("cubic", clashTuic.congestion_control)
        assertEquals("quic", clashTuic.udp_relay_mode)
        assertEquals("10000ms", clashTuic.heartbeat)
        assertTrue(clashTuic.tls.disable_sni)
    }

    @Test
    fun anyTlsLinkJsonClashAndBuildMatchSingBoxSchema() {
        val link = "anytls://anypass@any.example.com:443?sni=any.example.com&fp=chrome&alpn=h2&idle_session_check_interval=30s&idle_session_timeout=60s&min_idle_session=4#AnyTLS1"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is AnyTls)
        val anyTls = parsed as AnyTls
        assertEquals("AnyTLS1", anyTls.name)
        assertEquals("anypass", anyTls.password)
        assertEquals("30s", anyTls.idle_session_check_interval)
        assertEquals("60s", anyTls.idle_session_timeout)
        assertEquals(4, anyTls.min_idle_session)
        assertTrue(anyTls.tls.enabled)
        assertTrue(anyTls.tls.utls.enabled)
        assertEquals("chrome", anyTls.tls.utls.fingerPrint)

        val built = anyTls.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("anytls", built.json.string("type"))
        assertEquals("anypass", built.json.string("password"))
        assertEquals("30s", built.json.string("idle_session_check_interval"))
        assertEquals("60s", built.json.string("idle_session_timeout"))
        assertEquals(4, built.json.int("min_idle_session"))
        assertTrue(built.json.obj("tls").bool("enabled"))
        assertEquals("chrome", built.json.obj("tls").obj("utls").string("fingerprint"))

        // v4war://add/ JSON link round-trip
        val jsonLink = anyTls.exportJsonLink()
        assertTrue(jsonLink.startsWith("v4war://add/"))
        val fromJsonLink = OutboundFactory.parseLink(jsonLink) as? AnyTls
        assertNotNull(fromJsonLink)
        assertEquals("anypass", fromJsonLink!!.password)
        assertEquals(4, fromJsonLink.min_idle_session)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashAnyTLS","type":"anytls","server":"4.5.6.7","port":443,"password":"ap","sni":"a.example.com","idle-session-check-interval":30,"idle-session-timeout":45,"min-idle-session":2}""",
        )
        val clashAny = AnyTls()
        assertTrue(clashAny.parseFromClash(clashNode))
        assertEquals("ap", clashAny.password)
        assertEquals("30s", clashAny.idle_session_check_interval)
        assertEquals("45s", clashAny.idle_session_timeout)
        assertEquals(2, clashAny.min_idle_session)
    }
}
