package io.nekohasekai.sagernet.adblock

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdBlockControllerTest {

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
}
