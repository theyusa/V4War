package io.nekohasekai.sagernet.route

import org.junit.Assert.*
import org.junit.Test

class RouteShareJsonTest {
    private fun parse(text: String) = RouteShare.fromShareInput(text, { null }, RuleEnv())

    @Test fun readsNamedProfile() {
        val imported = parse("""{"kind":"throne-route-profile","name":"Home","rules":[{"action":"hijack-dns","protocol":["dns"]}]}""")
        assertFalse(imported.legacyArray)
        assertEquals("Home", imported.profile?.name)
        assertEquals("hijack-dns", imported.profile?.rules?.single()?.effectiveAction())
    }

    @Test fun readsLegacyRulesAsDraft() {
        val imported = parse("""[{"action":"hijack-dns","protocol":["dns"]}]""")
        assertTrue(imported.legacyArray)
        assertEquals(1, imported.profile?.rules?.size)
    }

    @Test fun rejectsRawAndUnrelatedObjects() {
        assertNull(parse("""{"kind":"throne-route-profile","raw":true}""").profile)
        assertNull(parse("""{"route":{"rules":[]}}""").profile)
    }
}
