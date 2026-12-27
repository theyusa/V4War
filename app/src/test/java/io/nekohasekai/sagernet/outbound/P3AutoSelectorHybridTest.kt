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
import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.ui.selectorCheckSpec
import io.nekohasekai.sagernet.ui.AutoSelectorTexts
import io.nekohasekai.sagernet.ui.AutoSelectorStatusLine
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner

class P3AutoSelectorHybridTest {

    private fun buildWithPin(pinnedId: Long, configure: AutoSelector.() -> Unit = {}): Pair<JsonObject, AutoSelectorBuild> {
        val nodeA = Socks().apply { name = "NodeA"; server = "198.51.100.1"; serverPort = 1080 }
        val nodeB = Socks().apply { name = "NodeB"; server = "198.51.100.2"; serverPort = 1080 }
        val selector = AutoSelector().apply {
            name = "Auto"
            gids = mutableListOf(10L)
            pinnedID = pinnedId
            intervalSec = 300
            toleranceMs = 50
            interruptOnSwitch = true
            configure()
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
    fun individuallySelectedProfilesConstrainTheBuiltAutomaticPool() {
        val (root, build) = buildWithPin(-1L) { includedProfileIds = mutableListOf(102L, 102L, 999L) }
        assertEquals(listOf(102L), build.memberIds)
        val outbounds = root.array("outbounds").mapNotNull { it as? JsonObject }
        val urlTest = outbounds.single { it.string("tag") == AutoSelectorBuild.urlTestTag(build.groupTag) }
        val selector = outbounds.single { it.string("tag") == build.groupTag }
        assertEquals(listOf(build.tagOf(102L)), urlTest.array("outbounds").map { it.toString() })
        assertEquals(AutoSelectorBuild.urlTestTag(build.groupTag), selector.string("default"))
    }

    @Test
    fun restrictedMembershipRoundTripsAndNeverExpandsAfterMembersDisappear() {
        val node = Socks().apply { name = "Node"; server = "198.51.100.1"; serverPort = 1080 }
        val store = SelectorStore { gid ->
            if (gid == 10L) SelectorGroup(10L, "Pool", -1L, -1L, null, null, listOf(
                SelectorMember(101L, node, 20, 1000L, "DE"),
                SelectorMember(102L, node, 30, 1000L, "DE"),
            )) else null
        }
        val planner = AutoSelectorPlanner(store, clock = { 1010L })
        val selector = AutoSelector().apply { gids = mutableListOf(10L) }
        assertEquals(listOf(101L, 102L), planner.rankingCandidates(1L, selector))
        assertTrue(!selector.exportToJson().contains("included_profile_ids"))
        selector.includedProfileIds = mutableListOf(102L, 102L, 0L)
        val restored = AutoSelector().apply { parseFromJson(selector.exportToJson()) }
        assertEquals(listOf(102L), restored.includedProfileIds)
        assertEquals(listOf(102L), planner.rankingCandidates(1L, restored))
        assertEquals(listOf(102L), selectorCheckSpec(1L, restored, planner).profileIds.toList())
        for (ids in listOf(mutableListOf<Long>(), mutableListOf(999L))) {
            restored.includedProfileIds = ids
            assertTrue(!planner.plan(1L, restored).ok)
            assertTrue(planner.rankingCandidates(1L, restored).isEmpty())
        }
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
    fun smartConnectPrefersActualSelectionThenVisibleGroup() {
        val first = ProxyEntity(id = 4L, groupId = 1L, type = "autoselector")
        val second = ProxyEntity(id = 9L, groupId = 2L, type = "autoselector")
        val selectors = listOf(first, second)
        assertEquals(4L, AutoSelectorStatusLine.targetFor(selectors, 4L, 2L)?.id)
        assertEquals(9L, AutoSelectorStatusLine.targetFor(selectors, 12L, 2L)?.id)
        assertEquals(null, AutoSelectorStatusLine.targetFor(emptyList(), 12L, 2L))
    }

    @Test
    fun pickerMarksOnlyTheActualSelectionAndDoesNotReconnectIt() {
        val current = AutoSelectorTexts.choice(id = 5, selectedId = 5, viewedId = 5)
        assertTrue(current.selected && !current.activate && !current.open)
        val preview = AutoSelectorTexts.choice(id = 6, selectedId = 5, viewedId = 6)
        assertTrue(!preview.selected && preview.activate && !preview.open)
        val backToSelected = AutoSelectorTexts.choice(id = 5, selectedId = 5, viewedId = 6)
        assertTrue(backToSelected.selected && !backToSelected.activate && backToSelected.open)
        val other = AutoSelectorTexts.choice(id = 7, selectedId = 5, viewedId = 6)
        assertTrue(!other.selected && other.activate && other.open)
    }

    @Test
    fun compactSelectorNamesKeepCustomNamesAndHideRepeatedLabels() {
        assertEquals("Smart Connect", AutoSelector().displayType())
        for (prefix in listOf("Smart Connect", "Auto Connect", "Otomatik seçici")) {
            assertEquals("Berlin · 1", AutoSelectorTexts.shortName("$prefix · Berlin · 1"))
        }
        assertEquals("Work · Berlin", AutoSelectorTexts.shortName("Work · Berlin"))
        assertEquals("Smart Connect", AutoSelectorTexts.shortName("Smart Connect"))
    }

    @Test
    fun offlineCheckUsesCurrentFiltersAndRetriesFailuresBeforeFirstConnection() {
        val selector = AutoSelector().apply {
            gids = mutableListOf(10L)
            countryFilter = "DE"
            testURL = "https://example.org/check"
            excludeUnavailable = true
        }
        fun member(id: Long, country: String, latency: Int) = SelectorMember(
            id, Socks().apply { name = "Node$id"; server = "198.51.100.$id"; serverPort = 1080 },
            latency = latency, latencyAt = 1000L, testCountry = country,
        )
        val store = SelectorStore { gid ->
            SelectorGroup(gid, "Pool", -1L, -1L, null, null, listOf(
                member(11L, "DE", 40), member(12L, "DE", -1), member(13L, "NL", 10),
            ))
        }
        val planner = AutoSelectorPlanner(store, clock = { 1010L })
        val spec = selectorCheckSpec(1L, selector, planner)
        assertEquals(TestSpec.KIND_URL, spec.kind)
        assertTrue(!spec.testCurrent)
        assertTrue(!spec.allowAutoClear)
        assertEquals(selector.testURL, spec.url)
        assertEquals(setOf(11L, 12L), spec.profileIds.toSet())
        assertTrue(selector.excludeUnavailable)
        assertTrue(selector.lastBuilt.isEmpty())
        selector.countryFilter = "FR"
        assertTrue(selectorCheckSpec(1L, selector, planner).profileIds.isEmpty())
    }

    @Test
    fun switchingOptionsMatchTheActiveMode() {
        fun group(mode: String, hold: Boolean): JsonObject {
            val (root, _) = buildWithPin(-1L) {
                urltestMode = mode
                toleranceHold = hold
                balancerPool = 2
            }
            return root.array("outbounds").filterIsInstance<JsonObject>().first { it.string("type") == "urltest" }
        }

        val fastest = group("fastest", false)
        assertEquals("50", fastest["tolerance"].toString())
        assertTrue(!fastest.contains("balancer"))
        assertEquals(false, group("fastest", true)["tolerance"])

        val balanced = group("balancer", true)
        assertTrue(balanced.contains("balancer"))
        assertTrue(!balanced.contains("tolerance"))

        val failover = group("failover", false)
        assertTrue(!failover.contains("balancer"))
        assertTrue(!failover.contains("tolerance"))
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
