package io.nekohasekai.sagernet.adblock

import android.content.Context
import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AdBlockControllerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private class FakeAppContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
        override fun getPackageName(): String = "com.v4war.lite.test"
    }

    @After
    fun tearDown() {
        AdBlockController.resetForTesting()
    }

    @Test
    fun `parses Go adblockStatsJson across key conventions`() {
        val snake = AdBlockController.parseStatsJson("""{"total_queries": 1200, "blocked_queries": 345}""")
        assertNotNull(snake)
        assertEquals(1200L to 345L, snake)

        val camel = AdBlockController.parseStatsJson("""{"totalQueries": 50, "blockedQueries": 12}""")
        assertNotNull(camel)
        assertEquals(50L to 12L, camel)

        val shortKeys = AdBlockController.parseStatsJson("""{"total": 9, "blocked": 4}""")
        assertNotNull(shortKeys)
        assertEquals(9L to 4L, shortKeys)

        assertNull(AdBlockController.parseStatsJson(""))
        assertNull(AdBlockController.parseStatsJson("not-json"))
    }

    @Test
    fun `engine bridge contract tracks enabled state and stats`() {
        var enabledState = false
        var cleared = false
        val fakeBridge = object : AdBlockEngineBridge {
            override val isAvailable: Boolean = true
            override fun setBypassPackages(packages: List<String>) = Unit

            override fun setEnabled(enabled: Boolean) {
                enabledState = enabled
            }

            override fun loadLists(
                adFile: String,
                securityFile: String,
                whitelistFile: String,
                customAllowFile: String,
                customBlockFile: String,
            ) = Unit

            override fun setLogCallback(
                callback: ((domain: String, blocked: Boolean, reason: String, timestampMs: Long) -> Unit)?,
            ) = Unit

            override fun statsJson(): String = """{"total_queries": 100, "blocked_queries": 25}"""

            override fun clearStats() {
                cleared = true
            }
        }

        AdBlockController.setEngineBridgeForTesting(fakeBridge)
        fakeBridge.setEnabled(true)
        assertEquals(true, enabledState)
        assertEquals(100L to 25L, AdBlockController.parseStatsJson(fakeBridge.statsJson()))
        fakeBridge.clearStats()
        assertEquals(true, cleared)
    }

    @Test
    fun `isCoreProcessBound requires both coreAttached and available bridge`() {
        val availableBridge = FakeEngineBridge(isAvailable = true)
        val unavailableBridge = FakeEngineBridge(isAvailable = false)

        AdBlockController.setEngineBridgeForTesting(availableBridge)
        AdBlockController.setCoreAttachedForTesting(false)
        assertFalse(AdBlockController.isCoreProcessBound)

        AdBlockController.setCoreAttachedForTesting(true)
        assertTrue(AdBlockController.isCoreProcessBound)

        AdBlockController.setEngineBridgeForTesting(unavailableBridge)
        assertFalse(AdBlockController.isCoreProcessBound)
    }

    @Test
    fun `ui process hotReload and clearStats broadcast to bg instead of calling local bridge`() {
        val fakeBridge = FakeEngineBridge(isAvailable = true)
        val broadcasts = mutableListOf<Pair<String, Boolean>>()
        var refreshedCount = 0

        AdBlockController.setEngineBridgeForTesting(fakeBridge)
        AdBlockController.setCoreAttachedForTesting(false)
        AdBlockController.broadcastSenderForTesting = { _, action, enabled ->
            broadcasts.add(action to enabled)
        }
        AdBlockController.statsRefresherForTesting = { _ ->
            refreshedCount++
        }

        val context = FakeAppContext(tempFolder.root)
        AdBlockController.hotReload(context)
        AdBlockController.clearStats(context)

        assertEquals(0, fakeBridge.setEnabledCalls)
        assertEquals(0, fakeBridge.loadListsCalls)
        assertEquals(0, fakeBridge.clearStatsCalls)
        assertEquals(
            listOf(
                AdBlockController.ACTION_ADBLOCK_RELOAD to false,
                AdBlockController.ACTION_ADBLOCK_CLEAR_STATS to false,
            ),
            broadcasts,
        )
        assertEquals(2, refreshedCount)
        assertTrue(File(tempFolder.root, "adblock/runtime_stats.json").exists())
    }

    @Test
    fun `protection level presets expand cleanly from basic to strict`() {
        val basic = AdBlockController.presetListNames(AdBlockController.PROTECTION_BASIC)
        val standard = AdBlockController.presetListNames(AdBlockController.PROTECTION_STANDARD)
        val strict = AdBlockController.presetListNames(AdBlockController.PROTECTION_STRICT)

        assertTrue(basic.contains("StevenBlack Unified"))
        assertTrue(basic.contains("AdGuard DNS filter"))
        assertTrue(standard.containsAll(setOf("StevenBlack Unified", "AdGuard DNS filter", "EasyPrivacy", "Hagezi Normal")))
        assertTrue(strict.size > standard.size)
        assertTrue(strict.contains("Hagezi Pro"))
    }

    @Test
    fun `matchDomainInLines matches exact and parent domain suffixes`() {
        val rules = sequenceOf("ads.example.com", "tracker.io", "# comment line", "")
        assertEquals("ads.example.com", AdBlockController.matchDomainInLines("ads.example.com", rules))
        assertEquals("ads.example.com", AdBlockController.matchDomainInLines("sub.ads.example.com", rules))
        assertEquals("tracker.io", AdBlockController.matchDomainInLines("pixel.tracker.io.", rules))
        assertNull(AdBlockController.matchDomainInLines("safeexample.com", rules))
    }

    @Test
    fun `testDomain matches custom priority and security before list exceptions`() {
        val context = FakeAppContext(tempFolder.root)
        val compiledDir = FilterListUpdater.compiledDir(context)
        File(compiledDir, FilterListUpdater.WHITELIST_FILE).writeText("trusted.ads.example.com\n@@||evil.com^\n@@||tracker.io^\n")
        File(compiledDir, FilterListUpdater.CUSTOM_ALLOW_FILE).writeText("allowed.tracker.io\n")
        File(compiledDir, FilterListUpdater.CUSTOM_BLOCK_FILE).writeText("custom.bad.com\nblocked.trusted.ads.example.com\n")
        File(compiledDir, FilterListUpdater.SECURITY_DOMAINS_FILE).writeText("phish.evil.com\n")
        File(compiledDir, FilterListUpdater.AD_DOMAINS_FILE).writeText("ads.example.com\ntracker.io\n")

        val wl = AdBlockController.testDomain(context, "sub.trusted.ads.example.com")
        assertNotNull(wl)
        assertFalse(wl!!.blocked)
        assertEquals(DomainMatchVerdict.ALLOWED_WHITELIST, wl.verdict)

        val allow = AdBlockController.testDomain(context, "allowed.tracker.io")
        assertFalse(allow!!.blocked)
        assertEquals(DomainMatchVerdict.ALLOWED_CUSTOM, allow.verdict)

        val customBlock = AdBlockController.testDomain(context, "custom.bad.com")
        assertTrue(customBlock!!.blocked)
        assertEquals(DomainMatchVerdict.BLOCKED_CUSTOM, customBlock.verdict)

        val sec = AdBlockController.testDomain(context, "login.phish.evil.com")
        assertTrue(sec!!.blocked)
        assertEquals(DomainMatchVerdict.BLOCKED_SECURITY, sec.verdict)

        val ad = AdBlockController.testDomain(context, "banner.ads.example.com")
        assertTrue(ad!!.blocked)
        assertEquals(DomainMatchVerdict.BLOCKED_AD, ad.verdict)

        assertTrue(AdBlockController.testDomain(context, "blocked.trusted.ads.example.com")!!.blocked)
        assertFalse(AdBlockController.testDomain(context, "other.tracker.io")!!.blocked)
        val clean = AdBlockController.testDomain(context, "wikipedia.org")
        assertFalse(clean!!.blocked)
        assertEquals(DomainMatchVerdict.ALLOWED_CLEAN, clean.verdict)
    }

    @Test
    fun `parseBulkRulesLines parses block allow and plain domains and deduplicates`() {
        val raw = """
            # comment
            ||ads.example.com^
            ||ads.example.com^
            @@||safe.example.com^
            0.0.0.0 telemetry.vendor.net
            plain.tracker.org
        """.trimIndent()
        val parsed = AdBlockController.parseBulkRulesLines(raw)
        assertEquals(4, parsed.size)
        assertEquals("||ads.example.com^", parsed[0].pattern)
        assertEquals(CustomRuleType.BLOCK, parsed[0].type)
        assertEquals("@@||safe.example.com^", parsed[1].pattern)
        assertEquals(CustomRuleType.ALLOW, parsed[1].type)
        assertEquals("||telemetry.vendor.net^", parsed[2].pattern)
        assertEquals("||plain.tracker.org^", parsed[3].pattern)
    }

    private class FakeEngineBridge(
        override val isAvailable: Boolean,
    ) : AdBlockEngineBridge {
        var setEnabledCalls = 0
        var loadListsCalls = 0
        var clearStatsCalls = 0

        val policyCalls = mutableListOf<String>()

        override fun setBypassPackages(packages: List<String>) {
            policyCalls.add("packages:" + packages.joinToString(","))
        }

        override fun setEnabled(enabled: Boolean) {
            policyCalls.add("enabled:" + enabled)
            setEnabledCalls++
        }

        override fun loadLists(
            adFile: String,
            securityFile: String,
            whitelistFile: String,
            customAllowFile: String,
            customBlockFile: String,
        ) {
            loadListsCalls++
        }

        override fun setLogCallback(
            callback: ((domain: String, blocked: Boolean, reason: String, timestampMs: Long) -> Unit)?,
        ) = Unit

        override fun statsJson(): String = """{"total_queries": 0, "blocked_queries": 0}"""

        override fun clearStats() {
            clearStatsCalls++
        }
    }

    @Test
    fun disabledStartTurnsOffExistingEngineWithoutOpeningDatabaseOrLoadingRules() {
        val bridge = FakeEngineBridge(isAvailable = true)
        AdBlockController.setEngineBridgeForTesting(bridge)
        AdBlockController.setCoreAttachedForTesting(true)
        AdBlockController.prepareForStart(FakeAppContext(tempFolder.root), enabled = false)
        assertEquals(listOf("enabled:false"), bridge.policyCalls)
        assertEquals(0, bridge.loadListsCalls)
        assertTrue(tempFolder.root.listFiles()!!.isEmpty())
    }

    @Test
    fun enginePolicySyncReplacesAndClearsBypassPackagesInOrder() {
        val bridge = FakeEngineBridge(isAvailable = true)
        AdBlockController.setEngineBridgeForTesting(bridge)

        AdBlockController.syncEnginePolicy(listOf("com.example.first"), true)
        AdBlockController.syncEnginePolicy(listOf("com.example.second"), true)
        AdBlockController.syncEnginePolicy(emptyList(), true)
        AdBlockController.syncEnginePolicy(emptyList(), false)

        assertEquals(
            listOf(
                "packages:com.example.first",
                "enabled:true",
                "packages:com.example.second",
                "enabled:true",
                "packages:",
                "enabled:true",
                "packages:",
                "enabled:false",
            ),
            bridge.policyCalls,
        )
    }

    @Test
    fun effectiveBypassPackagesAlwaysIncludesSelfOnceSortedAndTrimmed() {
        val result = AdBlockController.effectiveBypassPackages(
            "tr.theyusa.v4war",
            listOf("com.example.app", " tr.theyusa.v4war ", "", "   ", "com.alpha.app"),
        )
        assertEquals(listOf("com.alpha.app", "com.example.app", "tr.theyusa.v4war"), result)
    }
    @Test
    fun `corrupt generation falls back to previous complete generation`() {
        val context = FakeAppContext(tempFolder.root)
        val root = FilterListUpdater.compiledDir(context)
        val old = File(root, "gen-111").apply { mkdirs() }
        val current = File(root, "gen-222").apply { mkdirs() }
        for (dir in listOf(old, current)) {
            FilterListUpdater.compileLists(dir, emptyList(), { error("No list") }, emptyList(), emptyList())
            File(dir, "manifest.json").writeText(FilterListUpdater.writeManifest(dir).toString())
        }
        File(root, "current").writeText("gen-222\ngen-111")
        assertEquals(current, FilterListUpdater.compiledDir(context, verifyDigest = true))
        File(current, FilterListUpdater.AD_DOMAINS_FILE).writeText("corrupt.example\n")
        assertEquals(old, FilterListUpdater.compiledDir(context, verifyDigest = true))
    }

    @Test
    fun `compiled cleanup removes legacy and interrupted generations but preserves rollback sources`() {
        val context = FakeAppContext(tempFolder.root)
        val root = FilterListUpdater.compiledDir(context)
        val old = File(root, "gen-111")
        val current = File(root, "gen-222")
        for (dir in listOf(old, current)) {
            FilterListUpdater.compileLists(dir, emptyList(), { error("No list") }, emptyList(), emptyList())
            File(dir, "source-1.txt").writeText("source.example\n")
            File(dir, "manifest.json").writeText(FilterListUpdater.writeManifest(dir).toString())
        }
        val orphan = File(root, "gen-333").apply { mkdirs() }
        File(orphan, "partial.txt").writeText("interrupted compilation")
        val legacy = File(tempFolder.root, "adblock/compiled").apply { mkdirs() }
        File(legacy, "old.txt").writeText("legacy")
        val raw = FilterListUpdater.rawFileForList(context, 1).apply { writeText("raw.example\n") }
        val pointer = File(root, "current").apply { writeText("gen-222\ngen-111") }

        fun cleanup() = FilterListUpdater.withRuleLock(context) {
            FilterListUpdater.cleanupObsoleteGenerations(context, FilterListUpdater.compiledDir(context, verifyDigest = true))
        }

        pointer.writeText("gen-222\ngen-111\nmalformed")
        cleanup()
        assertTrue(legacy.exists())
        assertTrue(orphan.exists())

        pointer.writeText("gen-222\ngen-111")
        cleanup()
        assertFalse(legacy.exists())
        assertFalse(orphan.exists())
        assertEquals(current, FilterListUpdater.compiledDir(context, verifyDigest = true))
        assertEquals("source.example\n", File(old, "source-1.txt").readText())
        assertEquals("raw.example\n", raw.readText())

        orphan.mkdirs()
        File(current, FilterListUpdater.AD_DOMAINS_FILE).writeText("corrupt.example\n")
        assertEquals(old, FilterListUpdater.compiledDir(context, verifyDigest = true))
        cleanup()
        assertTrue(orphan.exists())

        FilterListUpdater.rollbackRejectedGeneration(context, current.name)
        cleanup()
        assertFalse(current.exists())
        assertFalse(orphan.exists())
        assertEquals(old, FilterListUpdater.compiledDir(context, verifyDigest = true))
    }
}
