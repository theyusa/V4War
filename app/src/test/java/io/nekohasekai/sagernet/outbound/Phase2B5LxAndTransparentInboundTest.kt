package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteRule
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase2B5LxAndTransparentInboundTest {

    private fun fastFailConfig(settings: GeneratorSettings): JSONObject {
        val result = ConfigGenerator(profiles = testProfiles(), settings = settings,
            buildContext = BuildContext.DEFAULT).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        return JSONObject(result.coreConfig)
    }

    private fun assertNoLookahead(core: JSONObject) {
        val rules = core.getJSONObject("route").getJSONArray("rules")
        for (i in 0 until rules.length()) {
            assertFalse(rules.getJSONObject(i).has("tcp_lookahead"))
        }
    }

    @Test
    fun adaptiveDnsUsesOnlyGeneratedDirectTagsIndependentlyOfFastFail() {
        val dns = fastFailConfig(GeneratorSettings(vpnMode = true, ipv6Enabled = true, lxFastFail = false))
            .getJSONObject("dns")
        val tags = dns.getJSONArray("adaptive_direct_servers")
        assertTrue(tags.length() > 0)
        val servers = dns.getJSONArray("servers")
        val serverTags = (0 until servers.length()).map { servers.getJSONObject(it).getString("tag") }.toSet()
        for (i in 0 until tags.length()) {
            val tag = tags.getString(i)
            assertTrue(tag.startsWith("dns-direct"))
            assertTrue(tag in serverTags)
        }
        assertFalse(fastFailConfig(GeneratorSettings(vpnMode = true, ipv6Enabled = false))
            .getJSONObject("dns").has("adaptive_direct_servers"))
    }

    @Test
    fun directTcpFallbackIsLimitedToFamilyIndependentRouting() {
        fun direct(core: JSONObject): JSONObject {
            val outbounds = core.getJSONArray("outbounds")
            return (0 until outbounds.length()).map { outbounds.getJSONObject(it) }
                .first { it.optString("tag") == "direct" }
        }
        val settings = GeneratorSettings(vpnMode = true, ipv6Enabled = true)
        assertTrue(direct(fastFailConfig(settings)).has("adaptive_ipv4_fallback_servers"))
        assertFalse(direct(fastFailConfig(settings.copy(fakeDns = true))).has("adaptive_ipv4_fallback_servers"))
        assertFalse(direct(fastFailConfig(settings.copy(resolveDomainStrategy = "ipv6_only")))
            .has("adaptive_ipv4_fallback_servers"))

        fun routeCore(selector: String): JSONObject {
            val profile = io.nekohasekai.sagernet.route.RouteProfile.defaultProfile()
            assertTrue(profile.appendSimpleAddressRule(selector, io.nekohasekai.sagernet.route.OutboundIds.DIRECT))
            val result = ConfigGenerator(profiles = testProfiles(), settings = settings,
                buildContext = BuildContext.DEFAULT,
                routing = io.nekohasekai.sagernet.outbound.config.RoutingInput(profile,
                    io.nekohasekai.sagernet.outbound.config.RoutingInput.DEFAULT.catalog)).build(1L)
            assertTrue("Config build: ${result.error}", result.ok)
            return JSONObject(result.coreConfig)
        }
        assertTrue(direct(routeCore("suffix:example.com")).has("adaptive_ipv4_fallback_servers"))
        assertFalse(direct(routeCore("ip:192.0.2.0/24")).has("adaptive_ipv4_fallback_servers"))
    }

    @Test
    fun fastFailExplicitlyDisabled() {
        val core = fastFailConfig(GeneratorSettings(lxFastFail = false, vpnMode = true, ipv6Enabled = true))
        assertFalse(core.optJSONObject("lx")?.has("fast_fail") == true)
        assertNoLookahead(core)
    }

    @Test
    fun fastFailDefaultsOnForIpv6Vpn() {
        val core = fastFailConfig(GeneratorSettings(vpnMode = true, ipv6Enabled = true))
        val fastFail = core.getJSONObject("lx").getJSONObject("fast_fail")
        val auto = fastFail.getJSONObject("auto")
        assertTrue(auto.getBoolean("ip_version"))
        assertFalse(auto.getBoolean("allowed_ips"))
        assertFalse(auto.getBoolean("network"))
        assertTrue(fastFail.getBoolean("ipv6_only"))
        assertTrue(fastFail.getJSONObject("ipv6_probe").getBoolean("confirmed_only"))
        val rules = core.getJSONObject("route").getJSONArray("rules")
        val sniff = (0 until rules.length()).map { rules.getJSONObject(it) }
            .single { it.optString("action") == "sniff" }
        val versions = sniff.getJSONObject("tcp_lookahead").getJSONArray("ip_version")
        assertEquals(1, versions.length())
        assertEquals(6, versions.getInt(0))
    }

    @Test
    fun fastFailDefersLookaheadWhenResolveEnabled() {
        val core = fastFailConfig(GeneratorSettings(vpnMode = true, ipv6Enabled = true,
            resolveDomainStrategy = "prefer_ipv4"))
        assertTrue(core.getJSONObject("lx").has("fast_fail"))
        assertNoLookahead(core)
    }

    @Test
    fun fastFailDefersLookaheadWithDomainRouting() {
        val profile = io.nekohasekai.sagernet.route.RouteProfile.defaultProfile()
        assertTrue(profile.appendSimpleAddressRule("suffix:example.com", io.nekohasekai.sagernet.route.OutboundIds.DIRECT))
        val result = ConfigGenerator(profiles = testProfiles(),
            settings = GeneratorSettings(vpnMode = true, ipv6Enabled = true),
            buildContext = BuildContext.DEFAULT,
            routing = io.nekohasekai.sagernet.outbound.config.RoutingInput(profile,
                io.nekohasekai.sagernet.outbound.config.RoutingInput.DEFAULT.catalog)).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        val core = JSONObject(result.coreConfig)
        assertTrue(core.getJSONObject("lx").has("fast_fail"))
        assertNoLookahead(core)
    }

    @Test
    fun directDomainRoutesBeforeDefaultQuicRejectionAndUsesDirectDns() {
        val vless = Vless().apply {
            server = "198.51.100.10"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
        }
        val socks4 = Socks().apply {
            server = "198.51.100.11"
            serverPort = 1080
            version = 4
        }
        fun rules(section: JSONObject): List<JSONObject> {
            val rules = section.getJSONArray("rules")
            return (0 until rules.length()).map { rules.getJSONObject(it) }
        }
        fun matchesTestDomain(rule: JSONObject): Boolean =
            rule.optJSONArray("domain_suffix")?.let { suffixes ->
                (0 until suffixes.length()).any { suffixes.getString(it) == "google.com" }
            } == true

        for ((proxy, tcpOnly) in listOf(vless to false, socks4 to true)) {
            val profile = RouteProfile.defaultProfile()
            assertTrue(profile.appendSimpleAddressRule("suffix:google.com", OutboundIds.DIRECT))
            val result = ConfigGenerator(
                profiles = ProfileProvider { id -> if (id == 1L) proxy else null },
                settings = GeneratorSettings(vpnMode = true, ipv6Enabled = true, lxFastFail = true),
                buildContext = BuildContext.DEFAULT,
                routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
            ).build(1L)
            assertTrue("Config build: ${result.error}", result.ok)
            val config = JSONObject(result.coreConfig)
            val route = config.getJSONObject("route")
            assertEquals("proxy", route.getString("final"))
            val routeRules = rules(route)
            val directIndex = routeRules.indexOfFirst(::matchesTestDomain)
            assertTrue(directIndex >= 0)
            val direct = routeRules[directIndex]
            assertEquals("direct", direct.getString("outbound"))
            assertFalse(direct.has("network"))
            assertFalse(direct.has("protocol"))
            val rejects = routeRules.withIndex().filter { it.value.optString("action") == "reject" &&
                it.value.optString("protocol") == "quic" }
            if (tcpOnly) {
                assertEquals(1, rejects.size)
                assertTrue(rejects.single().index > directIndex)
            } else {
                assertTrue(rejects.isEmpty())
            }
            val dnsRules = rules(config.getJSONObject("dns"))
            val directDns = dnsRules.first(::matchesTestDomain)
            assertEquals("dns-direct", directDns.getString("server"))
            assertTrue(dnsRules.indexOf(directDns) < dnsRules.indexOfFirst { it.optString("server") == "dns-remote" })
            assertNoLookahead(config)
        }
    }

    @Test
    fun dnsRoutesFollowProfileOrderAcrossDirectProxyAndNetworkConditions() {
        val profile = RouteProfile.defaultProfile()
        assertTrue(profile.appendSimpleAddressRule("domain:proxy.example.com", OutboundIds.PROXY))
        assertTrue(profile.appendSimpleAddressRule("suffix:example.com", OutboundIds.DIRECT))
        profile.rules.add(RouteRule().apply {
            domain.add("metered.example.com")
            outbound_id = OutboundIds.PROXY
            network_is_expensive = true
        })

        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(vpnMode = true, dnsFinalOut = "remote"),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
        ).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        val rules = JSONObject(result.coreConfig).getJSONObject("dns").getJSONArray("rules")
        val explicit = (0 until rules.length()).map { rules.getJSONObject(it) }
            .filter {
                it.optString("action") == "route" &&
                    (it.optJSONArray("domain")?.length() ?: 0) + (it.optJSONArray("domain_suffix")?.length() ?: 0) > 0
            }
        assertEquals(
            listOf("dns-remote", "dns-direct", "dns-remote"),
            explicit.map { it.getString("server") },
        )
        assertEquals("proxy.example.com", explicit[0].getJSONArray("domain").getString(0))
        assertEquals("example.com", explicit[1].getJSONArray("domain_suffix").getString(0))
        assertTrue(explicit[2].getBoolean("network_is_expensive"))
    }

    @Test
    fun dnsRoutingDoesNotBroadenRulesWithTrafficOnlyConditions() {
        val profile = RouteProfile.defaultProfile()
        val scopedRules: Map<String, RouteRule.() -> Unit> = mapOf(
            "port.example.com" to { port.add("443") },
            "protocol.example.com" to { protocol = "quic" },
            "family.example.com" to { ip_version = "6" },
            "source.example.com" to { source_ip_cidr.add("192.0.2.0/24") },
        )
        for ((host, condition) in scopedRules) {
            profile.rules.add(RouteRule().apply {
                domain.add(host)
                outbound_id = OutboundIds.DIRECT
                condition()
            })
        }
        profile.rules.add(RouteRule().apply {
            domain.add("wifi.example.com")
            network_type.add("wifi")
            outbound_id = OutboundIds.DIRECT
        })
        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(vpnMode = true, dnsFinalOut = "remote"),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
        ).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        val config = JSONObject(result.coreConfig)
        fun domainRules(section: String): List<JSONObject> {
            val rules = config.getJSONObject(section).getJSONArray("rules")
            return (0 until rules.length()).map { rules.getJSONObject(it) }
                .filter { (it.optJSONArray("domain")?.length() ?: 0) > 0 }
        }

        val trafficHosts = domainRules("route").map { it.getJSONArray("domain").getString(0) }
        assertTrue(trafficHosts.containsAll(scopedRules.keys))
        val dns = domainRules("dns").single()
        assertEquals("wifi.example.com", dns.getJSONArray("domain").getString(0))
        assertEquals("wifi", dns.getJSONArray("network_type").getString(0))
        assertEquals("dns-direct", dns.getString("server"))
    }

    @Test
    fun tunExcludesOnlyUnconditionalDirectDestinationRanges() {
        val profile = RouteProfile.defaultProfile()
        assertTrue(profile.appendSimpleAddressRule("ip:203.0.113.0/24", OutboundIds.DIRECT))
        profile.rules.add(RouteRule().apply {
            ip_cidr.add("198.51.100.0/24")
            port.add("443")
            outbound_id = OutboundIds.DIRECT
        })
        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(vpnMode = true, enableTunRouting = true, killSwitch = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
        ).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        val config = JSONObject(result.coreConfig)
        val inbounds = config.getJSONArray("inbounds")
        val tun = (0 until inbounds.length()).map { inbounds.getJSONObject(it) }
            .first { it.optString("type") == "tun" }
        val excluded = tun.getJSONArray("route_exclude_address")
        val ranges = (0 until excluded.length()).map { excluded.getString(it) }
        assertTrue(ranges.contains("203.0.113.0/24"))
        assertFalse(ranges.contains("198.51.100.0/24"))
    }

    @Test
    fun tunExclusionsRespectEarlierProxyAndRejectRules() {
        val profile = RouteProfile.defaultProfile()
        fun add(outbound: Long, vararg ranges: String) {
            profile.rules.add(RouteRule().apply {
                outbound_id = outbound
                ip_cidr.addAll(ranges)
            })
        }
        add(OutboundIds.PROXY, "198.51.100.0/25", "2001:db8:1::/65")
        add(OutboundIds.BLOCK, "203.0.113.0/25")
        add(OutboundIds.DIRECT, "198.51.100.0/24", "203.0.113.0/24", "2001:db8:1::/64", "192.0.2.0/24")
        add(OutboundIds.PROXY, "192.0.2.0/24")
        profile.rules.add(RouteRule().apply {
            outbound_id = OutboundIds.BLOCK
            domain_suffix.add("example.org")
        })
        add(OutboundIds.DIRECT, "198.18.1.0/24")

        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(vpnMode = true, ipv6Enabled = true, enableTunRouting = true, killSwitch = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
        ).build(1L)
        assertTrue("Config build: ${result.error}", result.ok)
        val inbounds = JSONObject(result.coreConfig).getJSONArray("inbounds")
        val tun = (0 until inbounds.length()).map { inbounds.getJSONObject(it) }
            .first { it.optString("type") == "tun" }
        val excluded = tun.getJSONArray("route_exclude_address")
        val ranges = (0 until excluded.length()).map { excluded.getString(it) }
        assertTrue(ranges.containsAll(listOf("198.51.100.128/25", "203.0.113.128/25", "2001:db8:1:0:8000::/65", "192.0.2.0/24")))
        assertFalse(ranges.any { it in setOf("198.51.100.0/24", "203.0.113.0/24", "2001:db8:1::/64", "198.18.1.0/24") })
    }

    @Test
    fun lanBypassKeepsInvertedIpMatchesInsideTun() {
        val profile = RouteProfile.defaultProfile()
        profile.rules.add(RouteRule().apply {
            ip_cidr.addAll(listOf("192.168.1.0/25", "fd12:3456::/65"))
            invert = true
            outbound_id = OutboundIds.BLOCK
        })
        fun exclusions(): List<String> {
            val result = ConfigGenerator(
                profiles = testProfiles(),
                settings = GeneratorSettings(
                    vpnMode = true, ipv6Enabled = true, bypassLan = true,
                    privateRanges = listOf("192.168.1.0/24", "10.0.0.0/8", "fd12:3456::/64"),
                ),
                buildContext = BuildContext.DEFAULT,
                routing = RoutingInput(profile, RoutingInput.DEFAULT.catalog),
            ).build(1L)
            assertTrue("Config build: ${result.error}", result.ok)
            val inbounds = JSONObject(result.coreConfig).getJSONArray("inbounds")
            val tun = (0 until inbounds.length()).map { inbounds.getJSONObject(it) }
                .first { it.optString("type") == "tun" }
            val ranges = tun.getJSONArray("route_exclude_address")
            return (0 until ranges.length()).map { ranges.getString(it) }
        }

        val ranges = exclusions()
        assertTrue(ranges.containsAll(listOf("192.168.1.0/25", "fd12:3456::/65")))
        assertFalse(ranges.any { it in setOf("192.168.1.0/24", "10.0.0.0/8", "fd12:3456::/64") })

        profile.rules.last().port.add("443")
        assertFalse(exclusions().any { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("fd12:") })
    }

    @Test
    fun fastFailOmittedWithoutIpv6() {
        val core = fastFailConfig(GeneratorSettings(lxFastFail = true, vpnMode = true, ipv6Enabled = false))
        assertFalse(core.optJSONObject("lx")?.has("fast_fail") == true)
        assertNoLookahead(core)
    }

    @Test
    fun fastFailOmittedOutsideVpn() {
        val core = fastFailConfig(GeneratorSettings(lxFastFail = true, vpnMode = false, ipv6Enabled = true))
        assertFalse(core.optJSONObject("lx")?.has("fast_fail") == true)
        assertNoLookahead(core)
    }

    @Test
    fun fastFailPreservesCustomDisabled() {
        val core = fastFailConfig(GeneratorSettings(lxFastFail = true, vpnMode = true, ipv6Enabled = true,
            lxCustomJson = """{"fast_fail":false}"""))
        assertFalse(core.getJSONObject("lx").getBoolean("fast_fail"))
        assertNoLookahead(core)
    }

    @Test
    fun fastFailPreservesCustomEnabled() {
        val core = fastFailConfig(GeneratorSettings(lxFastFail = true, vpnMode = true, ipv6Enabled = true,
            lxCustomJson = """{"fast_fail":true}"""))
        assertTrue(core.getJSONObject("lx").getBoolean("fast_fail"))
        assertNoLookahead(core)
    }

    private fun testProfiles(): ProfileProvider {
        val socks = Socks().apply {
            name = "test-socks"
            server = "198.51.100.10"
            serverPort = 1080
        }
        return ProfileProvider { id -> if (id == 1L) socks else null }
    }

    private fun locateSingBoxSchema(): File {
        val candidates = listOf(
            File("app/src/main/assets/schema/sing-box.json"),
            File("src/main/assets/schema/sing-box.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("sing-box.json schema not found from cwd=${File(".").absolutePath}")
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).map { getString(it) }

    private fun resolveSchemaDef(defs: JSONObject, schemaNode: JSONObject): JSONObject {
        val ref = schemaNode.optString("\$ref")
        if (ref.startsWith("#/\$defs/")) {
            return defs.getJSONObject(ref.removePrefix("#/\$defs/"))
        }
        return schemaNode
    }

    private fun assertObjectMatchesSchema(
        defs: JSONObject,
        schemaNode: JSONObject,
        actual: JSONObject,
        path: String,
    ) {
        val resolved = resolveSchemaDef(defs, schemaNode)
        val properties = resolved.optJSONObject("properties")
            ?: error("Schema node at $path has no properties")
        val keys = actual.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            assertTrue("Unexpected key '$key' at $path not in sing-box.json schema", properties.has(key))
            val childValue = actual.get(key)
            if (childValue is JSONObject) {
                val childSchema = resolveSchemaDef(defs, properties.getJSONObject(key))
                if (childSchema.has("properties")) {
                    assertObjectMatchesSchema(defs, childSchema, childValue, "$path.$key")
                }
            }
        }
    }

    @Test
    fun defaultsOmitLxAndTransparentInbounds() {
        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)

        assertTrue("Expected config build success, got: ${result.error}", result.ok)
        val core = JSONObject(result.coreConfig)
        assertFalse("Default config must not emit top-level lx", core.has("lx"))

        val inbounds = core.getJSONArray("inbounds")
        val tags = (0 until inbounds.length()).map { inbounds.getJSONObject(it).optString("tag") }
        assertFalse(tags.contains("tproxy-in"))
        assertFalse(tags.contains("redirect-in"))
    }

    @Test
    fun transparentInboundsEmitAndWireIntoRouteRules() {
        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(
                tproxyInboundEnabled = true,
                tproxyInboundPort = 12345,
                tproxyInboundNetwork = "udp",
                redirectInboundEnabled = true,
                redirectInboundPort = 12346,
                resolveDomainStrategy = "ipv4_only",
                ipv6Enabled = false,
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)

        assertTrue("Expected config build success, got: ${result.error}", result.ok)
        val core = JSONObject(result.coreConfig)
        val inbounds = core.getJSONArray("inbounds")
        val byTag = (0 until inbounds.length())
            .map { inbounds.getJSONObject(it) }
            .associateBy { it.optString("tag") }

        val tproxy = byTag["tproxy-in"]
        assertNotNull("Expected tproxy-in inbound", tproxy)
        assertEquals("tproxy", tproxy!!.getString("type"))
        assertEquals("127.0.0.1", tproxy.getString("listen"))
        assertEquals(12345, tproxy.getInt("listen_port"))
        assertEquals("udp", tproxy.getString("network"))

        val redirect = byTag["redirect-in"]
        assertNotNull("Expected redirect-in inbound", redirect)
        assertEquals("redirect", redirect!!.getString("type"))
        assertEquals("127.0.0.1", redirect.getString("listen"))
        assertEquals(12346, redirect.getInt("listen_port"))

        val rules = core.getJSONObject("route").getJSONArray("rules")
        val ruleList = (0 until rules.length()).map { rules.getJSONObject(it) }

        val resolveRule = ruleList.firstOrNull { it.optString("action") == "resolve" }
        assertNotNull("Expected route resolve rule", resolveRule)
        val resolveInbounds = resolveRule!!.getJSONArray("inbound").toStringList()
        assertTrue(resolveInbounds.contains("tproxy-in"))
        assertTrue(resolveInbounds.contains("redirect-in"))

        val dnsRules = core.getJSONObject("dns").getJSONArray("rules")
        val dnsRuleList = (0 until dnsRules.length()).map { dnsRules.getJSONObject(it) }
        val familyGuardRules = dnsRuleList.filter {
            it.optString("action") == "predefined" &&
                it.optJSONArray("inbound")?.toStringList()?.containsAll(listOf("tproxy-in", "redirect-in")) == true
        }
        assertTrue(
            "Expected appFamilyGuard DNS rule targeting tproxy-in and redirect-in",
            familyGuardRules.isNotEmpty(),
        )
    }

    @Test
    fun lxOptionsMatchSingBoxSchemaAndPreserveCustomMerge() {
        val result = ConfigGenerator(
            profiles = testProfiles(),
            settings = GeneratorSettings(
                lxWgIdleSuspend = "30s",
                lxWgIdleTeardown = "2m",
                lxWgLazyBuild = true,
                lxWgConnectedSocket = true,
                lxMasqueIdleTimeout = "45s",
                lxTrustTunnelIdleTimeout = "1m",
                lxSniffGuardTlsMethod = "record_fragment",
                lxCustomJson = """{"detour":{"ttl":"5m"}}""",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)

        assertTrue("Expected config build success, got: ${result.error}", result.ok)
        val core = JSONObject(result.coreConfig)
        assertTrue("Expected top-level lx object", core.has("lx"))
        val lx = core.getJSONObject("lx")

        val wg = lx.getJSONObject("wg")
        assertTrue(wg.getBoolean("connected_socket"))
        val idle = wg.getJSONObject("idle")
        assertEquals("30s", idle.getString("suspend"))
        assertEquals("2m", idle.getString("teardown"))
        assertTrue(idle.getBoolean("lazy_build"))

        assertEquals("45s", lx.getJSONObject("masque").getString("idle_timeout"))
        assertEquals("1m", lx.getJSONObject("trusttunnel").getString("idle_timeout"))
        assertEquals(
            "record_fragment",
            lx.getJSONObject("sniff_guard").getJSONObject("tls").getString("method"),
        )
        assertEquals("5m", lx.getJSONObject("detour").getString("ttl"))

        val schemaRoot = JSONObject(locateSingBoxSchema().readText())
        val defs = schemaRoot.getJSONObject("\$defs")
        val lxSchema = defs.getJSONObject("LXOptions")
        assertObjectMatchesSchema(defs, lxSchema, lx, "lx")
    }
}
