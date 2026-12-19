package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.AutoSelectorSkip
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.import.CoreSupport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.OpenConnect
import io.nekohasekai.sagernet.outbound.types.OpenVpn
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Ssh
import io.nekohasekai.sagernet.outbound.types.Tailscale
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.outbound.types.Vmess
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for Phase 3 config, import, and DualCore fixes:
 * - Foreign local path/directory stripping in [Ssh], [Tailscale], [OpenVpn], [OpenConnect], and [Custom]
 * - [CoreSupport] Xray transport alignment (`kcp`, `mkcp`, `xdrive`)
 * - [OutboundFactory.fromJson] DualCore resolution for `protocol`-keyed Xray JSON links
 * - [AutoSelectorPlanner] respecting [BuildContext.defaultCore] for `coreTransitions` and `xrayFullConfigFitsChain`
 */
class Phase3ConfigAndImportTest {

    // -------------------------------------------------------------------------
    // 1. stripForeignState — local file/directory path injection
    // -------------------------------------------------------------------------

    @Test
    fun sshStripForeignStateClearsPrivateKeyPath() {
        val ssh = Ssh().apply {
            server = "203.0.113.10"
            serverPort = 22
            user = "alice"
            private_key_path = "/data/data/tr.theyusa.v4war/files/id_ed25519"
        }
        val issues = mutableListOf<Issue>()
        ssh.stripForeignState(issues)

        assertEquals("", ssh.private_key_path)
        assertEquals("alice", ssh.user)
    }

    @Test
    fun tailscaleStripForeignStateClearsDirectories() {
        val ts = Tailscale().apply {
            hostname = "my-device"
            state_directory = "/etc/tailscale/state"
            taildrop_directory = "/var/tmp/taildrop"
        }
        val issues = mutableListOf<Issue>()
        ts.stripForeignState(issues)

        assertEquals("", ts.state_directory)
        assertEquals("", ts.taildrop_directory)
        assertEquals("my-device", ts.hostname)
    }

    @Test
    fun openVpnStripForeignStateClearsAllPathsEvenWithoutOtp() {
        val ovpn = OpenVpn().apply {
            server = "vpn.example.com"
            serverPort = 1194
            otp_profile_id = -1
            static_key_path = "/etc/openvpn/ta.key"
            tls.certificate_path = "/etc/openvpn/ca.crt"
            tls.client_certificate_path = "/etc/openvpn/client.crt"
            tls.client_key_path = "/etc/openvpn/client.key"
            tls.crl_path = "/etc/openvpn/crl.pem"
            tls.control_wrap.key_path = "/etc/openvpn/tls-crypt.key"
        }
        val issues = mutableListOf<Issue>()
        ovpn.stripForeignState(issues)

        assertEquals("", ovpn.static_key_path)
        assertEquals("", ovpn.tls.certificate_path)
        assertEquals("", ovpn.tls.client_certificate_path)
        assertEquals("", ovpn.tls.client_key_path)
        assertEquals("", ovpn.tls.crl_path)
        assertEquals("", ovpn.tls.control_wrap.key_path)
    }

    @Test
    fun openConnectStripForeignStateClearsTlsTokenAndTnccCertPaths() {
        val oc = OpenConnect().apply {
            server = "vpn.example.com"
            serverPort = 443
            tls.certificate_authority_path = "/etc/oc/ca.pem"
            tls.client_certificate_path = "/etc/oc/client.pem"
            tls.client_key_path = "/etc/oc/client.key"
            tls.mca_certificate_path = "/etc/oc/mca.pem"
            tls.mca_key_path = "/etc/oc/mca.key"
            token.secret_path = "/etc/oc/token.txt"
            tncc.certificates.add(
                OpenConnect.TnccCertificate().apply {
                    certificate_path = "/etc/oc/tncc.pem"
                },
            )
        }
        val issues = mutableListOf<Issue>()
        oc.stripForeignState(issues)

        assertEquals("", oc.tls.certificate_authority_path)
        assertEquals("", oc.tls.client_certificate_path)
        assertEquals("", oc.tls.client_key_path)
        assertEquals("", oc.tls.mca_certificate_path)
        assertEquals("", oc.tls.mca_key_path)
        assertEquals("", oc.token.secret_path)
        assertEquals("", oc.tncc.certificates.first().certificate_path)
    }

    @Test
    fun customStripForeignStateRemovesTailscaleSshAndTlsPaths() {
        val custom = Custom().apply {
            subtype = Custom.CUSTOM_FULL_CONFIG
            config = """
                {
                  "endpoints": [
                    {
                      "type": "tailscale",
                      "tag": "ts-ep",
                      "state_directory": "/data/local/tmp/ts",
                      "taildrop_directory": "/sdcard/Download"
                    }
                  ],
                  "outbounds": [
                    {
                      "type": "ssh",
                      "tag": "ssh-out",
                      "server": "198.51.100.1",
                      "private_key_path": "/etc/passwd"
                    },
                    {
                      "type": "openvpn",
                      "tag": "ovpn-out",
                      "static_key_path": "/tmp/ta.key",
                      "tls": {
                        "certificate_path": "/tmp/ca.crt",
                        "client_key_path": "/tmp/client.key",
                        "control_wrap": {
                          "key_path": "/tmp/wrap.key"
                        }
                      }
                    }
                  ]
                }
            """.trimIndent()
        }
        val issues = mutableListOf<Issue>()
        custom.stripForeignState(issues)

        val parsed = JsonInput.parseObject(custom.config)
        val ts = parsed.array("endpoints")[0] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertFalse(ts.contains("state_directory"))
        assertFalse(ts.contains("taildrop_directory"))

        val ssh = parsed.array("outbounds")[0] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertFalse(ssh.contains("private_key_path"))

        val ovpn = parsed.array("outbounds")[1] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertFalse(ovpn.contains("static_key_path"))
        assertFalse(ovpn.obj("tls").contains("certificate_path"))
        assertFalse(ovpn.obj("tls").contains("client_key_path"))
        assertFalse(ovpn.obj("tls").obj("control_wrap").contains("key_path"))
        assertTrue(issues.isNotEmpty())
    }

    // -------------------------------------------------------------------------
    // 2. CoreSupport Xray transports & OutboundFactory.fromJson
    // -------------------------------------------------------------------------

    @Test
    fun coreSupportAcceptsKcpMkcpAndXdriveOnCustomXrayOutbounds() {
        for (network in listOf("kcp", "mkcp", "xdrive")) {
            val custom = Custom().apply {
                subtype = Custom.CUSTOM_XRAY_OUTBOUND
                config = """
                    {
                      "protocol": "vless",
                      "settings": {"vnext": [{"address": "203.0.113.5", "port": 443, "users": [{"id": "11111111-1111-1111-1111-111111111111"}]}]},
                      "streamSettings": {"network": "$network", "security": "none"}
                    }
                """.trimIndent()
            }
            assertNull("Expected network '$network' to be accepted by CoreSupport", CoreSupport.problem(custom))
        }

        val badReality = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = """
                {
                  "protocol": "vless",
                  "settings": {"vnext": [{"address": "203.0.113.5", "port": 443, "users": [{"id": "11111111-1111-1111-1111-111111111111"}]}]},
                  "streamSettings": {"network": "mkcp", "security": "reality"}
                }
            """.trimIndent()
        }
        assertNotNull("REALITY over mkcp must still be rejected", CoreSupport.problem(badReality))
    }

    @Test
    fun outboundFactoryFromJsonResolvesDualCoreXrayProtocols() {
        val vmess = OutboundFactory.fromJson(
            JsonInput.parseObject("""{"protocol":"vmess","server":"198.51.100.1","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}"""),
        )
        assertTrue(vmess is Vmess)
        assertEquals(CoreType.XRAY.value, vmess!!.coreType)
        assertEquals("198.51.100.1", vmess.server)

        val trojan = OutboundFactory.fromJson(
            JsonInput.parseObject("""{"protocol":"trojan","server":"198.51.100.2","server_port":443,"password":"secret"}"""),
        )
        assertTrue(trojan is Trojan)
        assertEquals(CoreType.XRAY.value, trojan!!.coreType)
        assertEquals("secret", (trojan as Trojan).password)

        val ss = OutboundFactory.fromJson(
            JsonInput.parseObject("""{"protocol":"shadowsocks","server":"198.51.100.3","server_port":8388,"method":"aes-128-gcm","password":"pw"}"""),
        )
        assertTrue(ss is Shadowsocks)
        assertEquals(CoreType.XRAY.value, ss!!.coreType)

        val socks = OutboundFactory.fromJson(
            JsonInput.parseObject("""{"protocol":"socks","server":"198.51.100.4","server_port":1080}"""),
        )
        assertTrue(socks is Socks)
        assertEquals(CoreType.XRAY.value, socks!!.coreType)

        val vless = OutboundFactory.fromJson(
            JsonInput.parseObject("""{"protocol":"vless","server":"198.51.100.5","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}"""),
        )
        assertTrue(vless is Vless)
        assertEquals(CoreType.XRAY.value, vless!!.coreType)
    }

    // -------------------------------------------------------------------------
    // 3. AutoSelectorPlanner — BuildContext(defaultCore = "xray")
    // -------------------------------------------------------------------------

    @Test
    fun autoSelectorPlannerUsesBuildContextForCoreTransitionsAndXrayFullConfig() {
        val landingAuto = Vless().apply {
            name = "LandingAuto"
            server = "198.51.100.10"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.AUTO.value
        }
        val frontAuto = Vless().apply {
            name = "FrontAuto"
            server = "198.51.100.11"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.AUTO.value
        }
        val memberSingBoxOnly = Socks().apply {
            name = "Socks4Only"
            server = "198.51.100.12"
            serverPort = 1080
            version = 4
        }
        val xrayFullMember = Custom().apply {
            name = "XrayFull"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = """{"outbounds":[{"protocol":"freedom","tag":"direct"}]}"""
        }

        // Case A: landing=Xray(auto), member=sing-box(socks4), front=Xray(auto) -> 3 transitions under defaultCore="xray"
        val groupTransitions = SelectorGroup(
            id = 10L,
            name = "DualCorePool",
            landingProxyId = 201L,
            frontProxyId = 202L,
            landingProxy = landingAuto,
            frontProxy = frontAuto,
            members = listOf(SelectorMember(101L, memberSingBoxOnly, latency = 30, latencyAt = 1000L, testCountry = "DE")),
        )
        val selectorA = AutoSelector().apply { gids = mutableListOf(10L) }
        val storeA = SelectorStore { gid -> if (gid == 10L) groupTransitions else null }

        val planDefault = AutoSelectorPlanner(storeA, clock = { 1010L }, buildContext = BuildContext.DEFAULT).plan(1L, selectorA)
        assertTrue("Under sing-box default, all hops are sing-box (0 transitions)", planDefault.ok)
        assertEquals(listOf(101L), planDefault.build)

        val planXray = AutoSelectorPlanner(storeA, clock = { 1010L }, buildContext = BuildContext(defaultCore = "xray")).plan(1L, selectorA)
        assertFalse("Under defaultCore=xray, Xray->sing-box->Xray has 3 transitions and must be skipped", planXray.ok)
        assertTrue(planXray.skipped.any { it.first == AutoSelectorSkip.CoreTransitions && it.second == 1 })

        // Case B: landing=Xray(auto) + XrayFullConfig member -> rejected under defaultCore="xray"
        val groupFull = SelectorGroup(
            id = 20L,
            name = "FullPool",
            landingProxyId = 201L,
            frontProxyId = -1L,
            landingProxy = landingAuto,
            frontProxy = null,
            members = listOf(SelectorMember(102L, xrayFullMember, latency = 25, latencyAt = 1000L, testCountry = "DE")),
        )
        val selectorB = AutoSelector().apply { gids = mutableListOf(20L) }
        val storeB = SelectorStore { gid -> if (gid == 20L) groupFull else null }

        val fullDefault = AutoSelectorPlanner(storeB, clock = { 1010L }, buildContext = BuildContext.DEFAULT).plan(2L, selectorB)
        assertTrue("Under sing-box default, landing is sing-box so Xray full config fits", fullDefault.ok)

        val fullXray = AutoSelectorPlanner(storeB, clock = { 1010L }, buildContext = BuildContext(defaultCore = "xray")).plan(2L, selectorB)
        assertFalse("Under defaultCore=xray, landing is Xray so Xray full config must be skipped", fullXray.ok)
        assertTrue(fullXray.skipped.any { it.first == AutoSelectorSkip.XrayFullChained && it.second == 1 })
    }
}
