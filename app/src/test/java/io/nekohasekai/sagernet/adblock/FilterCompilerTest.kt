package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilterCompilerTest {

    @Test
    fun progressIncludesOnlyActiveListsAndFinalMerge() {
        val lists = (1L..3L).map {
            FilterListEntity(id = it, name = "Test$it", url = "https://example.org/$it",
                category = FilterCategory.ADS, enabled = it != 2L)
        }
        val steps = mutableListOf<Pair<Int, Int>>()
        val raw = tempFolder.newFile().apply { writeText("||example.org^\n") }
        FilterListUpdater.compileLists(tempFolder.newFolder(), lists, { raw }, emptyList(), emptyList(),
            onList = { index, count, _ -> steps.add(index to count) })
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), steps)
    }

    @Test
    fun overlappingSubscriptionsKeepIndependentSecurityExceptions() {
        val lists = listOf(FilterCategory.ADS, FilterCategory.PRIVACY, FilterCategory.REGIONAL, FilterCategory.SECURITY)
            .mapIndexed { i, category ->
                FilterListEntity(id = i + 1L, name = "List$i", url = "https://example.org/$i", category = category)
            }
        val raw = tempFolder.newFile().apply {
            writeText("||shared.example^\n0.0.0.0 shared.example\n@@||ok.shared.example^\n")
        }
        val dir = tempFolder.newFolder()
        val compiled = FilterListUpdater.compileLists(dir, lists.reversed(), { raw },
            emptyList(), emptyList(), dohBypassDomains = listOf("shared.example"))
        assertEquals(listOf("shared.example"), compiled.adFile.readLines())
        assertEquals(listOf("@@||ok.shared.example^"), compiled.whitelistFile.readLines())
        assertEquals(lists.take(3).map { it.name }, FilterListUpdater.sourcesForRule(dir, "shared.example", false))
        assertEquals(1, compiled.securityCount)
        assertEquals(null, FilterListUpdater.securityMatch(compiled.securityFile, "ok.shared.example"))
        assertEquals("shared.example", FilterListUpdater.securityMatch(compiled.securityFile, "shared.example"))
        val sources = org.json.JSONObject(File(dir, "sources.json").readText())
        for (id in 1..3) assertEquals(0, sources.getJSONObject(id.toString()).getInt("uniqueContribution"))
        assertEquals(2, sources.getJSONObject("4").getInt("uniqueContribution"))
    }

    private fun locateAdblockAsset(name: String): File {
        val candidates = listOf(
            File("src/main/assets/adblock/$name"),
            File("app/src/main/assets/adblock/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate asset $name from ${File(".").absolutePath}")
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `compiles deduplicated category files custom rules and whitelist`() {
        val rawDir = tempFolder.newFolder("raw")
        val compiledDir = tempFolder.newFolder("compiled")

        val adFileRaw = File(rawDir, "list_1.txt").apply {
            writeText(
                """
                0.0.0.0 ads.example.com
                ||tracker.example.com^
                ||ads.example.com^
                @@||checkout.example.com^
                """.trimIndent(),
            )
        }
        val secFileRaw = File(rawDir, "list_2.txt").apply {
            writeText(
                """
                ||phishing.bad.org^
                0.0.0.0 malware.bad.org
                ||phishing.bad.org^
                """.trimIndent(),
            )
        }
        val disabledFileRaw = File(rawDir, "list_3.txt").apply {
            writeText("||disabled.list.org^\n")
        }

        val lists = listOf(
            FilterListEntity(id = 1L, name = "Ads", url = "https://a", category = FilterCategory.ADS, enabled = true),
            FilterListEntity(id = 2L, name = "Sec", url = "https://b", category = FilterCategory.SECURITY, enabled = true),
            FilterListEntity(id = 3L, name = "Off", url = "https://c", category = FilterCategory.PRIVACY, enabled = false),
        )
        val rawFiles = mapOf(1L to adFileRaw, 2L to secFileRaw, 3L to disabledFileRaw)

        val customRules = listOf(
            CustomRuleEntity(id = 1L, pattern = "||myblock.net^", type = CustomRuleType.BLOCK, enabled = true),
            CustomRuleEntity(id = 2L, pattern = "*.myblock.net", type = CustomRuleType.BLOCK, enabled = true),
            CustomRuleEntity(id = 3L, pattern = "@@||good.net^", type = CustomRuleType.ALLOW, enabled = true),
            CustomRuleEntity(id = 4L, pattern = "||disabled.custom.net^", type = CustomRuleType.BLOCK, enabled = false),
        )
        val whitelist = listOf("turkiye.gov.tr", "ziraatbank.com.tr", "turkiye.gov.tr")

        val compiled = FilterListUpdater.compileLists(
            compiledDirectory = compiledDir,
            enabledLists = lists,
            rawFileProvider = { rawFiles.getValue(it.id) },
            customRules = customRules,
            whitelistDomains = whitelist,
        )

        assertEquals(2, compiled.adCount)
        assertEquals(2, compiled.securityCount)
        assertEquals(3, compiled.whitelistCount)
        assertEquals(1, compiled.customAllowCount)
        assertEquals(1, compiled.customBlockCount)

        assertEquals(listOf("ads.example.com", "tracker.example.com"), compiled.adFile.readLines())
        assertEquals(listOf("malware.bad.org", "phishing.bad.org"), compiled.securityFile.readLines())
        assertEquals(
            listOf("@@||checkout.example.com^", "turkiye.gov.tr", "ziraatbank.com.tr"),
            compiled.whitelistFile.readLines(),
        )
        assertEquals(listOf("good.net"), compiled.customAllowFile.readLines())
        assertEquals(listOf("myblock.net"), compiled.customBlockFile.readLines())
    }

    @Test
    fun `merges baseline ads and doh bypass domains when remote lists are empty`() {
        val rawDir = tempFolder.newFolder("raw_fallback")
        val compiledDir = tempFolder.newFolder("compiled_fallback")

        val dohDomains = FilterParser.parseFile(locateAdblockAsset("blocklist_doh.txt")).blockDomains
        val baselineDomains = FilterParser.parseFile(locateAdblockAsset("baseline_ads.txt")).blockDomains
        assertTrue("dns.google" in dohDomains)
        assertTrue("cloudflare-dns.com" in dohDomains)
        assertTrue("adtago.s3.amazonaws.com" in baselineDomains)
        assertTrue("pagead2.googlesyndication.com" in baselineDomains)

        val compiledEmptyRemote = FilterListUpdater.compileLists(
            compiledDirectory = compiledDir,
            enabledLists = emptyList(),
            rawFileProvider = { File(rawDir, "missing.txt") },
            customRules = emptyList(),
            whitelistDomains = emptyList(),
            dohBypassDomains = dohDomains,
            baselineAdsDomains = baselineDomains,
        )
        val mergedLines = compiledEmptyRemote.adFile.readLines().toSet()
        assertTrue("adtago.s3.amazonaws.com" in mergedLines)
        assertTrue("dns.google" in mergedLines)

        // When remote lists are populated, baseline fallback is skipped while DoH block remains merged.
        val rawRemote = File(rawDir, "list_1.txt").apply { writeText("remote-ad.example.com\n") }
        val compiledWithRemote = FilterListUpdater.compileLists(
            compiledDirectory = compiledDir,
            enabledLists = listOf(
                FilterListEntity(id = 1L, name = "Remote", url = "https://r", category = FilterCategory.ADS, enabled = true),
            ),
            rawFileProvider = { rawRemote },
            customRules = emptyList(),
            whitelistDomains = emptyList(),
            dohBypassDomains = dohDomains,
            baselineAdsDomains = listOf("fallback-only.example.org"),
        )
        val linesWithRemote = compiledWithRemote.adFile.readLines().toSet()
        assertTrue("remote-ad.example.com" in linesWithRemote)
        assertTrue("dns.google" in linesWithRemote)
        assertFalse("fallback-only.example.org" in linesWithRemote)
    }
    @Test
    fun `source contribution is independent of list order and important rules survive compilation`() {
        val first = tempFolder.newFile("first.txt").apply {
            writeText("||shared.example^\n||first.example^\$important\n")
        }
        val second = tempFolder.newFile("second.txt").apply {
            writeText("||shared.example^\n@@||allowed.example^\$important\n")
        }
        val lists = listOf(
            FilterListEntity(id = 1, name = "First", url = "https://a", category = FilterCategory.ADS),
            FilterListEntity(id = 2, name = "Second", url = "https://b", category = FilterCategory.ADS),
        )
        val output = tempFolder.newFolder("sources")
        val result = FilterListUpdater.compileLists(output, lists.reversed(),
            { if (it.id == 1L) first else second }, emptyList(), emptyList())
        val sources = org.json.JSONObject(File(output, "sources.json").readText())
        assertEquals(1, sources.getJSONObject("1").getInt("uniqueContribution"))
        assertEquals(1, sources.getJSONObject("2").getInt("uniqueContribution"))
        assertEquals(listOf("First", "Second"), FilterListUpdater.sourcesForRule(output, "shared.example", false))
        assertTrue("||first.example^\$important" in result.whitelistFile.readLines())
        assertTrue("@@||allowed.example^\$important" in result.whitelistFile.readLines())
    }
    @Test
    fun `security exception remains scoped to its own source`() {
        val first = tempFolder.newFile("security-one.txt").apply {
            writeText("||example.org^\n@@||safe.example.org^\n")
        }
        val second = tempFolder.newFile("security-two.txt").apply { writeText("||bad.safe.example.org^\n") }
        val lists = listOf(
            FilterListEntity(id = 1, name = "One", url = "https://a", category = FilterCategory.SECURITY),
            FilterListEntity(id = 2, name = "Two", url = "https://b", category = FilterCategory.SECURITY),
        )
        val compiled = FilterListUpdater.compileLists(tempFolder.newFolder("scoped"), lists,
            { if (it.id == 1L) first else second }, emptyList(), emptyList())
        assertEquals(null, FilterListUpdater.securityMatch(compiled.securityFile, "safe.example.org"))
        assertEquals("bad.safe.example.org", FilterListUpdater.securityMatch(compiled.securityFile, "bad.safe.example.org"))
        assertEquals("example.org", FilterListUpdater.securityMatch(compiled.securityFile, "other.example.org"))
    }
}
