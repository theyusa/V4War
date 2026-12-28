package io.nekohasekai.sagernet.ui.route

import io.nekohasekai.sagernet.route.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class RoutePresetsTest {
    private val catalog = RuleSetCatalog(listOf("geoip-tr", "geoip-private", "geosite-youtube",
        "geoip-zz", "geoip-de").map { it to "https://example.org/$it.srs" })

    @Test fun countriesRequireCatalogAndIsoCode() {
        val rows = RoutePresets.sets(catalog, true, Locale.GERMANY)
        assertEquals(listOf("geoip-de", "geoip-tr · .tr"), rows.map { it.detail })
        assertEquals(listOf("🇩🇪", "🇹🇷"), rows.map { it.badgeText })
        assertTrue(RoutePresets.sets(RuleSetCatalog(emptyList()), true, Locale.US).isEmpty())
        val rule = RoutePresets.draft(rows.first(), OutboundIds.DIRECT)
        assertEquals(listOf("geoip-de"), rule.rule_set)
        assertTrue(rule.toConfigJson("direct").toCompact().contains("geoip-de"))
        assertEquals(OutboundIds.DIRECT, rule.outbound_id)
    }

    @Test fun countriesPinActiveLanguageInsteadOfHardcodingTurkey() {
        val multi = RuleSetCatalog(listOf("geoip-tr", "geoip-us", "geoip-de").map { it to "https://example.org/$it.srs" })
        val enRows = RoutePresets.sets(multi, true, Locale.forLanguageTag("en"))
        assertEquals("geoip-us", enRows.first().detail)
        val trRows = RoutePresets.sets(multi, true, Locale.forLanguageTag("tr"))
        assertEquals("geoip-tr · .tr", trRows.first().detail)
    }

    @Test fun serviceAndAppHaveSeparateMatchers() {
        val service = RoutePresets.sets(catalog, false, Locale.US).single()
        assertEquals("geosite-youtube", service.detail)
        assertEquals("", service.badgeText)
        assertTrue(service.rule.package_name.isEmpty())
        val app = RoutePresets.app("Test", listOf("org.example.app", "org.example.app"))
        val blocked = RoutePresets.draft(app, OutboundIds.BLOCK)
        assertEquals("reject", blocked.effectiveAction())
        assertEquals(listOf("org.example.app"), blocked.package_name)
        assertTrue(blocked.toConfigJson(null).toCompact().contains("package_name"))
        assertTrue(blocked.rule_set.isEmpty())
        assertEquals("route", app.rule.action)
    }

    @Test fun sameMatchDoesNotOverwriteExistingDisabledRulesOrDns() {
        val option = RoutePresets.app("Apps", listOf("org.example.b", "org.example.a"))
        val p = RouteProfile()
        val dns = RouteRule().apply { action = "hijack-dns"; protocol = "dns" }
        val original = RoutePresets.draft(option, OutboundIds.BLOCK).apply {
            disabled = true
            package_name.reverse()
        }
        p.rules.addAll(listOf(dns, original))
        val next = RoutePresets.draft(option, OutboundIds.PROXY)
        assertSame(original, RoutePresets.conflict(p, next))
        assertEquals(listOf(dns, original), p.rules)
        assertTrue(original.disabled)
        assertEquals(OutboundIds.PROXY, p.default_outbound_id)
        next.network = "tcp"
        assertNull(RoutePresets.conflict(p, next))
    }

    @Test fun protectsManagedProfiles() {
        assertTrue(RoutePresets.editable(RouteProfile()))
        assertFalse(RoutePresets.editable(RouteProfile().apply { source_gid = 4 }))
        assertFalse(RoutePresets.editable(RouteProfile().apply { is_raw = true }))
        assertFalse(RoutePresets.editable(RouteProfile().apply { is_remote = true }))
        assertFalse(RoutePresets.editable(RouteProfile().apply { prevent_modifications = true }))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyAppSelectionCannotCreateCatchAll() {
        RoutePresets.draft(RoutePresets.app("No apps", emptyList()), OutboundIds.DIRECT)
    }
}
