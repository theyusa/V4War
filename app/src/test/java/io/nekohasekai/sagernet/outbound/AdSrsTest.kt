package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.*
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import org.junit.Assert.*
import org.junit.Test

class AdSrsTest {
    private fun generate(vararg sets: String) = ConfigGenerator(
        ProfileProvider { ByeDpi() },
        GeneratorSettings(
            vpnMode = true,
            adblockSrs = sets.toList(),
            adblockSrsExempt = listOf("org.example.app"),
            prefetchedRuleSetPaths = mapOf("custom" to "rulesets/custom.srs"),
        ),
    ).build(1L)

    @Test fun onlySelectedSetsAreRejected() {
        val result = generate(AdSrs.ALL, AdSrs.ALL_URL, "local:custom", "https://example.org/ads.srs")
        assertTrue(result.error, result.ok)
        val route = JsonInput.parseObject(result.coreConfig).obj("route")
        val sets = route.array("rule_set").filterIsInstance<JsonObject>()
        assertEquals(3, sets.size)
        assertEquals("rulesets/custom.srs", sets.single { it.string("type") == "local" }.string("path"))
        val index = result.routeRuleOrigins.indexOfFirst { it.kind == RouteRuleOriginKind.AD_BLOCK }
        assertTrue(index >= 0)
        val rule = route.array("rules")[index] as JsonObject
        assertEquals("reject", rule.string("action"))
        assertTrue(rule.toCompact().contains("org.example.app"))
        assertTrue(rule.toCompact().contains("ads-local-custom"))
        assertTrue(rule.toCompact().contains(AdSrs.ALL))
    }

    @Test fun defaultsLeaveRoutesAlone() {
        val result = generate()
        assertTrue(result.error, result.ok)
        assertFalse(result.routeRuleOrigins.any { it.kind == RouteRuleOriginKind.AD_BLOCK })
    }

    @Test fun invalidSourcesCannotCreateBroadReject() {
        assertFalse(generate("local:gone").ok)
        assertFalse(generate("local:../other").ok)
        assertFalse(AdSrs.validUrl("https://example.org/index.html"))
        assertFalse(AdSrs.validUrl("https://user@example.org/item.srs"))
        assertFalse(AdSrs.validUrl("file:///tmp/list.srs"))
    }
}
