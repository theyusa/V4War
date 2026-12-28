package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RouteRuleOriginKind
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.types.OpenVpn
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.outbound.types.Direct
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch2ThroneFixesTest {

    @Test
    fun openVpnAuthUserPassWithoutPasswordRequestsInteractiveLogin() {
        val ovpn = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            auth-user-pass
        """.trimIndent()
        val outbound = OpenVpn()
        assertTrue(outbound.parseOvpnConfig(ovpn, null))
        assertEquals("interact", outbound.auth_retry)
    }

    @Test
    fun openVpnInlinePasswordDoesNotForceInteractiveLogin() {
        val ovpn = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            <auth-user-pass>
            alice
            secret123
            </auth-user-pass>
        """.trimIndent()
        val outbound = OpenVpn()
        assertTrue(outbound.parseOvpnConfig(ovpn, null))
        assertEquals("alice", outbound.username)
        assertEquals("secret123", outbound.password)
        assertNotEquals("interact", outbound.auth_retry)
    }

    @Test
    fun shareLinkDerivesMissingTlsNameFromHostForIpServerAndTrimsHosts() {
        assertEquals("example.com", Hosts.toAceHost("  example.com  "))
        assertEquals("a.example,b.example", Hosts.toAceHost(" a.example , b.example "))

        val vless = Vless()
        assertTrue(
            vless.parseFromLink(
                "vless://11111111-1111-1111-1111-111111111111@203.0.113.10:443?security=tls&type=ws&host=cdn.example.com#test",
            ),
        )
        assertEquals("cdn.example.com", vless.tls.server_name)

        // When a profile keeps server_name empty on an IP server with a WS domain host, export writes sni=<server>.
        val trojan = Trojan().apply {
            server = "203.0.113.10"
            serverPort = 443
            password = "pw"
            tls.enabled = true
            tls.server_name = ""
            transport.type = "ws"
            transport.host = "cdn.example.com"
        }
        val exported = trojan.exportToLink()
        assertTrue("Expected explicit sni=203.0.113.10 in $exported", exported.contains("sni=203.0.113.10"))
    }

    @Test
    fun excludedAppsRuleEmitsWithUnidentifiedAndStrictPrivateDnsGuards() {
        val id = 1L
        val settings = GeneratorSettings(
            vpnMode = true,
            perAppEnabled = true,
            perAppBypass = true,
            perAppPackages = listOf("com.example.excluded"),
            blockExcludedApps = true,
            excludedAppsUnidentified = true,
            strictPrivateDns = true,
            directDns = "localhost",
            remoteDns = "localhost",
        )
        val gen = ConfigGenerator(ProfileProvider { Direct().takeIf { _ -> it == id } }, settings)
        val built = gen.build(id)
        assertTrue(built.ok)
        val ruleIndex = built.routeRuleOrigins.indexOfFirst { it.kind == RouteRuleOriginKind.EXCLUDED_APPS }
        assertTrue("Expected EXCLUDED_APPS rule origin", ruleIndex >= 0)
        val rules = JSONObject(built.coreConfig).getJSONObject("route").getJSONArray("rules")
        val rule = rules.getJSONObject(ruleIndex)
        assertEquals("reject", rule.getString("action"))
        assertEquals("logical", rule.getString("type"))
        val raw = rule.toString()
        assertTrue(raw.contains("package_name_regex"))
        assertTrue(raw.contains("853"))
    }

    @Test
    fun excludedAppsRuleSkippedWhenDisabled() {
        val id = 1L
        val settings = GeneratorSettings(
            vpnMode = true,
            perAppEnabled = true,
            perAppBypass = true,
            perAppPackages = listOf("com.example.excluded"),
            blockExcludedApps = false,
            directDns = "localhost",
            remoteDns = "localhost",
        )
        val gen = ConfigGenerator(ProfileProvider { Direct().takeIf { _ -> it == id } }, settings)
        val built = gen.build(id)
        assertTrue(built.ok)
        assertFalse(built.routeRuleOrigins.any { it.kind == RouteRuleOriginKind.EXCLUDED_APPS })
    }
}
