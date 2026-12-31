package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader

class FilterParserTest {
    @Test
    fun badfilterOnlyCancelsAnchoredRulesAndRespectsImportance() {
        val parsed = FilterParser.parseLines(sequenceOf(
            "0.0.0.0 blocked.example # \$badfilter",
            "plain.example\$badfilter",
            "plain.example",
            "||ads.example^\$important",
            "||ads.example^\$Important, BADFILTER",
            "||ads.example^",
            "@@||safe.example^\$BADFILTER",
            "@@||safe.example^",
        ))
        assertEquals(setOf("blocked.example", "plain.example", "ads.example"), parsed.blockDomains)
        assertTrue(parsed.importantBlocks.isEmpty())
        assertTrue(parsed.allowDomains.isEmpty())
    }


    @Test
    fun `parses hosts lines and ignores localhost and comments`() {
        val input = """
            # Comment line
            ! Adblock comment
            [Adblock Plus 2.0]
            127.0.0.1 localhost
            127.0.0.1 localhost.localdomain
            ::1 ip6-localhost
            0.0.0.0 0.0.0.0
            0.0.0.0 ads.example.com # inline comment
            127.0.0.1 tracker.example.org analytics.example.org
            ::1 telemetry.example.net
        """.trimIndent()

        val parsed = FilterParser.parseStream(BufferedReader(StringReader(input)))
        assertEquals(
            setOf("ads.example.com", "tracker.example.org", "analytics.example.org", "telemetry.example.net"),
            parsed.blockDomains,
        )
        assertTrue(parsed.allowDomains.isEmpty())
    }

    @Test
    fun `parses adblock plus rules and exceptions`() {
        val input = """
            ||adservice.google.com^
            ||doubleclick.net^${'$'}important
            @@||safe.ads.example.com^
            @@||bank.com.tr^${'$'}important
            ||example.com/banner.js
            ||example.com^${'$'}dnsrewrite=1.2.3.4
            ||example.com^${'$'}badfilter
            example.com##.ad-banner
            /regex-ad-\d+/
        """.trimIndent()

        val parsed = FilterParser.parseStream(BufferedReader(StringReader(input)))
        assertEquals(setOf("adservice.google.com", "doubleclick.net"), parsed.blockDomains)
        assertEquals(setOf("safe.ads.example.com", "bank.com.tr"), parsed.allowDomains)
    }

    @Test
    fun `parses plain and wildcard domains while rejecting IPs and invalid labels`() {
        val input = """
            *.pixel.facebook.com
            Metrics.Example.COM.
            192.168.1.1
            notadomain
            -bad-.com
        """.trimIndent()

        val parsed = FilterParser.parseStream(BufferedReader(StringReader(input)))
        assertEquals(setOf("pixel.facebook.com", "metrics.example.com"), parsed.blockDomains)
    }

    @Test
    fun `parses custom rule variants accurately`() {
        val blockAbp = FilterParser.parseCustomRule("||Ads.Tracker.COM^", CustomRuleType.BLOCK)
        assertNotNull(blockAbp)
        assertEquals("||ads.tracker.com^", blockAbp!!.canonicalPattern)
        assertEquals("ads.tracker.com", blockAbp.domain)
        assertEquals(CustomRuleType.BLOCK, blockAbp.type)

        val allowAbp = FilterParser.parseCustomRule("@@||Allow.Site.org^", CustomRuleType.BLOCK)
        assertNotNull(allowAbp)
        assertEquals("@@||allow.site.org^", allowAbp!!.canonicalPattern)
        assertEquals("allow.site.org", allowAbp.domain)
        assertEquals(CustomRuleType.ALLOW, allowAbp.type)

        val wildcard = FilterParser.parseCustomRule("*.cdn.ads.io", CustomRuleType.BLOCK)
        assertNotNull(wildcard)
        assertEquals("*.cdn.ads.io", wildcard!!.canonicalPattern)
        assertEquals("cdn.ads.io", wildcard.domain)
        assertEquals(CustomRuleType.BLOCK, wildcard.type)

        val plain = FilterParser.parseCustomRule("plain.domain.net", CustomRuleType.ALLOW)
        assertNotNull(plain)
        assertEquals("plain.domain.net", plain!!.canonicalPattern)
        assertEquals(CustomRuleType.ALLOW, plain.type)

        assertNull(FilterParser.parseCustomRule("http://bad/path", CustomRuleType.BLOCK))
        assertNull(FilterParser.parseCustomRule("invalid domain with spaces", CustomRuleType.BLOCK))
        assertFalse(FilterParser.normalizeDomain("127.0.0.1") != null)
    }
    @Test
    fun `counts compatible lines and retains importance without widening document rules`() {
        val parsed = FilterParser.parseLines(sequenceOf(
            "\uFEFF! ignored",
            "||example.org^\$important",
            "||example.org^\$important",
            "@@||safe.example.org^\$important",
            "@@||bank.example.org^\$document",
            "||example.com",
            "||example.net^\$all",
            "example.com##.banner",
            "0.0.0.0 a.example.net b.example.net",
            "b\u00fccher.example",
        ))
        assertEquals(setOf("example.org"), parsed.importantBlocks)
        assertEquals(setOf("safe.example.org"), parsed.importantAllows)
        assertFalse("bank.example.org" in parsed.allowDomains)
        assertFalse("example.com" in parsed.blockDomains)
        assertTrue("xn--bcher-kva.example" in parsed.blockDomains)
        assertEquals(9, parsed.dataLines)
        assertEquals(6, parsed.supportedLines)
        assertEquals(1, parsed.duplicateRules)
        assertEquals(3, parsed.skipped.values.sum())
    }
}
