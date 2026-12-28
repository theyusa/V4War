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
    fun regionalPresetsBundleOfflineTldsAndGeositeForIranChinaRussiaTurkey() {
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

        assertEquals(listOf("geoip-ir", "geosite-ir"), byCode.getValue("IR").rule.rule_set)
        assertEquals(listOf(".ir"), byCode.getValue("IR").rule.domain_suffix)

        assertEquals(listOf("geoip-cn", "geosite-cn"), byCode.getValue("CN").rule.rule_set)
        assertEquals(listOf(".cn"), byCode.getValue("CN").rule.domain_suffix)

        assertEquals(listOf("geoip-ru", "geosite-ru"), byCode.getValue("RU").rule.rule_set)
        assertEquals(listOf(".ru", ".xn--p1ai"), byCode.getValue("RU").rule.domain_suffix)

        assertEquals(listOf("geoip-tr", "geosite-tr"), byCode.getValue("TR").rule.rule_set)
        assertEquals(listOf(".tr"), byCode.getValue("TR").rule.domain_suffix)
    }

    @Test
    fun xrayGeoProvidersIncludeFDeghyIran() {
        assertTrue(XrayGeoAssets.PROVIDERS.any { it.name == "FDeghy (Iran)" && it.geoip.contains("FDeghy/Iran-v2ray-rules") })
    }
}
