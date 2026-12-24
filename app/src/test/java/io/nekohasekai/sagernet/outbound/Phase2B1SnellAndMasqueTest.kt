package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.WarpHop
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Masque
import io.nekohasekai.sagernet.outbound.types.Snell
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2B1SnellAndMasqueTest {

    @Test
    fun snellMultiUserKeysSurviveImportAndExport() {
        for (version in listOf(4, 6)) {
            val link = "snell://client-key@server.example:1234?psk=shared-key&version=$version"
            val node = OutboundFactory.parseLink(link) as Snell
            val restored = OutboundFactory.parseLink(node.exportToLink()) as Snell
            val config = restored.buildChecked(BuildContext.DEFAULT).json
            assertEquals("client-key", config.string("userkey"))
            assertEquals("shared-key", config.string("psk"))
            assertEquals(version, config.int("version"))
        }
    }

    @Test
    fun snellVersionAliasCannotSilentlyDowngrade() {
        assertFalse(Snell().parseFromLink("snell://secret@example.com:443?v=5"))
        val node = Snell()
        assertTrue(node.parseFromLink("snell://secret@example.com:443?v=6"))
        assertEquals(6, node.version)
    }

    @Test
    fun snellV4AndV6UriParseAndBuildRoundTrip() {
        val v4Link = "snell://secret-psk@snell.example.com:8443?version=4&obfs_mode=http&obfs_host=cdn.example.com&reuse=true&network=tcp#SnellV4"
        val parsedV4 = ProfileImport.parse(v4Link)
        assertTrue("Expected no import errors", parsedV4.reports.isEmpty())
        assertEquals(1, parsedV4.outbounds.size)
        val snellV4 = parsedV4.outbounds.first() as Snell
        assertEquals("SnellV4", snellV4.name)
        assertEquals("snell.example.com", snellV4.server)
        assertEquals(8443, snellV4.serverPort)
        assertEquals(4, snellV4.version)
        assertEquals("secret-psk", snellV4.psk)
        assertEquals("http", snellV4.obfs_mode)
        assertEquals("cdn.example.com", snellV4.obfs_host)
        assertTrue(snellV4.reuse)
        assertEquals("tcp", snellV4.network)

        val builtV4 = snellV4.build(BuildContext.DEFAULT)
        assertTrue(builtV4.ok)
        val jsonV4 = builtV4.json
        assertEquals("snell", jsonV4.string("type"))
        assertEquals(4, jsonV4.int("version"))
        assertEquals("secret-psk", jsonV4.string("psk"))
        assertEquals("http", jsonV4.string("obfs_mode"))
        assertEquals("cdn.example.com", jsonV4.string("obfs_host"))
        assertFalse(jsonV4.contains("mode"))

        val v6Link = "snell://v6-psk@snell6.example.com:9443?version=6&userkey=ukey123&mode=unshaped#SnellV6"
        val snellV6 = ProfileImport.parse(v6Link).outbounds.first() as Snell
        assertEquals(6, snellV6.version)
        assertEquals("ukey123", snellV6.userkey)
        assertEquals("unshaped", snellV6.mode)
        val jsonV6 = snellV6.build(BuildContext.DEFAULT).json
        assertEquals(6, jsonV6.int("version"))
        assertEquals("unshaped", jsonV6.string("mode"))
        assertFalse(jsonV6.contains("obfs_mode"))
        assertFalse(jsonV6.contains("obfs_host"))

        val reparsed = Snell().apply {
            assertTrue(parseFromJson(jsonV4))
        }
        assertEquals("snell.example.com", reparsed.server)
        assertEquals(8443, reparsed.serverPort)
        assertEquals(4, reparsed.version)
        assertEquals("http", reparsed.obfs_mode)

        val exported = snellV4.exportToLink()
        val fromExported = ProfileImport.parse(exported).outbounds.first() as Snell
        assertEquals(snellV4.server, fromExported.server)
        assertEquals(snellV4.serverPort, fromExported.serverPort)
        assertEquals(snellV4.psk, fromExported.psk)
        assertEquals(snellV4.obfs_mode, fromExported.obfs_mode)
    }

    @Test
    fun snellClashYamlParsesObfsOpts() {
        val clashJson = JsonInput.parseObject(
            """
            {
              "name": "ClashSnell",
              "type": "snell",
              "server": "clash.example.com",
              "port": 6160,
              "psk": "clash-psk",
              "version": 4,
              "reuse": true,
              "udp": false,
              "obfs-opts": {
                "mode": "tls",
                "host": "obfs.example.com"
              }
            }
            """.trimIndent(),
        )
        val snell = Snell()
        assertTrue(snell.parseFromClash(clashJson))
        assertEquals("ClashSnell", snell.name)
        assertEquals("clash.example.com", snell.server)
        assertEquals(6160, snell.serverPort)
        assertEquals("clash-psk", snell.psk)
        assertEquals(4, snell.version)
        assertTrue(snell.reuse)
        assertEquals("tcp", snell.network)
        assertEquals("tls", snell.obfs_mode)
        assertEquals("obfs.example.com", snell.obfs_host)
    }

    @Test
    fun masqueCloudflareAndStandardUriJsonRoundTripAndValidation() {
        val priv = "MIIBAgEAMA=="
        val pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestdA=="
        val link = "masque://engage.cloudflareclient.com:443?profile=cloudflare&vhttp=h3&private_key=$priv&public_key=$pub&ip=172.16.0.2/32&ipv6=2606:4700:110::2/128&mtu=1280&sni=consumer-masque.cloudflareclient.com&idle_timeout=30s&keep_alive_period=15s&network_list=udp#MasqueCF"
        val parsed = ProfileImport.parse(link)
        assertTrue("Expected no import errors: ${parsed.reports}", parsed.reports.isEmpty())
        val masque = parsed.outbounds.first() as Masque
        assertEquals("MasqueCF", masque.name)
        assertEquals("engage.cloudflareclient.com", masque.server)
        assertEquals(443, masque.serverPort)
        assertEquals("cloudflare", masque.profile)
        assertEquals("h3", masque.vhttp)
        assertEquals(priv, masque.private_key)
        assertEquals(pub, masque.public_key)
        assertEquals("172.16.0.2/32", masque.ip)
        assertEquals("2606:4700:110::2/128", masque.ipv6)
        assertEquals(1280, masque.mtu)
        assertEquals("consumer-masque.cloudflareclient.com", masque.tls.server_name)
        assertEquals("udp", masque.network_list)

        val built = masque.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        val json = built.json
        assertEquals("masque-client", json.string("type"))
        assertFalse("MASQUEOutboundOptions must not have root tls_fragment", json.contains("tls_fragment"))
        assertEquals("cloudflare", json.string("profile"))
        assertEquals(3, json.int("version"))
        assertTrue(json.bool("disable_version_fallback"))
        assertEquals(priv, json.string("private_key"))
        assertEquals(pub, json.string("public_key"))
        assertEquals(listOf("172.16.0.2/32", "2606:4700:110::2/128"), json.array("address").strings())
        assertFalse(json.contains("ipv6"))
        assertFalse(json.contains("ip"))
        assertEquals("30s", json.string("tunnel_idle_timeout"))
        assertEquals("15s", json.string("keep_alive_period"))
        assertEquals(1280, json.int("mtu"))
        assertEquals("udp", json.string("network_list"))
        assertEquals("consumer-masque.cloudflareclient.com", json.obj("tls").string("server_name"))

        val stored = masque.exportToJson()
        assertEquals("masque", stored.string("type"))
        val reparsed = Masque().apply { assertTrue(parseFromJson(stored)) }
        assertEquals(masque.private_key, reparsed.private_key)
        assertEquals(masque.public_key, reparsed.public_key)
        assertEquals(masque.ip, reparsed.ip)
        assertEquals(masque.ipv6, reparsed.ipv6)

        val roundTrip = ProfileImport.parse(masque.exportToLink()).outbounds.first() as Masque
        assertEquals(masque.server, roundTrip.server)
        assertEquals(masque.profile, roundTrip.profile)
        assertEquals(masque.vhttp, roundTrip.vhttp)
        assertEquals(masque.private_key, roundTrip.private_key)

        // Standard MASQUE profile with https endpoint URI, vhttp=h3 and custom MTU passes build and validation.
        val stdValid = Masque().apply {
            name = "MasqueStd"
            server = "masque.example.com"
            serverPort = 443
            profile = "standard"
            vhttp = "h3"
            uri = "https://masque.example.com/.well-known/masque/ip/"
            ip = "10.0.0.2/32"
            mtu = 1450
            tls.enabled = true
        }
        val stdIssues = mutableListOf<Issue>()
        stdValid.validate(stdIssues, BuildContext.DEFAULT)
        assertTrue("Expected zero validation issues for valid standard MASQUE, got: $stdIssues", stdIssues.isEmpty())

        val stdBuilt = stdValid.build(BuildContext.DEFAULT)
        assertTrue(stdBuilt.ok)
        assertEquals("standard", stdBuilt.json.string("profile"))
        assertEquals(3, stdBuilt.json.int("version"))
        assertTrue(stdBuilt.json.bool("disable_version_fallback"))
        assertEquals("/.well-known/masque/ip/", stdBuilt.json.string("path"))
        assertEquals("masque.example.com", stdBuilt.json.obj("headers").string("Host"))
        assertEquals(1450, stdBuilt.json.int("mtu"))
    }

    @Test
    fun snellQueryPskAndBareReuse() {
        val snell = Snell()
        assertTrue(snell.parseFromLink("snell://snell.example.com:8443?psk=query-psk&version=4&reuse#BareReuse"))
        assertEquals("query-psk", snell.psk)
        assertTrue(snell.reuse)
        assertEquals(4, snell.version)
        assertEquals("BareReuse", snell.name)
    }

    @Test
    fun masqueClashYamlLegacyJsonAndIntegrationContracts() {
        assertEquals(16000, Masque.MAX_H2_MTU)
        val clash = JsonInput.parseObject(
            """
            {
              "name": "ClashMasque",
              "type": "masque",
              "server": "162.159.198.2",
              "port": 443,
              "private-key": "MIIBAgEAMA==",
              "public-key": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestdA==",
              "ip": "172.16.0.2",
              "ipv6": "2606:4700:110::2",
              "mtu": 1400,
              "sni": "consumer-masque.cloudflareclient.com",
              "skip-cert-verify": true,
              "network": "h2"
            }
            """.trimIndent(),
        )
        val fromClash = Masque()
        assertTrue(fromClash.parseFromClash(clash))
        assertEquals("MIIBAgEAMA==", fromClash.private_key)
        assertEquals("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestdA==", fromClash.public_key)
        assertEquals("172.16.0.2/32", fromClash.ip)
        assertEquals("2606:4700:110::2/128", fromClash.ipv6)
        assertEquals(1400, fromClash.mtu)
        assertEquals("h2", fromClash.vhttp)
        assertTrue(fromClash.tls.insecure)

        // Legacy sing-box endpoint JSON (`address`, `peer_public_key`, `http_version`) and missing `tls.server_name`
        val legacyJson = JsonInput.parseObject(
            """
            {
              "type": "masque",
              "tag": "LegacyMasque",
              "server": "162.159.198.2",
              "server_port": 443,
              "private_key": "MIIBAgEAMA==",
              "peer_public_key": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestdA==",
              "address": ["172.16.0.2/32", "2606:4700:110::2/128"],
              "http_version": 2,
              "mtu": 1450,
              "tls": { "enabled": true }
            }
            """.trimIndent(),
        )
        val fromLegacy = Masque()
        assertTrue(fromLegacy.parseFromJson(legacyJson))
        assertEquals("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestdA==", fromLegacy.public_key)
        assertEquals("172.16.0.2/32", fromLegacy.ip)
        assertEquals("2606:4700:110::2/128", fromLegacy.ipv6)
        assertEquals("h2", fromLegacy.vhttp)
        assertEquals("", fromLegacy.tls.server_name)
        assertEquals("MIIBAgEAMA==", fromLegacy.exportIdentity().string("private_key"))

        // Validation with MTU <= 16000 on h2 passes cleanly
        val validH2Issues = mutableListOf<Issue>()
        fromLegacy.validate(validH2Issues, BuildContext.DEFAULT)
        assertTrue("Expected zero validation issues: $validH2Issues", validH2Issues.isEmpty())

        // build() drops `tls_fragment` on root and `reality` inside `tls`
        fromLegacy.tls.reality.enabled = true
        fromLegacy.tls.reality.public_key = "reality-pub"
        val built = fromLegacy.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertFalse(built.json.contains("tls_fragment"))
        assertFalse(built.json.obj("tls").contains("reality"))

        // Legacy MASQUE profiles now build RC11 client endpoints.
        assertTrue(fromLegacy.isEndpoint())
        val customMasque = Custom().apply {
            subtype = Custom.CUSTOM_OUTBOUND
            config = """{"type":"masque","server":"162.159.198.2"}"""
        }
        assertFalse(customMasque.isEndpoint())
    }

    @Test
    fun warpHopMasqueMissingAndOutboundHttpModes() {
        val incomplete = GeneratorSettings(
            enableWarp = true,
            warpMode = "masque",
            warpMasqueEp = "162.159.198.1:443",
            warpMasquePrivateKey = "",
            warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32"),
        )
        assertTrue(WarpHop.missing(incomplete))

        val modes = mapOf(0 to "auto", 1 to "h3", 2 to "h2")
        for ((httpMode, expectedVhttp) in modes) {
            val settings = GeneratorSettings(
                enableWarp = true,
                warpMode = "masque",
                warpMasqueEp = "[2606:4700:102::1]:443",
                warpMasquePrivateKey = "MIIBAgEAMA==",
                warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
                warpMasqueIfcAddrs = listOf("172.16.0.2/32", "2606:4700:110::2/128"),
                warpMasqueSni = "",
                warpMasqueHttpMode = httpMode,
            )
            assertFalse(WarpHop.missing(settings))
            val out = WarpHop.outbound(settings) as Masque
            assertEquals("warp", out.name)
            assertEquals("2606:4700:102::1", out.server)
            assertEquals(443, out.serverPort)
            assertEquals("cloudflare", out.profile)
            assertEquals(expectedVhttp, out.vhttp)
            assertEquals("172.16.0.2/32", out.ip)
            assertEquals("2606:4700:110::2/128", out.ipv6)
            assertEquals(1280, out.mtu)
            assertEquals("consumer-masque.cloudflareclient.com", out.tls.server_name)

            val built = out.build(BuildContext.DEFAULT)
            assertTrue(built.ok)
            assertEquals("masque-client", built.json.string("type"))
            assertEquals("warp", out.name)
            assertEquals(if (httpMode == 2) 2 else 3, built.json.int("version"))
            assertEquals(httpMode != 0, built.json.bool("disable_version_fallback"))
            assertTrue(out.isEndpoint())
        }
    }
}
