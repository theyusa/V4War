package io.nekohasekai.sagernet.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleSetsAndCatalogTest {

    @Test
    fun ruleSets_isUrl_acceptsOnlyHttpSrsUrls() {
        assertTrue(RuleSets.isUrl("https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-ads.srs"))
        assertTrue(RuleSets.isUrl("http://example.com/rules/custom.srs"))
        assertFalse(RuleSets.isUrl("geosite-ads"))
        assertFalse(RuleSets.isUrl("ftp://example.com/geosite-ads.srs"))
        assertFalse(RuleSets.isUrl("https://example.com/rules.json"))
    }

    @Test
    fun ruleSets_tagFor_keepsNamesAndHashesUrlsStably() {
        assertEquals("geoip-tr", RuleSets.tagFor("geoip-tr"))
        val url = "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-tr.srs"
        val tag1 = RuleSets.tagFor(url)
        val tag2 = RuleSets.tagFor("  $url  ")
        assertEquals(tag1, tag2)
        assertTrue(tag1.startsWith("geoip-tr-srs-"))
        assertNotEquals(tag1, RuleSets.tagFor(url.replace("geoip-tr", "geoip-us")))
    }

    @Test
    fun ruleSets_mirrorLink_rewritesRawGitHubOnly() {
        val raw = "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-tr.srs"
        assertEquals(raw, RuleSets.mirrorLink(raw, RuleSets.MIRROR_GITHUB))
        assertEquals(
            "https://fastly.jsdelivr.net/gh/SagerNet/sing-geoip@rule-set/geoip-tr.srs",
            RuleSets.mirrorLink(raw, RuleSets.MIRROR_FASTLY),
        )
        assertEquals(
            "https://cdn.jsdelivr.net/gh/SagerNet/sing-geoip@rule-set/geoip-tr.srs",
            RuleSets.mirrorLink(raw, RuleSets.MIRROR_CDN),
        )
        val nonGithub = "https://example.com/repo/geoip-tr.srs"
        assertEquals(nonGithub, RuleSets.mirrorLink(nonGithub, RuleSets.MIRROR_FASTLY))
    }

    @Test
    fun ruleSetCatalog_parseAndSearch_ranksExactPrefixContains() {
        val header = """
            static const QList<QPair<QString, QString>> ruleSetList = {
                {"my-geoip-tr", "https://example.com/my-geoip-tr.srs"},
                {"geoip-tr-plus", "https://example.com/geoip-tr-plus.srs"},
                {"geoip-tr", "https://example.com/geoip-tr.srs"},
                {"geoip-tr", "https://example.com/duplicate-ignored.srs"},
                {"geosite-openai", "https://example.com/geosite-openai.srs"},
            };
        """.trimIndent()
        val catalog = RuleSetCatalog.parseSrsList(header)
        assertEquals(4, catalog.size)
        assertEquals("https://example.com/geoip-tr.srs", catalog.urlOf("geoip-tr"))

        val results = catalog.search("geoip-tr", 10).map { it.first }
        assertEquals(listOf("geoip-tr", "geoip-tr-plus", "my-geoip-tr"), results)
    }

    @Test
    fun routeProfile_appendSimpleAddressRules_parsesMultilineAndDelimiters() {
        val catalog = RuleSetCatalog(listOf("geoip-tr" to "https://example.com/geoip-tr.srs"))
        val profile = RouteProfile.defaultProfile()
        val raw = """
            # Turkish direct routing rules
            domain:Example.COM, suffix:Example.ORG;
            
            ip:1.1.1.1/32
            ruleset:geoip-tr
            invalid-entry-no-colon
            unknown:foo
        """.trimIndent()

        val result = profile.appendSimpleAddressRules(raw, OutboundIds.DIRECT, catalog)
        assertEquals(4, result.added)
        assertEquals(listOf("invalid-entry-no-colon", "unknown:foo"), result.rejected)

        val rule = profile.rules.first { it.type == RuleType.SIMPLE_ADDRESS_BYPASS.id }
        assertEquals(listOf("example.com"), rule.domain)
        assertEquals(listOf("example.org"), rule.domain_suffix)
        assertEquals(listOf("1.1.1.1/32"), rule.ip_cidr)
        assertEquals(listOf("geoip-tr"), rule.rule_set)
    }
}
