package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilterCompilerTest {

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
            FilterListEntity(id = 3L, name = "Off", url = "https://c", category = FilterCategory.TRACKERS, enabled = false),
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
            listOf("checkout.example.com", "turkiye.gov.tr", "ziraatbank.com.tr"),
            compiled.whitelistFile.readLines(),
        )
        assertEquals(listOf("good.net"), compiled.customAllowFile.readLines())
        assertEquals(listOf("myblock.net"), compiled.customBlockFile.readLines())
    }
}
