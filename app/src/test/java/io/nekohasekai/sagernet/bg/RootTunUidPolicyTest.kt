package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.bg.root.RootTunOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootTunUidPolicyTest {

    @Test
    fun captureAllCoversRegularAndSandboxUidsAcrossUsers() {
        val result = RootTunOptions.resolveUidSelection(
            hotspotOnly = false,
            includePackages = emptyList(),
            excludePackages = listOf("com.bank.app", "com.missing.app"),
            users = listOf(10, 0, 150, 0),
            ownAppId = 10123,
            resolveAppId = { pkg -> if (pkg == "com.bank.app") 10456 else null },
        )
        assertEquals(
            listOf(10000..29999, 1010000..1029999, 15010000..15029999),
            result.capture,
        )
        assertEquals(
            listOf(10456..10456, 1010456..1010456, 15010456..15010456),
            result.exclude,
        )
        assertEquals(listOf("com.missing.app"), result.missingExclude)
    }

    @Test
    fun includeModeExcludesSelfAndTracksMissingPackages() {
        val result = RootTunOptions.resolveUidSelection(
            hotspotOnly = false,
            includePackages = listOf("org.telegram.messenger", "tr.theyusa.v4war", "com.gone.app"),
            excludePackages = listOf("org.telegram.messenger"),
            users = listOf(0, 10),
            ownAppId = 10123,
            resolveAppId = { pkg ->
                when (pkg) {
                    "org.telegram.messenger" -> 10200
                    "tr.theyusa.v4war" -> 10123
                    else -> null
                }
            },
        )
        assertEquals(listOf(10200..10200, 1010200..1010200), result.capture)
        assertTrue(result.exclude.isEmpty())
        assertEquals(listOf("com.gone.app"), result.missingInclude)
    }

    @Test
    fun includeModeWithOnlyMissingOrSelfYieldsEmptyCapture() {
        val result = RootTunOptions.resolveUidSelection(
            hotspotOnly = false,
            includePackages = listOf("tr.theyusa.v4war", "com.gone.app"),
            excludePackages = emptyList(),
            users = listOf(0),
            ownAppId = 10123,
            resolveAppId = { pkg -> if (pkg == "tr.theyusa.v4war") 10123 else null },
        )
        assertTrue(result.capture.isEmpty())
        assertEquals(listOf("com.gone.app"), result.missingInclude)
    }

    @Test
    fun hotspotOnlyCapturesNoAppUids() {
        val result = RootTunOptions.resolveUidSelection(
            hotspotOnly = true,
            includePackages = listOf("org.telegram.messenger"),
            excludePackages = listOf("com.bank.app"),
            users = listOf(0),
            ownAppId = 10123,
            resolveAppId = { 10200 },
        )
        assertTrue(result.capture.isEmpty())
        assertTrue(result.exclude.isEmpty())
    }
}
