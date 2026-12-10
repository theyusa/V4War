package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `default_filters json is valid and contains all required categories and locale-aware passthrough`() {
        val jsonText = locateDefaultFiltersAsset().readText(Charsets.UTF_8)
        val configTr = FilterListSeeder.parseSeedConfig(jsonText, languageCode = "tr")

        assertEquals("Expected all 103 blockads-android built-in filter lists", 103, configTr.filters.size)
        val categories = configTr.filters.map { it.category }.toSet()
        assertTrue(FilterCategory.ADS in categories)
        assertTrue(FilterCategory.PRIVACY in categories)
        assertTrue(FilterCategory.SECURITY in categories)
        assertTrue(FilterCategory.ANNOYANCES in categories)
        assertTrue(FilterCategory.SOCIAL in categories)
        assertTrue(FilterCategory.REGIONAL in categories)
        assertTrue(FilterCategory.OTHER in categories)

        // Verify legacy TRACKERS string maps safely to PRIVACY for backward compatibility.
        assertEquals(FilterCategory.PRIVACY, AdBlockConverters().toFilterCategory("TRACKERS"))

        val uniqueUrls = configTr.filters.map { it.url }.toSet()
        assertEquals("Filter URLs must be unique", configTr.filters.size, uniqueUrls.size)
        configTr.filters.forEach { list ->
            assertTrue(list.isBuiltIn)
            assertTrue("Filter URL must be HTTPS: ${list.url}", list.url.startsWith("https://"))
            assertTrue(list.name.isNotBlank())
        }

        assertTrue("Expected Turkish + global curated passthrough whitelist", configTr.whitelist.size >= 20)
        val domainsTr = configTr.whitelist.map { it.domain }.toSet()
        assertTrue("turkiye.gov.tr" in domainsTr)
        assertTrue("ziraatbank.com.tr" in domainsTr)
        assertTrue("iyzico.com" in domainsTr)
        assertTrue("stripe.com" in domainsTr)
        configTr.whitelist.forEach { entry ->
            assertTrue(entry.isCuratedPassthrough)
            assertTrue(entry.enabled)
        }

        val configEn = FilterListSeeder.parseSeedConfig(jsonText, languageCode = "en")
        val domainsEn = configEn.whitelist.map { it.domain }.toSet()
        assertTrue("stripe.com" in domainsEn)
        assertTrue("paypal.com" in domainsEn)
        assertTrue("accounts.google.com" in domainsEn)
        assertFalse("e-Devlet must not be seeded for English locale", "turkiye.gov.tr" in domainsEn)
        assertFalse("edevlet.gov.tr" in domainsEn)
        assertFalse("ziraatbank.com.tr" in domainsEn)
        assertTrue("turkiye.gov.tr" in configEn.excludedCuratedDomains)
    }
}
