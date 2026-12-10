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

    private class FakeEngineBridge(
        override val isAvailable: Boolean,
    ) : AdBlockEngineBridge {
        var setEnabledCalls = 0
        var loadListsCalls = 0
        var clearStatsCalls = 0

        override fun setEnabled(enabled: Boolean) {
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
}
