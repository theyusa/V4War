package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.AutoSelectorBuild
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P3AutoSelectorHybridTest {

    private fun buildWithPin(pinnedId: Long): Pair<JsonObject, AutoSelectorBuild> {
        val nodeA = Socks().apply { name = "NodeA"; server = "198.51.100.1"; serverPort = 1080 }
        val nodeB = Socks().apply { name = "NodeB"; server = "198.51.100.2"; serverPort = 1080 }
        val selector = AutoSelector().apply {
            name = "Auto"
            gids = mutableListOf(10L)
            pinnedID = pinnedId
            intervalSec = 300
            toleranceMs = 50
            interruptOnSwitch = true
        }
        val provider = object : ProfileProvider {
            override fun get(id: Long): Outbound? = when (id) {
                1L -> selector
                101L -> nodeA
                102L -> nodeB
                else -> null
            }
        }
        val store = SelectorStore { gid ->
            if (gid == 10L) {
                SelectorGroup(
                    id = 10L,
                    name = "Pool",
                    landingProxyId = -1L,
                    frontProxyId = -1L,
                    landingProxy = null,
                    frontProxy = null,
                    members = listOf(
                        SelectorMember(101L, nodeA, latency = 40, latencyAt = 1000L, testCountry = "DE"),
                        SelectorMember(102L, nodeB, latency = 60, latencyAt = 1000L, testCountry = "NL"),
                    ),
                )
            } else {
                null
            }
        }
        val routing = RoutingInput(
            profile = RouteProfile.defaultProfile(),
            catalog = RuleSetCatalog(emptyList()),
            selectors = store,
        )
        val gen = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = routing,
            clock = { 1010L },
        )
        val generated = gen.build(1L)
        assertTrue("AutoSelector config build failed: ${generated.error}", generated.ok)
        val autoBuild = generated.autoSelector
        assertNotNull(autoBuild)
        return JsonInput.parseObject(generated.coreConfig) to autoBuild!!
    }

    @Test
    fun unpinnedAutoSelectorEmitsHybridSelectorAndUrlTestDefaultingToAuto() {
        val (root, autoBuild) = buildWithPin(-1L)
        assertEquals("proxy", autoBuild.groupTag)
        val autoTag = AutoSelectorBuild.urlTestTag("proxy")
        assertEquals("proxy-auto", autoTag)

        val outbounds = root.array("outbounds").mapNotNull { it as? JsonObject }
        val urlTest = outbounds.firstOrNull { it.string("tag") == autoTag }
        val selector = outbounds.firstOrNull { it.string("tag") == "proxy" }
        assertNotNull("Expected inner urltest outbound", urlTest)
        assertNotNull("Expected outer selector outbound", selector)

        assertEquals("urltest", urlTest!!.string("type"))
        val memberTags = urlTest.array("outbounds").map { it.toString() }
        assertEquals(2, memberTags.size)

        assertEquals("selector", selector!!.string("type"))
        assertEquals(autoTag, selector.string("default"))
        assertTrue(selector.bool("interrupt_exist_connections"))
        val selectorOutbounds = selector.array("outbounds").map { it.toString() }
        assertEquals(listOf(autoTag) + memberTags, selectorOutbounds)
    }

    @Test
    fun pinnedAutoSelectorDefaultsOuterSelectorToPinnedMemberWhileKeepingAutoOption() {
        val (root, autoBuild) = buildWithPin(102L)
        val pinnedTag = autoBuild.tagOf(102L)
        assertNotNull(pinnedTag)
        val autoTag = AutoSelectorBuild.urlTestTag(autoBuild.groupTag)

        val outbounds = root.array("outbounds").mapNotNull { it as? JsonObject }
        val selector = outbounds.first { it.string("tag") == "proxy" }
        assertEquals("selector", selector.string("type"))
        assertEquals(pinnedTag, selector.string("default"))
        assertEquals(autoTag, selector.array("outbounds")[0].toString())
    }

    @Test
    fun missingPinnedMemberFallsBackToAutomaticDefault() {
        val (root, autoBuild) = buildWithPin(999L)
        val autoTag = AutoSelectorBuild.urlTestTag(autoBuild.groupTag)
        val outbounds = root.array("outbounds").mapNotNull { it as? JsonObject }
        val selector = outbounds.first { it.string("tag") == "proxy" }
        assertEquals(autoTag, selector.string("default"))
    }
}
