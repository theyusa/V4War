package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Http
import io.nekohasekai.sagernet.outbound.types.ShadowTls
import io.nekohasekai.sagernet.outbound.types.Ssh
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification for P4b native protocols: HTTP, SSH, ShadowTLS, and WireGuard / AmneziaWG. */
class P4bClassicTunnelAndWireGuardTest {

    @Test
    fun httpAndHttpsLinkJsonClashAndBuildMatchSingBoxSchema() {
        val httpsLink = "https://alice:secret@proxy.example.com:8443/tunnel?sni=proxy.example.com&insecure=1#HTTPS1"
        val parsed = OutboundFactory.parseLink(httpsLink)
        assertNotNull(parsed)
        assertTrue(parsed is Http)
        val http = parsed as Http
        assertEquals("HTTPS1", http.name)
        assertEquals("proxy.example.com", http.server)
        assertEquals(8443, http.serverPort)
        assertEquals("alice", http.username)
        assertEquals("secret", http.password)
        assertEquals("/tunnel", http.path)
        assertTrue(http.tls.enabled)
        assertTrue(http.tls.insecure)
        assertEquals("HTTPS", http.displayType())

        val built = http.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("http", built.json.string("type"))
        assertEquals("alice", built.json.string("username"))
        assertEquals("secret", built.json.string("password"))
        assertEquals("/tunnel", built.json.string("path"))
        assertTrue(built.json.obj("tls").bool("enabled"))

        // Plain HTTP link
        val plain = OutboundFactory.parseLink("http://plain.example.com#PlainHTTP") as? Http
        assertNotNull(plain)
        assertEquals(80, plain!!.serverPort)
        assertFalse(plain.tls.enabled)
        assertEquals("HTTP", plain.displayType())

        // Clash import with headers
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashHTTP","type":"http","server":"1.2.3.4","port":8080,"username":"u","password":"p","tls":true,"sni":"h.example.com","headers":{"X-Test":"1"}}""",
        )
        val clashHttp = Http()
        assertTrue(clashHttp.parseFromClash(clashNode))
        assertTrue(clashHttp.tls.enabled)
        val clashBuilt = clashHttp.build(BuildContext.DEFAULT)
        assertEquals("1", clashBuilt.json.obj("headers").string("X-Test"))
    }

    @Test
    fun sshLinkJsonClashAndBuildMatchSingBoxSchema() {
        val link = "ssh://root:pw123@ssh.example.com:2222?client_version=SSH-2.0-OpenSSH_9.6&host_key_algorithms=ssh-ed25519#SSH1"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is Ssh)
        val ssh = parsed as Ssh
        assertEquals("SSH1", ssh.name)
        assertEquals("ssh.example.com", ssh.server)
        assertEquals(2222, ssh.serverPort)
        assertEquals("root", ssh.user)
        assertEquals("pw123", ssh.password)
        assertEquals("SSH-2.0-OpenSSH_9.6", ssh.client_version)
        assertEquals(listOf("ssh-ed25519"), ssh.host_key_algorithms)

        val built = ssh.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("ssh", built.json.string("type"))
        assertEquals("root", built.json.string("user"))
        assertEquals("pw123", built.json.string("password"))
        assertEquals("SSH-2.0-OpenSSH_9.6", built.json.string("client_version"))
        assertEquals("ssh-ed25519", built.json.array("host_key_algorithms")[0])

        // Link round-trip
        val reparsed = OutboundFactory.parseLink(ssh.exportToLink()) as? Ssh
        assertNotNull(reparsed)
        assertEquals("root", reparsed!!.user)
        assertEquals("pw123", reparsed.password)
        assertEquals("SSH-2.0-OpenSSH_9.6", reparsed.client_version)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashSSH","type":"ssh","server":"2.3.4.5","port":22,"username":"ops","password":"opspw","client-version":"SSH-2.0-Test"}""",
        )
        val clashSsh = Ssh()
        assertTrue(clashSsh.parseFromClash(clashNode))
        assertEquals("ops", clashSsh.user)
        assertEquals("opspw", clashSsh.password)
        assertEquals("SSH-2.0-Test", clashSsh.client_version)
    }

    @Test
    fun shadowTlsLinkJsonClashAndBuildMatchSingBoxSchema() {
        val link = "shadowtls://stpass@st.example.com:443?version=3&sni=www.example.com&fp=chrome#ST3"
        val parsed = OutboundFactory.parseLink(link)
        assertNotNull(parsed)
        assertTrue(parsed is ShadowTls)
        val st = parsed as ShadowTls
        assertEquals("ST3", st.name)
        assertEquals(3, st.version)
        assertEquals("stpass", st.password)
        assertTrue(st.tls.enabled)
        assertEquals("www.example.com", st.tls.server_name)
        assertEquals("chrome", st.tls.utls.fingerPrint)

        val built = st.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("shadowtls", built.json.string("type"))
        assertEquals(3, built.json.int("version"))
        assertEquals("stpass", built.json.string("password"))
        assertTrue(built.json.obj("tls").bool("enabled"))
        assertEquals("www.example.com", built.json.obj("tls").string("server_name"))
        assertEquals("chrome", built.json.obj("tls").obj("utls").string("fingerprint"))

        // JSON round-trip
        val fromJson = OutboundFactory.fromJson(st.exportToJson()) as? ShadowTls
        assertNotNull(fromJson)
        assertEquals(3, fromJson!!.version)
        assertEquals("stpass", fromJson.password)

        // Clash import
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashST","type":"shadowtls","server":"3.4.5.6","port":443,"version":2,"password":"st2","sni":"cdn.example.com"}""",
        )
        val clashSt = ShadowTls()
        assertTrue(clashSt.parseFromClash(clashNode))
        assertEquals(2, clashSt.version)
        assertEquals("st2", clashSt.password)
        assertEquals("cdn.example.com", clashSt.tls.server_name)
    }

    @Test
    fun multiPeerRoutesSurvivePrimaryPeerEdit() {
        val source = JsonInput.parseObject("""{"type":"wireguard","peers":[
          {"address":"a.example","port":51820,"public_key":"a","allowed_ips":["10.0.0.0/8"]},
          {"address":"b.example","port":51821,"public_key":"b","allowed_ips":["192.168.0.0/16"],"reserved":[1,2,3]}
        ]}""")
        val wg = OutboundFactory.fromJson(source) as WireGuard
        wg.server = "new.example"
        val reopened = OutboundFactory.fromJson(wg.exportToJson()) as WireGuard
        val peers = reopened.exportToJson().array("peers")
        assertEquals(2, peers.size)
        assertEquals("new.example", (peers[0] as JsonObject).string("address"))
        assertEquals(listOf("10.0.0.0/8"), (peers[0] as JsonObject).array("allowed_ips").strings())
        assertEquals(source.array("peers")[1], peers[1])
        assertEquals("", reopened.exportToLink())
        assertTrue((OutboundFactory.parseLink("amneziawg://priv@wg.example:51820?publickey=p") as WireGuard).hasAmnezia())
    }

    @Test
    fun wireGuardAndAmneziaWgBuildFlatRootEndpointAndConfigGeneratorPlacesUnderEndpoints() {
        val awgLink = "awg://privKeyBase64@wg.example.com:51820?address=10.0.0.2/32,fd00::2/128&publickey=pubKeyBase64&presharedkey=pskBase64&mtu=1280&reserved=12,34,56&keepalive=25&jc=4&jmin=40&jmax=70&s1=15&s2=25&h1=100-200&h2=300&i1=%3Cb%200x1a2b%3E&random_trailers=1#AWG1"
        val parsed = OutboundFactory.parseLink(awgLink)
        assertNotNull(parsed)
        assertTrue(parsed is WireGuard)
        val wg = parsed as WireGuard
        assertTrue(wg.isEndpoint())
        assertTrue(wg.hasAmnezia())
        assertEquals("AmneziaWG", wg.displayType())
        assertEquals("AWG1", wg.name)
        assertEquals("wg.example.com", wg.server)
        assertEquals(51820, wg.serverPort)
        assertEquals(listOf("10.0.0.2/32", "fd00::2/128"), wg.address)
        assertEquals("privKeyBase64", wg.private_key)
        assertEquals("pubKeyBase64", wg.peer_public_key)
        assertEquals("pskBase64", wg.pre_shared_key)
        assertEquals(1280, wg.mtu)
        assertEquals("12,34,56", wg.reserved)
        assertEquals("25", wg.persistent_keepalive_interval)
        assertEquals(4, wg.jc)
        assertEquals("100-200", wg.h1)
        assertEquals("300", wg.h2)
        assertEquals("<b 0x1a2b>", wg.i1)
        assertTrue(wg.random_trailers)

        val built = wg.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        val json = built.json
        assertEquals("wireguard", json.string("type"))
        // WireGuardEndpointOptions has peers[], not root server/server_port, and AWG fields are flat at root
        assertFalse("WireGuard endpoint must not emit root server", json.contains("server"))
        assertFalse("WireGuard endpoint must not emit root server_port", json.contains("server_port"))
        assertFalse("AmneziaWG fields must be flat at root without wrapper key", json.contains("amnezia"))
        assertEquals("privKeyBase64", json.string("private_key"))
        assertEquals(1280, json.int("mtu"))
        assertEquals(4, json.int("jc"))
        assertEquals("100-200", json.string("h1"))
        assertEquals(300, json.int("h2"))
        assertEquals("<b 0x1a2b>", json.string("i1"))
        assertTrue(json.bool("random_trailers"))

        val peer = json.array("peers")[0] as JsonObject
        assertEquals("wg.example.com", peer.string("address"))
        assertEquals(51820, peer.int("port"))
        assertEquals("pubKeyBase64", peer.string("public_key"))
        assertEquals("pskBase64", peer.string("pre_shared_key"))
        assertEquals(25, peer.int("persistent_keepalive_interval"))
        assertEquals(3, peer.array("reserved").size)
        assertEquals(12L, peer.array("reserved")[0])

        // JSON round-trip via OutboundFactory.fromJson
        val fromJson = OutboundFactory.fromJson(wg.exportToJson()) as? WireGuard
        assertNotNull(fromJson)
        assertEquals("wg.example.com", fromJson!!.server)
        assertEquals(51820, fromJson.serverPort)
        assertEquals("pubKeyBase64", fromJson.peer_public_key)
        assertEquals("100-200", fromJson.h1)

        // Clash import with amnezia-wg-option
        val clashNode = JsonInput.parseObject(
            """{"name":"ClashWG","type":"wireguard","server":"5.6.7.8","port":51820,"ip":"10.0.0.5","private-key":"pk","public-key":"pub","mtu":1380,"reserved":[1,2,3],"amnezia-wg-option":{"jc":3,"jmin":20,"jmax":50,"h1":"1000"}}""",
        )
        val clashWg = WireGuard()
        assertTrue(clashWg.parseFromClash(clashNode))
        assertEquals(listOf("10.0.0.5/32"), clashWg.address)
        assertEquals("1,2,3", clashWg.reserved)
        assertEquals(3, clashWg.jc)
        assertEquals("1000", clashWg.h1)

        // ConfigGenerator places WireGuard under top-level `endpoints` (not `outbounds`)
        val provider = object : ProfileProvider {
            override fun get(id: Long): Outbound? = if (id == 7L) wg else null
        }
        val gen = ConfigGenerator(
            provider,
            GeneratorSettings(vpnMode = false),
            BuildContext.DEFAULT,
            RoutingInput.DEFAULT,
        )
        val cfg = gen.build(7L)
        assertTrue("ConfigGenerator failed: ${cfg.error}", cfg.ok)
        val root = JsonInput.parseObject(cfg.coreConfig)
        val endpoints = root.array("endpoints")
        assertTrue("WireGuard must be placed in endpoints[]", endpoints.any { (it as? JsonObject)?.string("type") == "wireguard" && it.string("tag") == "proxy" })
        val outbounds = root.array("outbounds")
        assertFalse("WireGuard must not be placed in outbounds[]", outbounds.any { (it as? JsonObject)?.string("type") == "wireguard" })
    }

    @Test
    fun httpAndSshValidationWarnOnIncompleteCredentials() {
        val http = Http().apply {
            server = "proxy.example.com"
            serverPort = 8080
            password = "secret-without-user"
        }
        val httpIssues = ArrayList<Issue>()
        http.validate(httpIssues, BuildContext.DEFAULT)
        assertTrue(httpIssues.any { it.severity == Severity.Warning && it.field == "username" })

        val sshNoAuth = Ssh().apply {
            server = "ssh.example.com"
            serverPort = 22
            user = "ops"
        }
        val sshNoAuthIssues = ArrayList<Issue>()
        sshNoAuth.validate(sshNoAuthIssues, BuildContext.DEFAULT)
        assertTrue(sshNoAuthIssues.any { it.severity == Severity.Warning && it.field == "password" })

        val sshWithKey = Ssh().apply {
            server = "ssh.example.com"
            serverPort = 22
            user = "ops"
            private_key = mutableListOf("-----BEGIN OPENSSH PRIVATE KEY-----")
        }
        val sshWithKeyIssues = ArrayList<Issue>()
        sshWithKey.validate(sshWithKeyIssues, BuildContext.DEFAULT)
        assertTrue(sshWithKeyIssues.none { it.severity == Severity.Warning && it.field == "password" })
    }
}
