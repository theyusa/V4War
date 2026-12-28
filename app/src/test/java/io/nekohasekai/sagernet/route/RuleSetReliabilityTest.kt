package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.bg.XrayGeoAssets
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.ui.route.RoutePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class RuleSetReliabilityTest {

    @Test
    fun mirrorLinkRewritesRawGithubAndExistingJsDelivrUrls() {
        val raw = "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/geosite-ir.srs"
        val testingCf = "https://testingcf.jsdelivr.net/gh/Chocolate4U/Iran-sing-box-rules@rule-set/geosite-ir.srs"
        val fastly = "https://fastly.jsdelivr.net/gh/Chocolate4U/Iran-sing-box-rules@rule-set/geosite-ir.srs"

        assertEquals(testingCf, RuleSets.mirrorLink(raw, RuleSets.MIRROR_CLOUDFLARE))
        assertEquals(fastly, RuleSets.mirrorLink(testingCf, RuleSets.MIRROR_FASTLY))
        assertEquals(raw, RuleSets.mirrorLink(testingCf, RuleSets.MIRROR_GITHUB))

        val other = "https://example.com/custom/rules.srs"
        assertEquals(other, RuleSets.mirrorLink(other, RuleSets.MIRROR_FASTLY))
    }

    @Test
    fun mirrorCandidatesStartWithPreferredAndIncludeAllUniqueFallbacks() {
        val raw = "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/geoip-ir.srs"
        val candidates = RuleSets.mirrorCandidates(raw, RuleSets.MIRROR_GCORE)
        assertEquals(6, candidates.size)
        assertEquals(candidates.distinct().size, candidates.size)
        assertTrue(candidates.first().startsWith("https://gcore.jsdelivr.net/gh/"))
        assertTrue(candidates.any { it.startsWith("https://raw.githubusercontent.com/") })
        assertTrue(candidates.any { it.startsWith("https://cdn.jsdelivr.net/gh/") })
    }

    @Test
    fun downloadAfterVpnDefaultsToTrue() {
        assertTrue(SettingsRegistry.RULESET_DOWNLOAD_AFTER_VPN.default)
    }

    @Test
    fun regionalPresetsSplitOfflineTldsAndRuleSetsIntoSeparateRules() {
        val catalog = RuleSetCatalog(
            listOf(
                "geoip-ir" to "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/geoip-ir.srs",
                "geosite-ir" to "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/geosite-ir.srs",
                "geoip-cn" to "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-cn.srs",
                "geosite-cn" to "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-cn.srs",
                "geoip-ru" to "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-ru.srs",
                "geosite-ru" to "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-ru.srs",
                "geoip-tr" to "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-tr.srs",
                "geosite-tr" to "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-tr.srs",
            )
        )
        val options = RoutePresets.sets(catalog, country = true, locale = Locale.ENGLISH)
        val byCode = options.associateBy { it.rule.rule_set.first().substringAfter('-').uppercase(Locale.ROOT) }

        val expectedTlds = mapOf(
            "IR" to listOf(".ir"),
            "CN" to listOf(".cn"),
            "RU" to listOf(".ru", ".xn--p1ai"),
            "TR" to listOf(".tr"),
        )
        for ((code, tlds) in expectedTlds) {
            val rules = RoutePresets.drafts(byCode.getValue(code), OutboundIds.DIRECT)
            assertEquals("Regional preset $code should emit 2 separate rules (offline TLD + geo rule-sets)", 2, rules.size)

            val tldRule = rules[0]
            assertEquals(tlds, tldRule.domain_suffix)
            assertTrue("TLD rule must NOT mix rule_set (would AND in sing-box)", tldRule.rule_set.isEmpty())
            val tldJson = tldRule.toConfigJson("direct")
            assertTrue(tldJson["domain_suffix"] != null)
            assertTrue(tldJson["rule_set"] == null)

            val geoRule = rules[1]
            val lower = code.lowercase(Locale.ROOT)
            assertEquals(listOf("geoip-$lower", "geosite-$lower"), geoRule.rule_set)
            assertTrue("Geo rule must NOT mix domain_suffix (would AND in sing-box)", geoRule.domain_suffix.isEmpty())
            val geoJson = geoRule.toConfigJson("direct")
            assertTrue(geoJson["rule_set"] != null)
            assertTrue(geoJson["domain_suffix"] == null)
        }
    }

    @Test
    fun packageNameAndDomainSuffixInSameRuleEmitFlatAndRuleAndWarn() {
        val combined = RouteRule().apply {
            package_name.add("com.example.browser")
            domain_suffix.add(".ir")
            outbound_id = OutboundIds.DIRECT
        }
        val json = combined.toConfigJson("direct")
        assertTrue(json["package_name"] != null)
        assertTrue(json["domain_suffix"] != null)
        assertEquals(null, json["type"])
        val warnings = combined.validate()
        assertTrue(warnings.any { it.attr == "match_any" && it.severity == io.nekohasekai.sagernet.validation.Severity.Warning })
    }

    @Test
    fun matchAnyEmitsLogicalOrRuleAndClearsAndWarning() {
        val rule = RouteRule().apply {
            name = "Iran OR"
            domain_suffix.add(".ir")
            rule_set.addAll(listOf("geoip-ir", "geosite-ir"))
            package_name.add("com.example.bank")
            match_any = true
            outbound_id = OutboundIds.DIRECT
        }
        val json = rule.toConfigJson("direct")
        assertEquals("logical", json.string("type"))
        assertEquals("or", json.string("mode"))
        assertEquals("route", json.string("action"))
        assertEquals("direct", json.string("outbound"))
        val subRules = json.array("rules")
        assertEquals(3, subRules.size)
        assertTrue(rule.validate().none { it.attr == "match_any" })

        val profile = RouteProfile().apply {
            name = "OR Share"
            rules.add(rule)
        }
        val link = RouteShare.toShareLink(profile) { null }
        val imported = RouteShare.fromShareInput(link, { null }, env = RuleEnv())
        assertTrue(imported.profile!!.rules.single().match_any)
    }

    @Test
    fun networkAndPortDoesNotTriggerTargetAndWarning() {
        val tcp443 = RouteRule().apply {
            network = "tcp"
            port.add("443")
            outbound_id = OutboundIds.PROXY
        }
        assertTrue(tcp443.validate().none { it.attr == "match_any" })
    }

    @Test
    fun xrayGeoProvidersIncludeFDeghyIran() {
        assertTrue(XrayGeoAssets.PROVIDERS.any { it.name == "FDeghy (Iran)" && it.geoip.contains("FDeghy/Iran-v2ray-rules") })
    }

    @Test
    fun prefetcherValidatesSrsMagicAndResolvesEnabledTargetsOnly() {
        val validSrs = byteArrayOf(0x53, 0x52, 0x53, 1, 0x78, 0x9C.toByte())
        val htmlError = "<html>404</html>".toByteArray()
        assertTrue(io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.isValidSrsBytes(validSrs))
        assertTrue(!io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.isValidSrsBytes(htmlError))

        val tmp = java.nio.file.Files.createTempDirectory("v4war-srs-test").toFile()
        try {
            java.io.File(tmp, "geoip-ir.srs").writeBytes(validSrs)
            java.io.File(tmp, "corrupt.srs").writeBytes(htmlError)
            val found = io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.availablePaths(tmp)
            assertEquals(mapOf("geoip-ir" to "rulesets/geoip-ir.srs"), found)
        } finally {
            tmp.deleteRecursively()
        }

        val catalog = RuleSetCatalog(
            listOf("geoip-ir" to "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/geoip-ir.srs")
        )
        val profile = RouteProfile().apply {
            rules.add(RouteRule().apply { rule_set.add("geoip-ir") })
            rules.add(RouteRule().apply {
                disabled = true
                rule_set.add("https://example.com/disabled.srs")
            })
            rules.add(RouteRule().apply { rule_set.add("https://example.com/custom.srs") })
        }
        val targets = io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.resolveTargets(profile, catalog)
        assertEquals(2, targets.size)
        assertEquals("geoip-ir", targets[0].first)
        assertTrue(targets[1].third == "https://example.com/custom.srs")
    }
}
