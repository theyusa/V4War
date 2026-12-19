package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.common.TLS_UNSAFE_FINGERPRINT
import io.nekohasekai.sagernet.outbound.common.XrayHttpUpgrade
import io.nekohasekai.sagernet.outbound.common.XrayStreamSetting
import io.nekohasekai.sagernet.outbound.common.XrayWs
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.types.Http
import io.nekohasekai.sagernet.outbound.types.Hysteria
import io.nekohasekai.sagernet.outbound.types.Hysteria2
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.TrustTunnel
import io.nekohasekai.sagernet.outbound.types.Tuic
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.plugin.PluginCatalogEntry
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.plugin.PluginRemoteRelease
import io.nekohasekai.sagernet.plugin.PluginUpdateChecker
import io.nekohasekai.sagernet.validation.Issue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Regression tests for Phase 5 hardening fixes:
 * - 5.1 URI & credential parsing (`@`, `:`, `%3A`, authority port range for Hysteria/Hysteria2)
 * - 5.2 Protocol validation, immutability, and round-trip fixes (XrayStreamSetting, TrustTunnel, Shadowsocks, Http, WireGuard)
 * - 5.3 Plugin process guard & updater hardening (waitForListener cleanup, manifest size cap, forceRefresh cache TTL, HTTPS URL checks)
 * - 5.4 Remote DNS bootstrap policy (loop-free IP bootstrap vs explicit local)
 */
class Phase5HardeningTest {

    // -------------------------------------------------------------------------
    // 5.1 URI & Credential Parsing
    // -------------------------------------------------------------------------

    @Test
    fun linkParserHandlesAtSignInCredentialsUsingLastIndexOf() {
        val parsed = LinkParser.parse("trojan://user@domain.com:p@ss@example.com:443#Node")
        assertTrue(parsed.isValid)
        assertEquals("example.com", parsed.host)
        assertEquals(443, parsed.port)
        assertEquals("user@domain.com", parsed.userName)
        assertEquals("p@ss", parsed.password)
    }

    @Test
    fun trojanPreservesColonInPassword() {
        val trojan = Trojan()
        assertTrue(trojan.parseFromLink("trojan://my:secret:pass@example.com:443?sni=example.com#T1"))
        assertEquals("my:secret:pass", trojan.password)
        assertEquals("example.com", trojan.server)
        assertEquals(443, trojan.serverPort)
    }

    @Test
    fun tuicAndSocksParsePercentEncodedColonCredentialsViaUserInfoPair() {
        val tuic = Tuic()
        assertTrue(tuic.parseFromLink("tuic://11111111-1111-1111-1111-111111111111%3AmyPass@tuic.example.com:443#TUIC"))
        assertEquals("11111111-1111-1111-1111-111111111111", tuic.uuid)
        assertEquals("myPass", tuic.password)

        val socks = Socks()
        assertTrue(socks.parseFromLink("socks5://alice%3As%40cret@socks.example.com:1080#SOCKS"))
        assertEquals("alice", socks.username)
        assertEquals("s@cret", socks.password)
    }

    @Test
    fun hysteriaAndHysteria2ParseAuthorityPortRangesIntoServerPorts() {
        val hy2 = Hysteria2()
        assertTrue(hy2.parseFromLink("hysteria2://pass@example.com:20000-30000?sni=example.com#HY2"))
        assertEquals("example.com", hy2.server)
        assertEquals("pass", hy2.password)
        assertEquals(listOf("20000:30000"), hy2.server_ports)

        val hy1 = Hysteria()
        assertTrue(hy1.parseFromLink("hysteria://example.com:10000-10500?auth=tok&upmbps=20&downmbps=100#HY1"))
        assertEquals("example.com", hy1.server)
        assertEquals(listOf("10000:10500"), hy1.server_ports)
    }

    // -------------------------------------------------------------------------
    // 5.2 Protocol Validation, Mutation, and Round-Trip
    // -------------------------------------------------------------------------

    @Test
    fun xrayStreamSettingDoesNotOverwriteScMaxBufferedPostsWithConcurrentPosts() {
        val xhttp = XrayStreamSetting().apply { network = "xhttp" }
        val json = JsonInput.parseObject(
            """
            {
              "network": "xhttp",
              "xhttpSettings": {
                "path": "/xhttp",
                "scMaxBufferedPosts": 64,
                "sc_max_concurrent_posts": 12
              }
            }
            """.trimIndent(),
        )
        assertTrue(xhttp.parseFromJson(json))
        assertEquals(64L, xhttp.xhttp.scMaxBufferedPosts)
    }

    @Test
    fun xrayWsAndHttpUpgradePreserveOtherQueryParametersWithEd() {
        val ws1 = XrayWs()
        assertTrue(ws1.parseFromJson(JsonInput.parseObject("""{"path":"/ws?foo=bar&ed=2048"}""")))
        assertEquals("/ws?foo=bar", ws1.path)
        assertEquals(2048, ws1.ed)
        assertEquals("/ws?foo=bar&ed=2048", ws1.exportToJson().string("path"))

        val ws2 = XrayWs()
        assertTrue(ws2.parseFromJson(JsonInput.parseObject("""{"path":"/ws?ed=2048&foo=bar"}""")))
        assertEquals("/ws?foo=bar", ws2.path)
        assertEquals(2048, ws2.ed)
        assertEquals("/ws?foo=bar&ed=2048", ws2.exportToJson().string("path"))

        val hu = XrayHttpUpgrade()
        assertTrue(hu.parseFromJson(JsonInput.parseObject("""{"path":"/up?ed=1024&a=1"}""")))
        assertEquals("/up?a=1", hu.path)
        assertEquals(1024, hu.ed)
        assertEquals("/up?a=1&ed=1024", hu.exportToJson().string("path"))
    }

    @Test
    fun trustTunnelRespectsUnsafeFingerprintAndRejectsInvalidCongestionControl() {
        val tt = TrustTunnel().apply {
            server = "tt.example.com"
            serverPort = 443
            username = "u"
            password = "p"
            quic = false
            tls.enabled = true
            tls.utls.enabled = true
            tls.utls.fingerPrint = TLS_UNSAFE_FINGERPRINT
        }
        val built = tt.build(BuildContext.DEFAULT)
        assertTrue(built.error.isEmpty())
        val tlsObj = built.json.obj("tls")
        assertFalse(
            "TLS_UNSAFE_FINGERPRINT must not be overridden with chrome uTLS",
            tlsObj.contains("utls"),
        )

        val ttBadQuic = TrustTunnel().apply {
            server = "tt.example.com"
            serverPort = 443
            username = "u"
            password = "p"
            quic = true
            congestion_control = "not_a_real_cc"
        }
        val issues = mutableListOf<Issue>()
        ttBadQuic.validate(issues, BuildContext.DEFAULT)
        assertTrue(
            "Invalid congestion_control must produce a validation issue",
            issues.any { it.field == "quic_congestion_control" },
        )
    }

    @Test
    fun shadowsocksBuildDoesNotMutatePluginFields() {
        val ss = Shadowsocks().apply {
            server = "ss.example.com"
            serverPort = 8388
            method = "aes-256-gcm"
            password = "secret"
            plugin = "obfs-local;obfs=http;obfs-host=example.com"
            plugin_opts = ""
        }
        val res = ss.build(BuildContext.DEFAULT)
        assertTrue(res.error.isEmpty())
        assertEquals("obfs-local", res.json.string("plugin"))
        assertEquals("obfs=http;obfs-host=example.com", res.json.string("plugin_opts"))
        // Original fields must remain untouched
        assertEquals("obfs-local;obfs=http;obfs-host=example.com", ss.plugin)
        assertEquals("", ss.plugin_opts)
    }

    @Test
    fun httpExportAndParseRoundTripPreservesPathAndHeaders() {
        val original = Http().apply {
            name = "CorpProxy"
            server = "proxy.example.com"
            serverPort = 8443
            username = "alice"
            password = "pw"
            path = "/custom/tunnel"
            headers = mutableListOf("X-Token", "abc123", "User-Agent", "V4WarTest")
            tls.enabled = true
            tls.server_name = "proxy.example.com"
        }
        val link = original.exportToLink()
        assertTrue(link.startsWith("https://"))
        assertTrue(link.contains("/custom/tunnel"))

        val parsed = Http()
        assertTrue(parsed.parseFromLink(link))
        assertEquals("proxy.example.com", parsed.server)
        assertEquals(8443, parsed.serverPort)
        assertEquals("alice", parsed.username)
        assertEquals("pw", parsed.password)
        assertEquals("/custom/tunnel", parsed.path)
        assertEquals(listOf("X-Token", "abc123", "User-Agent", "V4WarTest"), parsed.headers)
        assertTrue(parsed.tls.enabled)
    }

    @Test
    fun wireGuardValidateRejectsInvalidMtuKeysAndCidr() {
        val validKey32 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" // 32 zero bytes in standard base64

        val validWg = WireGuard().apply {
            server = "198.51.100.7"
            serverPort = 51820
            private_key = validKey32
            peer_public_key = validKey32
            pre_shared_key = validKey32
            address = mutableListOf("10.0.0.2/32", "fd00::2/128")
            mtu = 1280
        }
        val validIssues = mutableListOf<Issue>()
        validWg.validate(validIssues, BuildContext.DEFAULT)
        assertTrue("Expected no issues for valid WireGuard, got: $validIssues", validIssues.isEmpty())

        val invalidWg = WireGuard().apply {
            server = "198.51.100.7"
            serverPort = 51820
            private_key = "not-base64-key"
            peer_public_key = "c2hvcnQ=" // 5 bytes, not 32
            pre_shared_key = "bad!!!"
            address = mutableListOf("10.0.0.2", "999.999.999.999/24")
            mtu = 100 // below 576
        }
        val invalidIssues = mutableListOf<Issue>()
        invalidWg.validate(invalidIssues, BuildContext.DEFAULT)
        assertTrue(invalidIssues.any { it.field == "private_key" })
        assertTrue(invalidIssues.any { it.field == "peer_public_key" })
        assertTrue(invalidIssues.any { it.field == "pre_shared_key" })
        assertTrue(invalidIssues.any { it.field == "address" })
        assertTrue(invalidIssues.any { it.field == "mtu" })
    }

    // -------------------------------------------------------------------------
    // 5.3 Plugin Process & Updater Hardening
    // -------------------------------------------------------------------------

    private class DummyProcess : Process() {
        val alive = AtomicBoolean(true)
        val destroyed = AtomicBoolean(false)

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException() else 1
        override fun isAlive(): Boolean = alive.get()
        override fun destroy() {
            destroyed.set(true)
            alive.set(false)
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
    }

    @Test
    fun pluginProcessGuardWaitForListenerThrowsAndCleansUpUnboundProcess() {
        // Reserve and close an ephemeral port so nothing is listening on it
        val unusedPort = ServerSocket(0).use { it.localPort }
        val dummy = DummyProcess()
        var threw = false
        try {
            PluginProcessGuard.awaitListenerOrCleanup(
                label = "dummy-plugin",
                port = unusedPort,
                process = dummy,
                timeoutMs = 150L,
            )
            fail("Expected IllegalStateException when process never binds port")
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue("Orphan process must be destroyed on listener timeout", dummy.destroyed.get())
    }

    @Test
    fun pluginUpdateCheckerRejectsOversizedManifestPreservesCacheTimestampAndEnforcesHttps() = runBlocking {
        // 1) Manifest exceeding 256 KB must be rejected
        val oversized = ByteArray(PluginUpdateChecker.MAX_MANIFEST_BYTES + 1) { 'a'.code.toByte() }
        var rejectedOversized = false
        try {
            PluginUpdateChecker.readManifestStream(ByteArrayInputStream(oversized))
            fail("Expected IOException for manifest exceeding 256 KB")
        } catch (_: IOException) {
            rejectedOversized = true
        }
        assertTrue(rejectedOversized)

        // 2) Non-https URLs rejected
        assertTrue(PluginUpdateChecker.isSafeHttpsUrl("https://github.com/theyusa/v4war-plugins/releases"))
        assertFalse(PluginUpdateChecker.isSafeHttpsUrl("http://github.com/theyusa/v4war-plugins/releases"))
        assertFalse(PluginUpdateChecker.isSafeHttpsUrl("javascript:alert(1)"))
        assertFalse(PluginUpdateChecker.isSafeHttpsUrl("file:///etc/passwd"))
        assertFalse(PluginUpdateChecker.isSafeHttpsUrl("intent://scan/#Intent;end"))
        assertTrue(PluginUpdateChecker.isSafeHttpsUrl("https://example.com/plugin.apk"))

        // Manifest downloadUrl with http:// falls back to safe HTTPS releases URL
        val parsed = PluginUpdateChecker.parseManifestJson(
            """{"plugins":{"naive":{"version":"1.2.3","downloadUrl":"http://evil.example/a.apk"}}}""",
        )
        assertEquals(PluginManager.PLUGIN_RELEASES_URL, parsed["naive"]?.downloadUrl)

        // 3) resolveStatus must not fabricate hardcoded tr.theyusa.v4war.plugin.* fallback package name
        val entry = PluginCatalogEntry(
            protocolType = "naive",
            displayName = "NaiveProxy",
            schemes = listOf("naive"),
            summary = "NaiveProxy plugin",
        )
        val status = PluginUpdateChecker.resolveStatus(entry, installed = null, remote = null)
        assertEquals("", status.packageName)

        // 4) Failed forceRefresh must NOT extend cachedAtMs
        val originalFetcher = PluginUpdateChecker.releaseFetcher
        val initialTs = 123_456_789L
        val existing = linkedMapOf(
            "naive" to PluginRemoteRelease("naive", "1.0.0", "https://example.com/naive.apk"),
            "tuic" to PluginRemoteRelease("tuic", "2.0.0", "https://example.com/tuic.apk"),
        )
        try {
            PluginUpdateChecker.resetCacheForTest(existing, initialTs)
            PluginUpdateChecker.releaseFetcher = { emptyMap() }
            val result = PluginUpdateChecker.fetchLatestReleases(forceRefresh = true)
            assertEquals(existing, result)
            (result as MutableMap<String, PluginRemoteRelease>).remove("naive")
            assertEquals(
                "A caller must not be able to mutate the internal release cache",
                existing,
                PluginUpdateChecker.fetchLatestReleases(forceRefresh = true),
            )
            assertEquals(
                "Failed forceRefresh must not overwrite cachedAtMs",
                initialTs,
                PluginUpdateChecker.cachedAtMsForTest(),
            )
        } finally {
            PluginUpdateChecker.releaseFetcher = originalFetcher
            PluginUpdateChecker.resetCacheForTest(emptyMap(), 0L)
        }
    }

    // -------------------------------------------------------------------------
    // 5.4 Remote DNS Bootstrap Policy
    // -------------------------------------------------------------------------

    @Test
    fun configGeneratorUsesLoopFreeIpBootstrapForDomainBasedRemoteDoh() {
        val proxyNode = Socks().apply {
            name = "Exit"
            server = "198.51.100.90"
            serverPort = 1080
        }
        val provider = ProfileProvider { id -> if (id == 1L) proxyNode else null }

        // 1) Default auto policy: domain-based DoH uses IP-based dns-remote-bootstrap over proxy detour
        val autoCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(
                vpnMode = false,
                remoteDns = "https://dns.google/dns-query",
                remoteDnsBootstrap = "",
            ),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput.DEFAULT,
        ).build(1L)
        assertTrue("Auto bootstrap build failed: ${autoCfg.error}", autoCfg.ok)
        val autoServers = JsonInput.parseObject(autoCfg.coreConfig).obj("dns").array("servers")
            .mapNotNull { it as? JsonObject }
        val autoRemote = autoServers.first { it.string("tag") == "dns-remote" }
        assertEquals("dns-remote-bootstrap", autoRemote.string("domain_resolver"))
        assertEquals("proxy", autoRemote.string("detour"))

        val autoBootstrap = autoServers.first { it.string("tag") == "dns-remote-bootstrap" }
        assertEquals("https", autoBootstrap.string("type"))
        assertEquals("1.1.1.1", autoBootstrap.string("server"))
        assertEquals("proxy", autoBootstrap.string("detour"))
        assertFalse("IP bootstrap must not declare domain_resolver", autoBootstrap.contains("domain_resolver"))

        // 2) Custom IP-based bootstrap is honored
        val customCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(
                vpnMode = false,
                remoteDns = "https://dns.google/dns-query",
                remoteDnsBootstrap = "tls://9.9.9.9",
            ),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput.DEFAULT,
        ).build(1L)
        assertTrue("Custom bootstrap build failed: ${customCfg.error}", customCfg.ok)
        val customServers = JsonInput.parseObject(customCfg.coreConfig).obj("dns").array("servers")
            .mapNotNull { it as? JsonObject }
        val customBootstrap = customServers.first { it.string("tag") == "dns-remote-bootstrap" }
        assertEquals("tls", customBootstrap.string("type"))
        assertEquals("9.9.9.9", customBootstrap.string("server"))

        // 3) Explicit "local" policy keeps dns-local
        val localCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(
                vpnMode = false,
                remoteDns = "https://dns.google/dns-query",
                remoteDnsBootstrap = "local",
            ),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput.DEFAULT,
        ).build(1L)
        assertTrue("Local bootstrap build failed: ${localCfg.error}", localCfg.ok)
        val localServers = JsonInput.parseObject(localCfg.coreConfig).obj("dns").array("servers")
            .mapNotNull { it as? JsonObject }
        val localRemote = localServers.first { it.string("tag") == "dns-remote" }
        assertEquals("dns-local", localRemote.string("domain_resolver"))
        assertFalse(localServers.any { it.string("tag") == "dns-remote-bootstrap" })

        // 4) Domain-based bootstrap input falls back to safe IP default to prevent loops
        assertEquals(
            ConfigGenerator.DEFAULT_REMOTE_DNS_BOOTSTRAP,
            ConfigGenerator.resolveIpBootstrapAddress("https://dns.google/dns-query"),
        )
    }
}
