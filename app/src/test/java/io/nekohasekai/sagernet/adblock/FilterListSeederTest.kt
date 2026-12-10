package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilterListSeederTest {

    private fun locateDefaultFiltersAsset(): File {
        val candidates = listOf(
            File("src/main/assets/adblock/default_filters.json"),
            File("app/src/main/assets/adblock/default_filters.json"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate default_filters.json from ${File(".").absolutePath}")
    }

    @Test
    fun `default_filters json is valid and contains all required categories and passthrough whitelist`() {
        val jsonText = locateDefaultFiltersAsset().readText(Charsets.UTF_8)
        val config = FilterListSeeder.parseSeedConfig(jsonText)

        assertEquals("Expected all 103 blockads-android built-in filter lists", 103, config.filters.size)
        val categories = config.filters.map { it.category }.toSet()
        assertTrue(FilterCategory.ADS in categories)
        assertTrue(FilterCategory.PRIVACY in categories)
        assertTrue(FilterCategory.SECURITY in categories)
        assertTrue(FilterCategory.ANNOYANCES in categories)
        assertTrue(FilterCategory.SOCIAL in categories)
        assertTrue(FilterCategory.REGIONAL in categories)
        assertTrue(FilterCategory.OTHER in categories)

        // Verify legacy TRACKERS string maps safely to PRIVACY for backward compatibility.
        assertEquals(FilterCategory.PRIVACY, AdBlockConverters().toFilterCategory("TRACKERS"))

        val uniqueUrls = config.filters.map { it.url }.toSet()
        assertEquals("Filter URLs must be unique", config.filters.size, uniqueUrls.size)
        config.filters.forEach { list ->
            assertTrue(list.isBuiltIn)
            assertTrue("Filter URL must be HTTPS: ${list.url}", list.url.startsWith("https://"))
            assertTrue(list.name.isNotBlank())
        }

        assertTrue("Expected curated passthrough whitelist", config.whitelist.size >= 20)
        val domains = config.whitelist.map { it.domain }.toSet()
        assertTrue("turkiye.gov.tr" in domains)
        assertTrue("ziraatbank.com.tr" in domains)
        assertTrue("iyzico.com" in domains)
        config.whitelist.forEach { entry ->
            assertTrue(entry.isCuratedPassthrough)
            assertTrue(entry.enabled)
        }
    }
}
