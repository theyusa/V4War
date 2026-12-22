package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.common.IpListEntry
import io.nekohasekai.sagernet.outbound.common.IpListStore
import io.nekohasekai.sagernet.outbound.common.ResolverSource
import io.nekohasekai.sagernet.utils.toolbox.ResolverScannerEngine
import io.nekohasekai.sagernet.utils.toolbox.WarpEndpointScanner
import io.nekohasekai.sagernet.utils.toolbox.WarpScanMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class BundledRuleSetsAndIpListTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun bundledRuleSets_assetPathAndTagDiscovery() {
        assertEquals("rulesets/geoip-tr.srs", BundledRuleSets.assetPath("geoip-tr"))
        assertEquals("rulesets/geoip-tr.srs", BundledRuleSets.assetPath("geoip-tr.srs"))
        val tags = BundledRuleSets.tagsFromAssets(listOf("geoip-tr.srs", "geosite-ads.SRS", "readme.txt", ".srs"))
        assertEquals(setOf("geoip-tr", "geosite-ads"), tags)
    }

    @Test
    fun bundledRuleSets_materializeIfMissing_writesAtomicallyAndSkipsNonEmpty() {
        val target = File(temp.root, "cache/geoip-tr.srs")
        var opened = 0
        assertFalse(BundledRuleSets.materializeIfMissing(target) { null })
        assertTrue(
            BundledRuleSets.materializeIfMissing(target) {
                opened++
                ByteArrayInputStream(byteArrayOf(0x53, 0x52, 0x53, 1))
            }
        )
        assertEquals(1, opened)
        assertEquals(4L, target.length())

        // Second call must reuse existing file without reopening asset.
        assertTrue(
            BundledRuleSets.materializeIfMissing(target) {
                opened++
                ByteArrayInputStream(byteArrayOf(9, 9))
            }
        )
        assertEquals(1, opened)
    }

    @Test
    fun ipListStore_roundTripAndResolveLines() {
        val parsed = IpListStore.parseEntries(
            """
            # sample resolvers
            1.1.1.1, 8.8.8.8; 1.1.1.1
            162.159.198.1:443 # masque anchor
            """.trimIndent()
        )
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "162.159.198.1:443"), parsed)

        val original = listOf(
            IpListEntry(id = 7, name = "CF WARP", entries = parsed, sourceUrl = "https://example.com/ips.txt", updatedAtMs = 12345L)
        )
        val restored = IpListStore.fromJson(IpListStore.toJson(original))
        assertEquals(original, restored)

        val source = ResolverSource(lines = listOf("# comment", "9.9.9.9", "1.1.1.1"), ipListId = 7)
        assertEquals(
            listOf("9.9.9.9", "1.1.1.1", "8.8.8.8", "162.159.198.1:443"),
            IpListStore.resolveLines(source, restored),
        )
    }

    @Test
    fun scanners_loadFromIpListAndFilterCloudflareNodes() {
        val entry = IpListEntry(
            id = 1,
            name = "Mixed",
            entries = listOf("162.159.198.1:443", "188.114.96.5:2408", "10.0.0.1:443", "1.1.1.1"),
        )
        val warpCandidates = WarpEndpointScanner.candidatesFromIpList(entry, WarpScanMode.MASQUE)
        val cfOnly = WarpEndpointScanner.filterCloudflareNodes(warpCandidates)
        assertEquals(listOf("162.159.198.1:443", "188.114.96.5:2408"), cfOnly.map { it.endpoint })

        val resolvers = ResolverScannerEngine.expandFromIpList(
            IpListEntry(id = 2, name = "DNS", entries = listOf("1.1.1.1", "8.8.8.8"))
        )
        assertEquals(listOf("1.1.1.1:53", "8.8.8.8:53"), resolvers)
    }
}
