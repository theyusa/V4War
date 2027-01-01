package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.BuildState
import io.nekohasekai.sagernet.outbound.config.ChainBuilder
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.PortLease
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.group.SubscriptionRefresh
import io.nekohasekai.sagernet.outbound.types.Hysteria2
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for Phase 1 critical security, crash, and privacy fixes:
 * - Cyclic AutoSelector guard in [ChainBuilder.proxyPathUsesXray]
 * - sing-box unsupported `certificate_sha256` security downgrade and unpinned `insecure` refusal
 * - Deleted chain hop rejection in [ConfigGenerator]
 * - Non-leaking TCP/DoH DNS upgrades in [DnsServers.upgradeUdpDnsToDoH] and [ConfigGenerator]
 */
class Phase1CriticalFixesTest {

    @Test
    fun shadowTlsSubscriptionPairsArePreservedInTestAndRuntime() {
        val document = """{"outbounds":[
            {"type":"shadowsocks","tag":"ShadowTLS node","method":"aes-128-gcm","password":"secret","detour":"outer"},
            {"type":"shadowtls","tag":"outer","server":"example.org","server_port":443,"version":3,
             "password":"layer-secret","tls":{"enabled":true,"server_name":"example.net","utls":{"enabled":true,"fingerprint":"chrome"}}}
        ]}"""
        val paired = ProfileImport.parse(document).outbounds
        assertEquals(1, paired.size)
        val link = "ss://YWVzLTEyOC1nY206c2VjcmV0@example.org:443/?uot=true&hiddify=1#ShadowTLS%20node"
        val ss = ProfileImport.parse(link).outbounds.single() as Shadowsocks
        assertTrue(ss.needsShadowTls)
        SubscriptionRefresh.attachShadowTls(listOf(ss), paired + paired)
        assertTrue(ss.needsShadowTls)
        SubscriptionRefresh.attachShadowTls(listOf(ss), paired)
        assertFalse(ss.needsShadowTls)
        val stored = Shadowsocks()
        assertTrue(stored.parseFromJson(ss.exportToJson()))
        assertFalse(stored.isXray(BuildContext(defaultCore = "xray")))
        val gen = makeGenerator(ProfileProvider { stored })
        val test = gen.buildTest(listOf(io.nekohasekai.sagernet.outbound.config.TestCandidate(1L)))
        for (result in listOf(gen.build(1L), test)) {
            assertTrue(result.error, result.ok)
            val rows = JsonInput.parseObject(result.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
            val outer = rows.single { it.string("type") == "shadowtls" }
            assertEquals(outer.string("tag"), rows.single { it.string("type") == "shadowsocks" }.string("detour"))
            assertEquals("example.net", outer.obj("tls").string("server_name"))
            assertEquals("layer-secret", outer.string("password"))
            assertFalse(outer.obj("tls").contains("utls"))
            assertFalse(outer.obj("tls").bool("insecure"))
            assertTrue(outer.obj("tls").bool("enabled"))
            assertEquals("chrome", stored.shadowTls?.tls?.utls?.fingerPrint)
        }
    }

    @Test
    fun shadowTlsPluginDoesNotBuildAsPlainShadowsocks() {
        val node = io.nekohasekai.sagernet.outbound.types.Shadowsocks()
        node.plugin = "shadow-tls"
        assertFalse(node.buildChecked(BuildContext.DEFAULT).ok)
        assertFalse(node.parseFromClash(JsonInput.parseObject("""{"type":"ss","plugin":"shadow-tls"}""")))
    }

    @Test
    fun pinSelectionPreservesVerificationAndExplicitChoice() {
        val ctx = BuildContext.DEFAULT
        val pin = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        for (type in listOf("ws", "grpc", "xhttp", "httpupgrade")) {
            val node = Trojan().apply {
                server = "example.com"
                serverPort = 443
                password = "test"
                transport.type = type
                tls.enabled = true
                tls.insecure = true
                tls.certificate_sha256.add(pin)
            }
            assertTrue(node.isXray(ctx))
            val built = node.buildXray(ctx)
            assertTrue(built.error, built.ok)
            assertEquals("00".repeat(32), built.json.obj("streamSettings").obj("tlsSettings").string("pinnedPeerCertSha256"))
            node.coreType = "sing-box"
            assertFalse(node.buildChecked(ctx).ok)
            node.coreType = "auto"
            node.tls.certificate_sha256.add("invalid")
            assertFalse(node.buildXray(ctx).ok)
            node.tls.certificate_sha256.clear()
            node.tls.certificate_public_key_sha256.add(pin)
            assertFalse(node.isXray(BuildContext(defaultCore = "xray")))
            assertFalse(node.buildXray(ctx).ok)
        }
    }

    @Test
    fun pinnedVlessProbeBuildsXraySidecar() {
        val node = Vless().apply {
            server = "test.example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            transport.type = "ws"
            tls.enabled = true
            tls.insecure = true
            tls.certificate_sha256.add("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        }
        val result = makeGenerator(ProfileProvider { node }).buildTest(
            listOf(io.nekohasekai.sagernet.outbound.config.TestCandidate(1L))
        )
        assertTrue(result.error, result.ok)
        assertTrue(result.skipped.toString(), result.needXray)
        assertTrue(result.xrayConfig.orEmpty().contains("pinnedPeerCertSha256"))
    }

    @Test
    fun byeDpiUsesSameProviderBackupOnlyForKnownUdp() {
        val provider = ProfileProvider { io.nekohasekai.sagernet.outbound.types.ByeDpi() }
        for (address in listOf("8.8.8.8", "10.0.0.53", "8.8.8.8:5353", "https://8.8.8.8/dns-query")) {
            val result = makeGenerator(provider, GeneratorSettings(vpnMode = false, directDns = address)).build(1L)
            assertTrue(result.error, result.ok)
            val root = JsonInput.parseObject(result.coreConfig)
            val servers = root.obj("dns").array("servers").filterIsInstance<JsonObject>()
            val backup = servers.find { it.string("tag") == "dns-byedpi-https" }
            val byeDpi = root.array("outbounds").filterIsInstance<JsonObject>().first { it.string("type") == "byedpi" }
            assertFalse(byeDpi.contains("domain_strategy"))
            assertEquals("prefer_ipv4", byeDpi.obj("domain_resolver").string("strategy"))
            if (address == "8.8.8.8") {
                assertEquals("https", backup?.string("type"))
                assertEquals(address, backup?.string("server"))
                val exit = root.array("outbounds").filterIsInstance<JsonObject>().first { it.string("type") == "byedpi" }
                assertEquals("dns-byedpi", exit.obj("domain_resolver").string("server"))
            } else assertTrue(backup == null)
        }
    }

    @Test
    fun testBoxAddsBackupAfterChainsAreBuilt() {
        val node = io.nekohasekai.sagernet.outbound.types.ByeDpi()
        val result = makeGenerator(ProfileProvider { node }, GeneratorSettings(vpnMode = false, directDns = "8.8.8.8"))
            .buildTest(listOf(io.nekohasekai.sagernet.outbound.config.TestCandidate(1L)))
        assertTrue(result.error, result.ok)
        assertTrue(result.skipped.toString(), result.coreConfig.contains("dns-byedpi-https"))
    }

    @Test
    fun subscriptionTimestampIsSkipped() {
        val node = Trojan().apply {
            name = "account \u23F3"
            server = "04.19--2026.12.21.time"
            serverPort = 443
            password = "test"
        }
        val result = makeGenerator(ProfileProvider { node }).buildTest(
            listOf(io.nekohasekai.sagernet.outbound.config.TestCandidate(1L))
        )
        assertEquals("Skipping subscription timestamp", result.skipped[1L])
    }

    private fun makeGenerator(
        provider: ProfileProvider,
        settings: GeneratorSettings = GeneratorSettings(vpnMode = false),
    ): ConfigGenerator = ConfigGenerator(
        profiles = provider,
        settings = settings,
        buildContext = BuildContext.DEFAULT,
        routing = RoutingInput(
            profile = RouteProfile.defaultProfile(),
            catalog = RuleSetCatalog(emptyList()),
            selectors = SelectorStore.NONE,
        ),
        clock = { 1010L },
    )

    @Test
    fun proxyPathUsesXrayHandlesSelfAndCyclicAutoSelectorWithoutStackOverflow() {
        val selectorA = AutoSelector().apply { name = "SelectorA" }
        val selectorB = AutoSelector().apply { name = "SelectorB" }
        val trojan = Trojan().apply {
            name = "SingTrojan"
            server = "trojan.example.com"
            serverPort = 443
            password = "secret"
            tls.enabled = true
        }
        val xrayVless = Vless().apply {
            name = "XrayVless"
            server = "vless.example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.XRAY.value
            tls.enabled = true
        }
        val profiles = mapOf<Long, Outbound>(
            1L to selectorA,
            2L to selectorB,
            3L to trojan,
            4L to xrayVless,
        )
        val lease = PortLease()
        try {
            val builder = ChainBuilder(
                profiles = ProfileProvider { id -> profiles[id] },
                ctx = BuildContext.DEFAULT,
                state = BuildState(forTest = false, ports = lease),
            )
            // Self-cycle and mutual cycle with no Xray hop must terminate cleanly and return false.
            assertFalse(builder.proxyPathUsesXray(selectorA, selectorBuild = listOf(1L, 2L, 3L)))
            // Cycle that also includes an Xray hop must still detect Xray without recursing infinitely.
            assertTrue(builder.proxyPathUsesXray(selectorA, selectorBuild = listOf(1L, 2L, 4L)))
        } finally {
            lease.close()
        }
    }

    @Test
    fun singBoxFullCertPinDowngradesSecurityAndRefusesUnpinnedInsecureBuild() {
        val hexPin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val insecurePinned = OutboundFactory.parseLink(
            "hy2://pass123@hy2.example.com:443?sni=hy2.example.com&pinSHA256=$hexPin&insecure=1#InsecurePinned",
        ) as Hysteria2

        assertEquals(SecurityLevel.Weak, insecurePinned.security().level)
        assertEquals("Insecure TLS", insecurePinned.security().label)

        // buildChecked must refuse to silently emit unpinned insecure TLS.
        val checked = insecurePinned.buildChecked(BuildContext.DEFAULT)
        assertFalse("buildChecked must fail when certificate_sha256 is stripped with insecure=true", checked.ok)
        assertTrue(checked.error.contains("certificate_sha256"))

        // Even direct build() must not emit insecure: true alongside stripped certificate_sha256.
        val directBuilt = insecurePinned.build(BuildContext.DEFAULT)
        assertFalse(directBuilt.json.obj("tls").bool("insecure"))
        assertFalse(directBuilt.json.obj("tls").contains("certificate_sha256"))

        // Without insecure=1, sing-box still builds (CA-verified) but warns as Weak because the pin is inactive.
        val caVerifiedPinned = OutboundFactory.parseLink(
            "hy2://pass123@hy2.example.com:443?sni=hy2.example.com&pinSHA256=$hexPin#CaPinned",
        ) as Hysteria2
        assertEquals(SecurityLevel.Weak, caVerifiedPinned.security().level)
        assertTrue(caVerifiedPinned.buildChecked(BuildContext.DEFAULT).ok)

        // Adding supported SPKI pin restores Secure level and allows buildChecked even with insecure=true.
        insecurePinned.tls.certificate_public_key_sha256 = arrayListOf("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        assertEquals(SecurityLevel.Secure, insecurePinned.security().level)
        assertTrue(insecurePinned.buildChecked(BuildContext.DEFAULT).ok)
    }

    @Test
    fun deletedChainHopReturnsMissingHopErrorInsteadOfBypassing() {
        val exitHop = Trojan().apply {
            name = "ExitNode"
            server = "exit.example.com"
            serverPort = 443
            password = "secret"
            tls.enabled = true
        }
        val chain = Chain().apply {
            name = "TwoHopChain"
            // 99L is a deleted entry/front proxy; 2L is the surviving exit proxy.
            list = arrayListOf(99L, 2L)
        }
        val profiles = mapOf<Long, Outbound>(
            1L to chain,
            2L to exitHop,
        )
        val generated = makeGenerator(ProfileProvider { id -> profiles[id] }).build(1L)
        assertFalse("Chain with a deleted hop must fail instead of bypassing it", generated.ok)
        val err = generated.error.orEmpty()
        assertTrue(
            "Expected missing hop error mentioning profile id 99, got: $err",
            err.contains("99") && err.contains("TwoHopChain"),
        )
    }

    @Test
    fun upgradeUdpDnsToDoHPreservesQuicH3PortPathAndAvoidsGoogleLeakForUnknownIps() {
        assertEquals(
            "https://dns.example.com:8853/dns-query",
            DnsServers.upgradeUdpDnsToDoH("dns.example.com", port = 8853, path = "", scheme = "quic"),
        )
        assertEquals(
            "https://dns.example.com:8443/custom-dns",
            DnsServers.upgradeUdpDnsToDoH("dns.example.com", port = 8443, path = "/custom-dns", scheme = "h3"),
        )
        assertEquals(
            "tcp://10.0.0.53",
            DnsServers.upgradeUdpDnsToDoH("10.0.0.53", port = 0, path = "", scheme = "udp"),
        )
        assertEquals(
            "tcp://10.0.0.53:5353",
            DnsServers.upgradeUdpDnsToDoH("10.0.0.53", port = 5353, path = "", scheme = "udp"),
        )
        assertEquals(
            "tcp://[fd00::53]:5353",
            DnsServers.upgradeUdpDnsToDoH("fd00::53", port = 5353, path = "", scheme = "udp"),
        )
        assertEquals(
            "https://1.1.1.1/dns-query",
            DnsServers.upgradeUdpDnsToDoH("1.1.1.1"),
        )
    }

    @Test
    fun configGeneratorUpgradesPrivateUdpAndCustomH3RemoteDnsWithoutGoogleRedirect() {
        val xrayVless = Vless().apply {
            name = "XrayNode"
            server = "vless.example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            coreType = CoreType.XRAY.value
            tls.enabled = true
        }
        val provider = ProfileProvider { id -> if (id == 1L) xrayVless else null }

        // Private UDP DNS on custom port -> tcp://10.0.0.53:5353
        val udpGen = makeGenerator(
            provider,
            GeneratorSettings(vpnMode = false, remoteDns = "udp://10.0.0.53:5353"),
        ).build(1L)
        assertTrue(udpGen.error, udpGen.ok)
        val udpRemote = JsonInput.parseObject(udpGen.coreConfig)
            .obj("dns").array("servers")
            .mapNotNull { it as? JsonObject }
            .first { it.string("tag") == "dns-remote" }
        assertEquals("tcp", udpRemote.string("type"))
        assertEquals("10.0.0.53", udpRemote.string("server"))
        assertEquals(5353, udpRemote.int("server_port"))

        // Custom H3 DNS with port and path -> https://dns.example.com:8443/custom-dns
        val h3Gen = makeGenerator(
            provider,
            GeneratorSettings(vpnMode = false, remoteDns = "h3://dns.example.com:8443/custom-dns"),
        ).build(1L)
        assertTrue(h3Gen.error, h3Gen.ok)
        val h3Remote = JsonInput.parseObject(h3Gen.coreConfig)
            .obj("dns").array("servers")
            .mapNotNull { it as? JsonObject }
            .first { it.string("tag") == "dns-remote" }
        assertEquals("https", h3Remote.string("type"))
        assertEquals("dns.example.com", h3Remote.string("server"))
        assertEquals(8443, h3Remote.int("server_port"))
        assertEquals("/custom-dns", h3Remote.string("path"))
    }

    @Test
    fun rootCaptureRequiresExplicitModeAndRedirectRequiresVpn() {
        val node = Trojan().apply {
            name = "test"
            server = "tun.example.com"
            serverPort = 443
            password = "secret"
            tls.enabled = true
        }
        val provider = ProfileProvider { id -> if (id == 1L) node else null }
        fun inbound(settings: GeneratorSettings): JsonObject {
            val result = makeGenerator(provider, settings).build(1L)
            assertTrue(result.error, result.ok)
            return JsonInput.parseObject(result.coreConfig).array("inbounds")
                .filterIsInstance<JsonObject>().single { it.string("type") in listOf("tun", "root_tproxy") }
        }
        val vpn = GeneratorSettings(vpnMode = true)
        assertFalse(inbound(vpn).contains("auto_redirect"))
        assertTrue(inbound(GeneratorSettings(vpnMode = true, rootVpnRedirect = true)).bool("auto_redirect"))
        for (stack in listOf("", "gvisor", "mixed", "system")) {
            val base = vpn.copy(tunStack = stack, tunMtu = 1380)
            val root = base.copy(rootMode = true, rootVpnRedirect = true)
            for (mode in listOf(base, base.copy(rootVpnRedirect = true), root)) {
                val tun = inbound(mode)
                assertEquals("tun", tun.string("type"))
                assertEquals(1380, tun.int("mtu"))
                assertEquals(mode.vpnRedirect, tun.bool("auto_redirect"))
                if (stack.isEmpty()) assertFalse(tun.contains("stack"))
                else assertEquals(stack, tun.string("stack"))
            }
            val hidden = inbound(root.copy(rootHideInterface = true))
            assertFalse(hidden.contains("auto_redirect"))
            assertEquals("gvisor", hidden.string("stack"))
            val tproxy = inbound(root.copy(rootHideInterface = true, rootTproxy = true))
            assertEquals("root_tproxy", tproxy.string("type"))
            assertFalse(tproxy.contains("stack"))
            assertFalse(tproxy.contains("auto_redirect"))
            assertTrue(tproxy.int("listen_port") > 0)
        }
    }

    @Test
    fun configGeneratorEmitsExactlyOnePerAppPackageList() {
        val trojan = Trojan().apply {
            name = "TunNode"
            server = "tun.example.com"
            serverPort = 443
            password = "secret"
            tls.enabled = true
        }
        val provider = ProfileProvider { id -> if (id == 1L) trojan else null }

        fun tunInbound(settings: GeneratorSettings): JsonObject {
            val generated = makeGenerator(provider, settings).build(1L)
            assertTrue("VPN config generation failed: ${generated.error}", generated.ok)
            return JsonInput.parseObject(generated.coreConfig)
                .array("inbounds")
                .mapNotNull { it as? JsonObject }
                .first { it.string("tag") == "tun-in" }
        }

        val include = tunInbound(
            GeneratorSettings(
                vpnMode = true,
                perAppEnabled = true,
                perAppBypass = false,
                perAppPackages = listOf(" com.example.browser "),
            )
        )
        assertTrue(include.contains("include_package"))
        assertFalse(include.contains("exclude_package"))
        assertEquals(listOf("com.example.browser"), include.array("include_package").strings())

        val exclude = tunInbound(
            GeneratorSettings(
                vpnMode = true,
                perAppEnabled = true,
                perAppBypass = true,
                perAppPackages = listOf("com.example.browser"),
            )
        )
        assertTrue(exclude.contains("exclude_package"))
        assertFalse(exclude.contains("include_package"))
        assertEquals(listOf("com.example.browser"), exclude.array("exclude_package").strings())

        val emptySelection = GeneratorSettings(vpnMode = true, perAppEnabled = true, perAppBypass = false)
        assertFalse(makeGenerator(provider, emptySelection).build(1L).ok)
        assertFalse(makeGenerator(provider, emptySelection.copy(perAppPackages = listOf(" "))).build(1L).ok)
        assertFalse(tunInbound(emptySelection.copy(perAppBypass = true)).contains("exclude_package"))
    }
}
