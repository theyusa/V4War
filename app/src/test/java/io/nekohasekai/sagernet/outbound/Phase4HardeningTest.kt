package io.nekohasekai.sagernet.outbound

import android.content.Intent
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.QuickShortcutCallerPolicy
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.test.SpeedTestRunner
import io.nekohasekai.sagernet.bg.test.TestEngine
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Direct
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.plugin.ProtocolPlugin
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression tests for Phase 4 hardening fixes:
 * - Deterministic trusted-signer plugin sorting and `supportsConfigOnlySecrets` signer enforcement
 * - Standard `Tls.*_path` and Xray `certificateFile` / `keyFile` stripping in `stripForeignState`
 * - `OutboundFactory.fromJson` wrapping pure Xray non-VLESS JSON into `Custom(CUSTOM_XRAY_OUTBOUND)`
 * - `ConfigGenerator` forwarding `buildContext` into `AutoSelectorPlanner`
 * - `ConfigGenerator.buildTestLeased` rolling back partial state on empty custom Xray full config
 * - `ChainBuilder.buildSingboxChain` never emitting `detour` on a `direct` outbound
 */
class Phase4HardeningTest {

    // -------------------------------------------------------------------------
    // 1. PluginManager deterministic sorting & PluginProcessGuard signer check
    // -------------------------------------------------------------------------

    @Test
    fun pluginManagerSortsDeterministicallyBySignerActionVersionAndPackage() {
        val untrustedNew = ProtocolPlugin(
            packageName = "com.example.a",
            label = "Untrusted New",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "2.0",
            versionCode = 20L,
            trustedSigner = false,
        )
        val trustedLegacyAction = ProtocolPlugin(
            packageName = "io.v4war.lite.plugin.mieru",
            label = "Trusted Legacy",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "1.0",
            versionCode = 10L,
            trustedSigner = true,
        )
        val trustedOld = ProtocolPlugin(
            packageName = "tr.theyusa.v4war.plugin.mieru",
            label = "Trusted V4War Old",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "1.0",
            versionCode = 10L,
            trustedSigner = true,
        )
        val trustedNew = trustedOld.copy(
            packageName = "tr.theyusa.v4war.plugin.mieru.b",
            label = "Trusted V4War New",
            versionCode = 15L,
        )

        val priority = mapOf(
            (trustedLegacyAction.packageName to "mieru") to 1,
            (trustedOld.packageName to "mieru") to 0,
            (trustedNew.packageName to "mieru") to 0,
            (untrustedNew.packageName to "mieru") to 0,
        )

        val orderA = PluginManager.sortPlugins(
            listOf(untrustedNew, trustedLegacyAction, trustedOld, trustedNew),
            priority,
        )
        val orderB = PluginManager.sortPlugins(
            listOf(trustedNew, untrustedNew, trustedOld, trustedLegacyAction),
            priority,
        )

        assertEquals(orderA, orderB)
        assertEquals(
            listOf(
                trustedNew.packageName,
                trustedOld.packageName,
                trustedLegacyAction.packageName,
                untrustedNew.packageName,
            ),
            orderA.map { it.packageName },
        )
    }

    @Test
    fun supportsConfigOnlySecretsRequiresTrustedSignerAndOfficialPrefix() {
        val officialTrusted = ProtocolPlugin(
            packageName = "tr.theyusa.v4war.plugin.naive",
            label = "Naive",
            protocolType = "naive",
            schemes = listOf("naive"),
            binaryName = "libnaive.so",
            versionName = "1.0",
            trustedSigner = true,
        )
        val officialImpostor = officialTrusted.copy(trustedSigner = false)
        val thirdPartyTrusted = officialTrusted.copy(packageName = "com.example.naive")

        assertTrue(PluginProcessGuard.supportsConfigOnlySecrets(officialTrusted))
        assertFalse(PluginProcessGuard.supportsConfigOnlySecrets(officialImpostor))
        assertFalse(PluginProcessGuard.supportsConfigOnlySecrets(thirdPartyTrusted))
    }

    // -------------------------------------------------------------------------
    // 2. stripForeignState gaps (Tls.*_path & Xray certificateFile/keyFile)
    // -------------------------------------------------------------------------

    @Test
    fun baseOutboundStripForeignStateClearsTlsLocalPaths() {
        val vless = Vless().apply {
            server = "203.0.113.10"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            tls.enabled = true
            tls.certificate_path = "/etc/ssl/ca.pem"
            tls.client_certificate_path = "/etc/ssl/client.pem"
            tls.client_key_path = "/etc/ssl/client.key"
        }
        vless.stripForeignState(mutableListOf())

        assertEquals("", vless.tls.certificate_path)
        assertEquals("", vless.tls.client_certificate_path)
        assertEquals("", vless.tls.client_key_path)
    }

    @Test
    fun customXrayStripForeignStateRemovesCertificateFileAndKeyFile() {
        val custom = Custom().apply {
            subtype = Custom.CUSTOM_XRAY_OUTBOUND
            config = """
                {
                  "protocol": "vless",
                  "settings": {"vnext": [{"address": "203.0.113.10", "port": 443, "users": [{"id": "11111111-1111-1111-1111-111111111111"}]}]},
                  "streamSettings": {
                    "network": "raw",
                    "security": "tls",
                    "tlsSettings": {
                      "certificates": [
                        {
                          "certificateFile": "/data/local/tmp/cert.pem",
                          "keyFile": "/data/local/tmp/key.pem"
                        }
                      ]
                    }
                  }
                }
            """.trimIndent()
        }
        val issues = mutableListOf<Issue>()
        custom.stripForeignState(issues)

        val parsed = JsonInput.parseObject(custom.config)
        val cert = parsed.obj("streamSettings").obj("tlsSettings").array("certificates")[0] as JsonObject
        assertFalse(cert.contains("certificateFile"))
        assertFalse(cert.contains("keyFile"))
        assertTrue(issues.isNotEmpty())
    }

    // -------------------------------------------------------------------------
    // 2. OutboundFactory.fromJson pure Xray non-VLESS JSON
    // -------------------------------------------------------------------------

    @Test
    fun outboundFactoryFromJsonWrapsPureXrayVmessJsonAsCustomXrayOutbound() {
        val pureXrayVmess = JsonInput.parseObject(
            """
            {
              "tag": "xray-vmess-node",
              "protocol": "vmess",
              "settings": {
                "vnext": [
                  {
                    "address": "198.51.100.42",
                    "port": 443,
                    "users": [{"id": "11111111-1111-1111-1111-111111111111"}]
                  }
                ]
              },
              "streamSettings": {"network": "ws"}
            }
            """.trimIndent(),
        )
        val parsed = OutboundFactory.fromJson(pureXrayVmess)
        assertNotNull(parsed)
        assertTrue(parsed is Custom)
        val custom = parsed as Custom
        assertEquals(Custom.CUSTOM_XRAY_OUTBOUND, custom.subtype)
        assertEquals("xray-vmess-node", custom.name)
        assertTrue(custom.config.contains("198.51.100.42"))
    }

    // -------------------------------------------------------------------------
    // 2. ConfigGenerator forwards BuildContext to AutoSelectorPlanner
    // -------------------------------------------------------------------------

    @Test
    fun configGeneratorForwardsBuildContextToAutoSelectorPlanner() {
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
        val selector = AutoSelector().apply {
            name = "Auto"
            gids = mutableListOf(10L)
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> selector
                101L -> memberSingBoxOnly
                201L -> landingAuto
                202L -> frontAuto
                else -> null
            }
        }
        val store = SelectorStore { gid ->
            if (gid == 10L) {
                SelectorGroup(
                    id = 10L,
                    name = "DualCorePool",
                    landingProxyId = 201L,
                    frontProxyId = 202L,
                    landingProxy = landingAuto,
                    frontProxy = frontAuto,
                    members = listOf(SelectorMember(101L, memberSingBoxOnly, latency = 30, latencyAt = 1000L, testCountry = "DE")),
                )
            } else {
                null
            }
        }
        val routing = RoutingInput(
            profile = RouteProfile.defaultProfile(),
            catalog = RuleSetCatalog(emptyList()),
            selectors = store,
        )

        val singBoxCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext(defaultCore = "sing-box"),
            routing = routing,
            clock = { 1010L },
        ).build(1L)
        assertTrue("Expected success under sing-box default: ${singBoxCfg.error}", singBoxCfg.ok)

        val xrayCfg = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext(defaultCore = "xray"),
            routing = routing,
            clock = { 1010L },
        ).build(1L)
        assertFalse("Expected AutoSelector failure under defaultCore=xray due to >2 core transitions", xrayCfg.ok)
    }

    // -------------------------------------------------------------------------
    // 3. ConfigGenerator.buildTest rollback & ChainBuilder direct detour guard
    // -------------------------------------------------------------------------

    @Test
    fun buildTestSkipsEmptyXrayFullConfigWithoutLeakingState() {
        val validSocks = Socks().apply {
            name = "Valid"
            server = "198.51.100.50"
            serverPort = 1080
        }
        val emptyXrayFull = Custom().apply {
            name = "EmptyXrayFull"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = "{}"
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> emptyXrayFull
                2L -> validSocks
                else -> null
            }
        }
        val gen = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput.DEFAULT,
        )
        val result = gen.buildTest(listOf(TestCandidate(1L), TestCandidate(2L)))
        assertTrue("Valid candidate must still build cleanly: ${result.error}", result.ok)
        assertEquals(1, result.outboundTags.size)
        assertTrue(result.tagToProfileId.values.contains(2L))
    }

    @Test
    fun chainBuilderNeverAssignsDetourToDirectOutbound() {
        val directHop = Direct().apply { name = "DirectHop" }
        val exitHop = Socks().apply {
            name = "Exit"
            server = "198.51.100.60"
            serverPort = 1080
        }
        val chain = Chain().apply {
            name = "DirectBeforeExit"
            list = arrayListOf(10L, 20L)
        }
        val provider = ProfileProvider { id ->
            when (id) {
                1L -> chain
                10L -> directHop
                20L -> exitHop
                else -> null
            }
        }
        val gen = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(
                profile = RouteProfile.defaultProfile(),
                catalog = RuleSetCatalog(emptyList()),
                selectors = SelectorStore.NONE,
            ),
        )
        val cfg = gen.build(1L)
        assertTrue("Config build failed: ${cfg.error}", cfg.ok)
        val root = JsonInput.parseObject(cfg.coreConfig)
        for (item in root.array("outbounds")) {
            val obj = item as? JsonObject ?: continue
            if (obj.string("type") == "direct") {
                assertFalse(
                    "Direct outbound '${obj.string("tag")}' must never have a detour field",
                    obj.contains("detour"),
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. Phase 4 Remaining: Manifest shortcuts, AutoSelector UI/JSON matrix,
    //    BootReceiver, SpeedTestRunner.TrafficCredit, TestEngine.stop, BaseService
    // -------------------------------------------------------------------------

    @Test
    fun quickShortcutCallerAndManifestPermissionsAreEnforced() {
        assertTrue(QuickShortcutCallerPolicy.isAllowed(null, "tr.theyusa.v4war"))
        assertTrue(QuickShortcutCallerPolicy.isAllowed("tr.theyusa.v4war", "tr.theyusa.v4war"))
        assertFalse(QuickShortcutCallerPolicy.isAllowed("com.evil.app", "tr.theyusa.v4war"))

        val manifest = resolveRepoFile("app/src/main/AndroidManifest.xml")
        if (manifest != null) {
            val xml = manifest.readText()
            val expectedActivities = listOf(
                ".QuickToggleShortcut",
                "io.nekohasekai.sagernet.ui.QuickEnableShortcut",
                "io.nekohasekai.sagernet.ui.QuickDisableShortcut",
            )
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest)
            val activities = doc.getElementsByTagName("activity")
            for (target in expectedActivities) {
                var matched = false
                for (i in 0 until activities.length) {
                    val attrs = activities.item(i).attributes
                    val name = attrs.getNamedItem("android:name")?.nodeValue
                    if (name == target) {
                        matched = true
                        val perm = attrs.getNamedItem("android:permission")?.nodeValue
                        assertEquals(
                            "Shortcut activity $target must require signature SERVICE permission",
                            "\${applicationId}.SERVICE",
                            perm,
                        )
                    }
                }
                assertTrue("Expected activity $target in AndroidManifest.xml (len=${xml.length})", matched)
            }
        }
    }

    @Test
    fun bootReceiverIgnoresNonBootCompletedActions() {
        assertTrue(BootReceiver.isSupportedBootAction(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(BootReceiver.isSupportedBootAction(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertFalse(BootReceiver.isSupportedBootAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(BootReceiver.isSupportedBootAction("android.intent.action.MAIN"))
        assertFalse(BootReceiver.isSupportedBootAction("com.example.FAKE_BOOT"))
        assertFalse(BootReceiver.isSupportedBootAction(null))
    }

    @Test
    fun autoSelectorVisibleUiPreferencesMapOneToOneWithPlannerAndSingBoxJson() {
        val prefsFile = resolveRepoFile("app/src/main/res/xml/autoselector_preferences.xml")
        if (prefsFile != null) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(prefsFile)
            val allNodes = doc.getElementsByTagName("*")
            val visibleKeys = LinkedHashSet<String>()
            val hiddenUnsupported = setOf(
                "balance", "expected", "activeSize", "benchIntervalSec", "watchIntervalSec",
                "sampling", "maxRTTms", "dialRetries", "failbackChecks", "failbackDelaySec",
                "failbackInterrupt", "passive", "siteMemoryMins", "balanceMode",
                "balanceIntervalSec", "connectivityURL",
            )
            for (i in 0 until allNodes.length) {
                val attrs = allNodes.item(i).attributes ?: continue
                val key = attrs.getNamedItem("app:key")?.nodeValue ?: continue
                val vis = attrs.getNamedItem("app:isPreferenceVisible")?.nodeValue
                if (vis != "false") visibleKeys.add(key)
            }
            for (unsupported in hiddenUnsupported) {
                assertFalse(
                    "Unsupported AutoSelector UI key '$unsupported' must be hidden",
                    unsupported in visibleKeys,
                )
            }
            assertTrue("balancerStickyHash UI row must be visible", "balancerStickyHash" in visibleKeys)
        }

        // Verify every runtime-emitted AutoSelector UI field appears in sing-box JSON (fastest + balancer modes)
        val memberA = Socks().apply { name = "NodeA"; server = "198.51.100.1"; serverPort = 1080 }
        val memberB = Socks().apply { name = "NodeB"; server = "198.51.100.2"; serverPort = 1080 }

        fun buildWith(configure: AutoSelector.() -> Unit): Pair<JsonObject, JsonObject> {
            val selector = AutoSelector().apply {
                name = "Matrix"
                gids = mutableListOf(10L)
                intervalSec = 180
                testURL = "https://cp.cloudflare.com/generate_204"
                interruptOnSwitch = false
                pinnedID = 101L
                configure()
            }
            val provider = ProfileProvider { id ->
                when (id) {
                    1L -> selector
                    101L -> memberA
                    102L -> memberB
                    else -> null
                }
            }
            val store = SelectorStore { gid ->
                if (gid == 10L) {
                    SelectorGroup(id = 10L, name = "Pool", landingProxyId = -1L, frontProxyId = -1L, landingProxy = null, frontProxy = null, members = listOf(
                            SelectorMember(101L, memberA, latency = 25, latencyAt = 1000L, testCountry = "DE"),
                            SelectorMember(102L, memberB, latency = 45, latencyAt = 1000L, testCountry = "NL"),
                        ),
                    )
                } else null
            }
            val cfg = ConfigGenerator(
                profiles = provider,
                settings = GeneratorSettings(vpnMode = false),
                buildContext = BuildContext.DEFAULT,
                routing = RoutingInput(RouteProfile.defaultProfile(), RuleSetCatalog(emptyList()), store),
                clock = { 1010L },
            ).build(profileId = 1L)
            assertTrue("Config build failed: ${cfg.error}", cfg.ok)
            val outbounds = JsonInput.parseObject(cfg.coreConfig).array("outbounds")
                .mapNotNull { it as? JsonObject }
            val urltest = outbounds.first { it.string("type") == "urltest" }
            val group = outbounds.first { it.string("type") == "selector" }
            return urltest to group
        }

        // 1) fastest mode with numeric toleranceMs
        val (fastestUrltest, fastestSelector) = buildWith {
            urltestMode = "fastest"
            toleranceHold = false
            toleranceMs = 120
        }
        assertEquals("https://cp.cloudflare.com/generate_204", fastestUrltest.string("url"))
        assertEquals("180s", fastestUrltest.string("interval"))
        assertEquals(false, fastestUrltest.bool("interrupt_exist_connections"))
        assertEquals("fastest", fastestUrltest.string("mode"))
        assertEquals(120, fastestUrltest.int("tolerance"))
        assertEquals(false, fastestSelector.bool("interrupt_exist_connections"))
        assertTrue(fastestSelector.string("default").isNotEmpty())

        // 2) fastest mode with toleranceHold = true -> tolerance = false
        val (holdUrltest, _) = buildWith {
            urltestMode = "fastest"
            toleranceHold = true
            toleranceMs = 120
        }
        assertEquals(false, holdUrltest["tolerance"])

        // 3) balancer mode with balancerPool, balancerPoolToleranceMs, balancerStickyHash
        val (balancerUrltest, _) = buildWith {
            urltestMode = "balancer"
            balancerPool = 3
            balancerPoolToleranceMs = 250
            balancerStickyHash = mutableListOf("dst_host", " dst_ip ", "")
        }
        assertEquals("balancer", balancerUrltest.string("mode"))
        val balancer = balancerUrltest.obj("balancer")
        assertEquals(3, balancer.int("pool"))
        assertEquals(250, balancer.int("pool_tolerance"))
        assertEquals(listOf("dst_host", "dst_ip"), balancer.array("sticky_hash").map { it.toString() })
    }

    @Test
    fun speedTestTrafficCreditFlushRethrowsCancellationExceptionAndSwallowsRegularFailure() = runBlocking {
        // CancellationException must propagate
        val cancellingCredit = SpeedTestRunner.TrafficCredit(enabled = true) { _, _, _ ->
            throw CancellationException("cancelled during flush")
        }
        cancellingCredit.credit(profileId = 42L, tag = "proxy-0", up = 100L, down = 200L)
        var rethrown = false
        try {
            cancellingCredit.flush()
            fail("Expected CancellationException to propagate from TrafficCredit.flush()")
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue(rethrown)

        // Regular exceptions are logged and swallowed
        val called = AtomicInteger(0)
        val failingCredit = SpeedTestRunner.TrafficCredit(enabled = true) { _, _, _ ->
            called.incrementAndGet()
            throw IllegalStateException("db busy")
        }
        failingCredit.credit(profileId = 42L, tag = "proxy-0", up = 50L, down = 75L)
        failingCredit.flush()
        assertEquals(1, called.get())
    }

    @Test
    fun testEngineStopCancelsGraceTimerOnEarlyCompletionAndSynchronizesExclusiveStop() = runBlocking {
        val originalStopCore = TestEngine.stopCoreTests
        val coreStops = AtomicInteger(0)
        TestEngine.stopCoreTests = { coreStops.incrementAndGet() }
        try {
            // 1) 15s grace timer is cancelled and removed immediately upon early completion
            val timedOut = AtomicBoolean(false)
            val timerJob = TestEngine.scheduleStopTimer(sessionId = 9001) {
                timedOut.set(true)
            }
            assertTrue(timerJob.isActive)
            assertEquals(1, TestEngine.activeStopTimerCount())

            val cancelled = TestEngine.cancelStopTimer(sessionId = 9001)
            assertNotNull(cancelled)
            assertTrue(timerJob.isCancelled)
            assertEquals(0, TestEngine.activeStopTimerCount())
            assertFalse(timedOut.get())

            // 2) Synchronized exclusiveStop invocation and cleanup
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val exclusiveStops = AtomicInteger(0)

            val acquired = TestEngine.startExclusive(
                onStop = {
                    exclusiveStops.incrementAndGet()
                    release.complete(Unit)
                },
            ) {
                started.complete(Unit)
                release.await()
            }
            assertTrue(acquired)
            started.await()
            assertTrue(TestEngine.hasExclusiveStop())

            TestEngine.stop()
            release.await()
            // Wait briefly for finally block to clear exclusiveStop and unlock mutex
            var waited = 0
            while (TestEngine.hasExclusiveStop() && waited < 50) {
                Thread.sleep(10)
                waited++
            }
            assertEquals(1, exclusiveStops.get())
            assertTrue(coreStops.get() >= 1)
            assertFalse(TestEngine.hasExclusiveStop())
        } finally {
            TestEngine.cancelStopTimer(9001)
            TestEngine.stopCoreTests = originalStopCore
        }
    }

    @Test
    fun baseServiceConcurrentStartStopTransitionStateRemainsConsistent() {
        val state = BaseService.StopTransitionState()

        // Sequential semantics
        state.requestStop()
        assertTrue(state.isStopRequested())
        assertFalse(state.isStartRequested())
        val stopDecision = state.consume(restart = true)
        assertTrue(stopDecision.stopInstead)
        assertFalse(stopDecision.startInstead)
        assertFalse(state.isStopRequested())
        assertFalse(state.isStartRequested())

        state.requestStop()
        state.requestStart()
        assertFalse(state.isStopRequested())
        assertTrue(state.isStartRequested())
        val startDecision = state.consume(restart = false)
        assertFalse(startDecision.stopInstead)
        assertTrue(startDecision.startInstead)

        // Concurrent stress test: stopInstead and startInstead can never both be true simultaneously
        val threads = 8
        val iterations = 500
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        val violations = AtomicInteger(0)
        try {
            for (t in 0 until threads) {
                pool.execute {
                    try {
                        for (i in 0 until iterations) {
                            when ((t + i) % 3) {
                                0 -> state.requestStart()
                                1 -> state.requestStop()
                                else -> {
                                    val decision = state.consume(restart = true)
                                    if (decision.stopInstead && decision.startInstead) {
                                        violations.incrementAndGet()
                                    }
                                }
                            }
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertEquals("stopInstead and startInstead must be mutually exclusive", 0, violations.get())
        } finally {
            pool.shutdownNow()
        }
    }

    private fun resolveRepoFile(relativePath: String): File? {
        val candidates = listOf(
            File(relativePath),
            File("../$relativePath"),
            File(relativePath.removePrefix("app/")),
        )
        return candidates.firstOrNull { it.isFile }
    }
}
