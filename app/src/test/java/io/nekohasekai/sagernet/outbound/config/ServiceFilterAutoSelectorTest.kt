package io.nekohasekai.sagernet.outbound.config

import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Http
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceFilterAutoSelectorTest {

    @Test
    fun serviceReachClassifiesAvailablePartialBlockedAndMissing() {
        val doc = JsonInput.parseObject(
            """{"checks":[{"id":"chatgpt","status":"available"},{"id":"youtube","status":"partial"},{"id":"netflix","status":"blocked"}]}"""
        )
        assertEquals(ServiceReach.Reached, ServiceReach.of(doc, listOf("chatgpt", "youtube")))
        assertEquals(ServiceReach.Missed, ServiceReach.of(doc, listOf("chatgpt", "netflix")))
        assertEquals(ServiceReach.Unchecked, ServiceReach.of(doc, listOf("chatgpt", "gemini")))
        assertEquals(ServiceReach.Unchecked, ServiceReach.of(JsonInput.parseObject("""{"error":"timeout"}"""), listOf("chatgpt")))
    }

    @Test
    fun autoSelectorPlannerFiltersMembersByServiceChecks() {
        val okMember = SelectorMember(
            id = 1L,
            outbound = Http().apply { name = "ok"; server = "1.1.1.1"; serverPort = 8080 },
            latency = 50,
            latencyAt = 1000L,
            testCountry = "DE",
            serviceChecks = """{"checks":[{"id":"chatgpt","status":"available"}]}""",
        )
        val blockedMember = SelectorMember(
            id = 2L,
            outbound = Http().apply { name = "blocked"; server = "1.1.1.2"; serverPort = 8080 },
            latency = 40,
            latencyAt = 1000L,
            testCountry = "DE",
            serviceChecks = """{"checks":[{"id":"chatgpt","status":"blocked"}]}""",
        )
        val uncheckedMember = SelectorMember(
            id = 3L,
            outbound = Http().apply { name = "unchecked"; server = "1.1.1.3"; serverPort = 8080 },
            latency = 30,
            latencyAt = 1000L,
            testCountry = "DE",
            serviceChecks = "",
        )
        val group = SelectorGroup(10L, "G", -1L, -1L, null, null, listOf(okMember, blockedMember, uncheckedMember))
        val selector = AutoSelector().apply {
            gids = mutableListOf(10L)
            serviceFilter = mutableListOf("chatgpt")
        }
        val plan = AutoSelectorPlanner(SelectorStore { if (it == 10L) group else null }, clock = { 1000L }).plan(99L, selector)
        assertTrue(plan.ok)
        assertEquals(listOf(1L), plan.build)
        assertTrue(plan.skipped.any { it.first == AutoSelectorSkip.ServiceFilter && it.second == 1 })
        assertTrue(plan.skipped.any { it.first == AutoSelectorSkip.ServiceUnchecked && it.second == 1 })
    }
}
