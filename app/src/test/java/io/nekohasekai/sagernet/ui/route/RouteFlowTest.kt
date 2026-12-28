package io.nekohasekai.sagernet.ui.route

import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteRule
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteFlowTest {
    private fun rule(id: Long, action: String = "route") = RouteRule().apply {
        outbound_id = id
        this.action = action
    }

    @Test fun preservesOrderAndSkipsDisabledRules() {
        val p = RouteProfile()
        p.rules.add(rule(OutboundIds.DIRECT).apply { disabled = true })
        p.rules.add(rule(OutboundIds.PROXY))
        p.rules.add(rule(OutboundIds.WARP_BYPASS))
        p.rules.add(rule(OutboundIds.PROXY))
        val groups = p.flowGroups()
        assertEquals(setOf(FlowExit.PROXY, FlowExit.WARP), groups.keys)
        assertEquals(listOf(1, 3), groups.getValue(FlowExit.PROXY).map { it.index })
        assertEquals(3, groups.values.sumOf { it.size })
    }

    @Test fun actionOverridesStoredOutbound() {
        assertEquals(FlowExit.BLOCK, rule(OutboundIds.BLOCK).flowExit())
        assertEquals(FlowExit.BLOCK, rule(OutboundIds.DIRECT, "reject").flowExit())
        assertEquals(FlowExit.DIRECT, rule(OutboundIds.DIRECT).flowExit())
        assertEquals(FlowExit.OTHER, rule(OutboundIds.HIJACK_DNS).flowExit())
        assertEquals(FlowExit.OTHER, rule(OutboundIds.DIRECT, "sniff").flowExit())
        assertEquals(FlowExit.OTHER, rule(75).flowExit())
    }

    @Test fun fallbackDoesNotCreateAnExtraRule() {
        assertEquals(0, RouteProfile().flowGroups().size)
    }
}
