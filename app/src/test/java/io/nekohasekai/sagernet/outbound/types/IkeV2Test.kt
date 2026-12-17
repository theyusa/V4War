package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.group.SubscriptionNameFilter
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.AutoSelectorSkip
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.ui.json.ProfileJson
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IkeV2Test {

    @Test
    fun linkParseAndExportRoundTripPreservesSchemaFields() {
        val link = "ikev2://alice:s3cr3t@vpn.example.com:500?transport=udp_encapsulation&nat_traversal_port=4500&tcp_fallback=1&tcp_fallback_port=8443&psk=mypsk&local_id=alice%40example.com&remote_id=vpn.example.com&post_quantum=preferred&mtu=1360&dpd_interval=30s#Office%20IKEv2"
        val parsed = OutboundFactory.parseLink(link) as? IkeV2
        assertNotNull(parsed)
        parsed!!
        assertEquals("Office IKEv2", parsed.name)
        assertEquals("vpn.example.com", parsed.server)
        assertEquals(500, parsed.serverPort)
        assertEquals("alice", parsed.username)
        assertEquals("s3cr3t", parsed.password)
        assertEquals("mypsk", parsed.pre_shared_key)
        assertEquals("udp_encapsulation", parsed.transport)
        assertEquals(4500, parsed.nat_traversal_port)
        assertTrue(parsed.tcp_fallback)
        assertEquals(8443, parsed.tcp_fallback_port)
        assertEquals("alice@example.com", parsed.local_id)
        assertEquals("vpn.example.com", parsed.remote_id)
        assertEquals("preferred", parsed.post_quantum)
        assertEquals(1360, parsed.mtu)
        assertEquals("30s", parsed.dpd_interval)

        val reparsed = OutboundFactory.parseLink(parsed.exportToLink()) as? IkeV2
        assertNotNull(reparsed)
        assertEquals(parsed.server, reparsed!!.server)
        assertEquals(parsed.transport, reparsed.transport)
        assertEquals(parsed.pre_shared_key, reparsed.pre_shared_key)
        assertEquals(parsed.post_quantum, reparsed.post_quantum)
    }

    @Test
    fun jsonParseBuildAndConfigGeneratorPlaceIkeV2InEndpoints() {
        val raw = JsonInput.parseObject(
            """
            {
              "type": "ikev2-client",
              "tag": "Corp IKEv2",
              "server": "198.51.100.20",
              "server_port": 500,
              "transport": "tcp",
              "tcp_fallback_port": 443,
              "username": "bob",
              "password": "pw",
              "ike_proposals": ["aes256gcm16-prfsha256-modp2048"],
              "esp_proposals": ["chacha20poly1305"],
              "eap_tls": {
                "identity": "bob@corp",
                "server_name": "ikev2.corp"
              },
              "mtu": 1400
            }
            """.trimIndent(),
        )
        val parsed = OutboundFactory.fromJson(raw) as? IkeV2
        assertNotNull(parsed)
        parsed!!
        assertTrue(parsed.isEndpoint())
        assertEquals("IKEv2", parsed.displayType())

        val built = parsed.buildChecked(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        assertEquals("ikev2-client", built.json.string("type"))
        assertEquals("198.51.100.20", built.json.string("server"))
        assertEquals("tcp", built.json.string("transport"))
        assertEquals("bob@corp", built.json.obj("eap_tls").string("identity"))

        // ConfigGenerator places native endpoints in "endpoints" array, not "outbounds"
        val cfgResult = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 7L) parsed else null },
            settings = GeneratorSettings(vpnMode = true),
            buildContext = BuildContext.DEFAULT,
        ).build(7L)
        assertTrue(cfgResult.error, cfgResult.ok)
        val coreJson = JsonInput.parseObject(cfgResult.coreConfig)
        val endpoints = coreJson.array("endpoints").filterIsInstance<JsonObject>()
        val proxyEndpoint = endpoints.firstOrNull { it.string("tag") == "proxy" }
        assertNotNull("Expected ikev2-client under endpoints with tag=proxy", proxyEndpoint)
        assertEquals("ikev2-client", proxyEndpoint!!.string("type"))

        val outbounds = coreJson.array("outbounds").filterIsInstance<JsonObject>()
        assertNull(outbounds.firstOrNull { it.string("type") == "ikev2-client" })
    }

    @Test
    fun validationEnforcesCredentialsAndValidEnumsAndStripCredentialsClearsSecrets() {
        val invalid = IkeV2().apply {
            server = "vpn.example.com"
            serverPort = 500
            transport = "invalid_transport"
        }
        val rawIssues = ArrayList<Issue>()
        invalid.validate(rawIssues, BuildContext.DEFAULT)
        val issues = rawIssues.filter { it.severity == Severity.Error }
        assertTrue(issues.any { it.field == "transport" })
        assertTrue(issues.any { it.field == "pre_shared_key" })

        val valid = IkeV2().apply {
            server = "vpn.example.com"
            serverPort = 500
            pre_shared_key = "topsecret"
            password = "pw"
            eap_tls_client_certificate = mutableListOf("CLIENT-CERT")
            eap_tls_client_key = mutableListOf("PRIVATE-KEY")
        }
        val validIssues = ArrayList<Issue>()
        valid.validate(validIssues, BuildContext.DEFAULT)
        assertTrue(validIssues.none { it.severity == Severity.Error })

        valid.stripCredentials()
        assertEquals("", valid.pre_shared_key)
        assertEquals("", valid.password)
        assertFalse(valid.eap_tls_client_key.isNotEmpty())
    }

    @Test
    fun ikev2IntegratedWithProfileJsonProxyEntityFilterAndAutoSelector() {
        val ikev2 = IkeV2().apply {
            server = "vpn.example.com"
            serverPort = 500
            pre_shared_key = "psk"
        }
        assertEquals("ikev2-client", ProfileJson.relaxations(ikev2).typeAliases["ikev2"])
        assertTrue(ProxyEntity(type = "ikev2").isVpnProfile())

        val filterIds = SubscriptionNameFilter.PROTOCOLS.map { it.id }.toSet()
        assertTrue(filterIds.contains("ikev2"))
        assertTrue(filterIds.contains("tailscale"))

        val socks = Socks().apply {
            name = "BackupSocks"
            server = "198.51.100.1"
            serverPort = 1080
        }
        val selector = AutoSelector().apply {
            name = "Auto"
            gids = mutableListOf(10L)
        }
        val store = SelectorStore { gid ->
            if (gid == 10L) {
                SelectorGroup(
                    id = 10L,
                    name = "Pool",
                    landingProxyId = -1L,
                    frontProxyId = -1L,
                    landingProxy = null,
                    frontProxy = null,
                    members = listOf(
                        SelectorMember(101L, ikev2, latency = 50, latencyAt = 1000L, testCountry = "DE"),
                        SelectorMember(102L, socks, latency = 40, latencyAt = 1000L, testCountry = "DE"),
                    ),
                )
            } else {
                null
            }
        }
        val plan = AutoSelectorPlanner(store).plan(1L, selector)
        assertTrue(plan.ok)
        assertEquals(1, plan.eligible)
        assertTrue(plan.skipped.any { it.first == AutoSelectorSkip.ManagementEndpoint && it.second == 1 })
        assertNull(OutboundFactory.parseLink("ikev2://?psk=123"))
    }
}
