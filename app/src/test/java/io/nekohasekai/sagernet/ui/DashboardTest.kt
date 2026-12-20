package io.nekohasekai.sagernet.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardTest {
    private val defaults = linkedMapOf("cpu" to 2, "network" to 3, "status" to 6)

    @Test fun countOnlyDistinctInstalledApps() {
        val installed = setOf("one", "two")
        assertEquals(1, AppSelection.installedCount(" one \none\nremoved\n", installed))
        assertEquals(0, AppSelection.installedCount("removed\n ", installed))
    }

    @Test fun restorePreservesOrderWidthAndVisibility() {
        val saved = listOf(HomeLayout.Tile("status", 6), HomeLayout.Tile("network", 4, false), HomeLayout.Tile("cpu", 3))
        val restored = HomeLayout.decode(HomeLayout.encode(saved), defaults)
        assertEquals(saved, restored)
        assertEquals(listOf("status", "cpu"), HomeLayout.rows(restored).flatten().map { it.key })
    }

    @Test fun staleLayoutKeepsControlsAndAddsMissingCards() {
        val tiles = HomeLayout.decode("obsolete:2,status:1:false,status:3,network:2", defaults)
        assertEquals(listOf("status", "network", "cpu"), tiles.map { it.key })
        assertTrue(tiles.first().visible)
        assertEquals(listOf(6, 2, 2), tiles.map { it.width })
    }

    @Test fun moveAndResizePreserveHiddenCardsAndCycleWidths() {
        val draft = HomeLayout.decode("cpu:2:false", defaults).toMutableList()
        HomeLayout.move(draft, "network", "status")
        assertEquals(listOf("status", "network"), HomeLayout.rows(draft).flatten().map { it.key })
        HomeLayout.move(draft, "cpu", "status")
        assertEquals("cpu", draft.first().key)
        val network = draft.last()
        for (width in listOf(4, 2, 3)) {
            HomeLayout.resize(network)
            assertEquals(width, network.width)
        }
    }

    @Test fun legacySpeedUsesTheSameFourWidthsAndRemovedCardsStayGone() {
        val speed = HomeLayout.decode("split:3:true,speed:6:true:true,peak:3:true", mapOf("speed" to 3)).single()
        assertEquals(6, speed.width)
        for (width in listOf(2, 3, 4, 6)) {
            HomeLayout.resize(speed)
            assertEquals(width, speed.width)
        }
    }

    @Test fun compactCardsRestoreOldFullWidthsWithoutChangingVisibilityOrOrder() {
        val keys = listOf("usage", "apps", "smart", "share", "route", "network", "dns", "access")
        val defaults = keys.associateWith { 6 }
        val saved = keys.joinToString(",") { "$it:6:${it != "apps"}" }
        val tiles = HomeLayout.decode(saved, defaults)
        assertEquals(keys, tiles.map { it.key })
        assertEquals(listOf(4, 4, 4, 4, 4, 4, 4, 6), tiles.map { it.width })
        assertTrue(!tiles[1].visible)
        tiles.dropLast(1).forEach { tile ->
            for (width in listOf(2, 3, 4)) {
                HomeLayout.resize(tile)
                assertEquals(width, tile.width)
            }
        }
        assertEquals(tiles, HomeLayout.decode(HomeLayout.encode(tiles), defaults))
    }

    @Test fun toolsStartHiddenAndKeepChosenSizeAndOrder() {
        val defaults = linkedMapOf("status" to 6, "tool_ping" to 3, "tool_lookup" to 3)
        val tiles = HomeLayout.decode("tool_ping:6:true,status:6:true", defaults)
        assertEquals(listOf("tool_ping", "status"), tiles.filter { it.visible }.map { it.key })
        assertEquals(4, tiles.first().width)
        HomeLayout.resize(tiles.first())
        assertEquals(2, tiles.first().width)
        assertEquals(tiles, HomeLayout.decode(HomeLayout.encode(tiles), defaults))
    }

    @Test fun quickToolTargetsAreSingleHosts() {
        assertEquals("cloudflare.com", homeToolHost(" cloudflare.com. "))
        assertEquals("1.1.1.1", homeToolHost("1.1.1.1"))
        for (input in listOf("", "-c", "host name", "https://example.com/", "1.2.3.999", "host:443", "a..b")) {
            assertEquals(null, homeToolHost(input))
        }
    }

    @Test fun summarySkipsMissingSamples() {
        val series = io.nekohasekai.sagernet.bg.LiveSeries(6, 4)
        series.push(1, floatArrayOf(100f, 100f, 100f, 100f))
        series.push(20_000, floatArrayOf(4f, 1f, 2f, 1f))
        series.push(30_000, floatArrayOf(0f, 4f, 4f, 2f))
        series.push(40_000, floatArrayOf(Float.NaN, 4f, 4f, 2f))
        assertEquals(2.0 to 4.0, HomeRates.summary(series, 0, 70_000))
        assertEquals(null, HomeRates.summary(series, 0, 110_000))
    }

    @Test fun rowsWrapWithoutReordering() {
        val tiles = listOf(2, 2, 2, 3, 6, 3, 3).mapIndexed { i, w -> HomeLayout.Tile(i.toString(), w) }
        val rows = HomeLayout.rows(tiles)
        assertEquals(listOf(3, 1, 1, 2), rows.map { it.size })
        assertEquals(tiles.map { it.key }, rows.flatten().map { it.key })
        assertTrue(rows.all { row -> row.sumOf { it.width } <= 6 })
        assertEquals(tiles, rows.flatten())
        val single = HomeLayout.Tile("cpu", 2)
        assertEquals(2, HomeLayout.rows(listOf(single)).single().single().width)
    }

    @Test fun insertionPreservesChosenSizes() {
        val tiles = mutableListOf(HomeLayout.Tile("cpu", 2), HomeLayout.Tile("speed", 6), HomeLayout.Tile("ram", 4))
        HomeLayout.insert(tiles, "ram", "cpu", true)
        assertEquals(listOf(2, 4, 6), HomeLayout.rows(tiles).flatten().map { it.width })
        assertEquals(tiles, HomeLayout.decode(HomeLayout.encode(tiles), tiles.associate { it.key to 3 }))
    }

    @Test fun insertionUsesBothSidesOfATargetAndPreservesHiddenCards() {
        val draft = listOf("a", "hidden", "b", "c").map { HomeLayout.Tile(it, 2, it != "hidden") }.toMutableList()
        HomeLayout.insert(draft, "a", "c", false)
        assertEquals(listOf("b", "a", "c"), draft.filter { it.visible }.map { it.key })
        HomeLayout.insert(draft, "c", "b", false)
        assertEquals(listOf("c", "b", "a"), draft.filter { it.visible }.map { it.key })
        HomeLayout.insert(draft, "c", "a", true)
        assertEquals(listOf("b", "a", "c"), draft.filter { it.visible }.map { it.key })
        assertEquals("hidden", draft.single { !it.visible }.key)
    }
}
