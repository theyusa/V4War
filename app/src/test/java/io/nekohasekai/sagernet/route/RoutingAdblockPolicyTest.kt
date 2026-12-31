package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.database.RouteRuleEntity
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.ui.route.RouteJson
import org.junit.Assert.*
import org.junit.Test

class RoutingAdblockPolicyTest {
    @Test
    fun defaultsAndPersistence() {
        assertEquals("", RoutingAdblockPolicy.compile(RouteProfile(), false))
        assertTrue(JsonInput.parseObject(RoutingAdblockPolicy.compile(null, true)).bool("selected_only"))
        val rule = RouteRule().apply {
            adblock_policy = RoutingAdblockPolicy.APPLY
            domain_suffix.add("example.org")
        }
        RoutingAdblockPolicy.ensureId(rule)
        val restored = RouteRuleEntity.of(1, 0, rule).toModel()
        assertEquals(rule.adblock_rule_id, restored.adblock_rule_id)
        assertEquals(rule.adblock_policy, RouteJson.ruleFromJson(RouteJson.ruleToJson(restored)).adblock_policy)
        assertEquals(RoutingAdblockPolicy.INHERIT, RouteJson.ruleFromJson("{}").adblock_policy)
    }

    @Test
    fun onlyEmittedRulesParticipateAndUnsupportedMatchesAreRejected() {
        val route = RouteProfile().apply {
            rules.add(RouteRule().apply { port.add("443") })
            rules.add(RouteRule().apply { disabled = true; adblock_policy = RoutingAdblockPolicy.BYPASS })
            rules.add(RouteRule().apply { adblock_policy = RoutingAdblockPolicy.APPLY; package_name.add("com.example") })
        }
        val rules = JsonInput.parseObject(RoutingAdblockPolicy.compile(route, true)).array("rules")
            .filterIsInstance<JsonObject>()
        assertEquals(listOf("inherit", "apply"), rules.map { it.string("mode") })
        assertFalse(rules.first().contains("port"))
        assertEquals("", RoutingAdblockPolicy.compile(route, false, listOf(0)))
        route.rules.last().port.add("443")
        assertFalse(RoutingAdblockPolicy.supports(route.rules.last()))
        assertThrows(IllegalArgumentException::class.java) { RoutingAdblockPolicy.compile(route, true) }
    }
}
