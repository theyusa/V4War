package io.nekohasekai.sagernet.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnPackagePolicyTest {

    @Test
    fun blankIncludeDoesNotBecomeAllApplications() {
        assertEquals(
            VpnPackagePolicy.Decision.Rejected(VpnPackagePolicy.RejectReason.NO_USABLE_INCLUDED_PACKAGE),
            VpnPackagePolicy.decide(listOf("  "), emptyList()),
        )
    }

    @Test
    fun validIncludeListIsAcceptedAfterNormalization() {
        val decision = VpnPackagePolicy.decide(
            include = listOf(" com.example.mail ", "com.example.mail", "com.example.maps"),
            exclude = emptyList(),
        )

        assertEquals(
            VpnPackagePolicy.Decision.Include(listOf("com.example.mail", "com.example.maps")),
            decision,
        )
        assertEquals(
            listOf("com.example.mail", "com.example.maps"),
            VpnPackagePolicy.packagesForBuilder(decision, "io.nekohasekai.sagernet", hasActivePlugins = false),
        )
        assertNull(VpnPackagePolicy.includeRejectReason(2))
        assertTrue(
            VpnPackagePolicy.shouldIncludeOwnPackage(
                decision,
                ownPackageName = "io.nekohasekai.sagernet",
                hasActivePlugins = false,
                keepSelf = true,
            )
        )
        assertFalse(
            VpnPackagePolicy.shouldIncludeOwnPackage(
                decision,
                ownPackageName = "io.nekohasekai.sagernet",
                hasActivePlugins = true,
                keepSelf = true,
            )
        )
    }

    @Test
    fun includeListWithNoInstalledPackageIsRejected() {
        val decision = VpnPackagePolicy.decide(listOf("com.example.removed"), emptyList())

        assertTrue(decision is VpnPackagePolicy.Decision.Include)
        assertEquals(
            VpnPackagePolicy.RejectReason.NO_USABLE_INCLUDED_PACKAGE,
            VpnPackagePolicy.includeRejectReason(0),
        )
    }

    @Test
    fun pluginOnlySelfIncludeIsRejected() {
        val decision = VpnPackagePolicy.decide(listOf("io.nekohasekai.sagernet"), emptyList())
        val packages = VpnPackagePolicy.packagesForBuilder(
            decision,
            ownPackageName = "io.nekohasekai.sagernet",
            hasActivePlugins = true,
        )

        assertTrue(packages.isEmpty())
        assertEquals(
            VpnPackagePolicy.RejectReason.NO_USABLE_INCLUDED_PACKAGE,
            VpnPackagePolicy.includeRejectReason(packages.size),
        )
    }

    @Test
    fun pluginSelfAndInstalledPackageKeepOnlyTheInstalledPackage() {
        val decision = VpnPackagePolicy.decide(
            listOf("io.nekohasekai.sagernet", "com.example.browser"),
            emptyList(),
        )

        val packages = VpnPackagePolicy.packagesForBuilder(
            decision,
            ownPackageName = "io.nekohasekai.sagernet",
            hasActivePlugins = true,
        )

        assertEquals(listOf("com.example.browser"), packages)
        assertNull(VpnPackagePolicy.includeRejectReason(packages.size))
    }

    @Test
    fun excludeListWithActivePluginAlsoExcludesSelf() {
        val decision = VpnPackagePolicy.decide(emptyList(), listOf(" com.example.browser "))

        assertEquals(
            VpnPackagePolicy.Decision.Exclude(listOf("com.example.browser")),
            decision,
        )
        assertTrue(VpnPackagePolicy.shouldExcludeOwnPackage(decision, hasActivePlugins = true))
        assertFalse(VpnPackagePolicy.shouldExcludeOwnPackage(decision, hasActivePlugins = false))
    }

    @Test
    fun includeAndExcludeListsAreRejectedTogether() {
        val decision = VpnPackagePolicy.decide(
            include = listOf("com.example.browser"),
            exclude = listOf("com.example.mail"),
        )

        assertEquals(
            VpnPackagePolicy.Decision.Rejected(VpnPackagePolicy.RejectReason.CONFLICTING_LISTS),
            decision,
        )
    }

    @Test
    fun noListsPreserveAllApplicationsMode() {
        val decision = VpnPackagePolicy.decide(emptyList(), emptyList())

        assertEquals(VpnPackagePolicy.Decision.AllApplications, decision)
        assertTrue(VpnPackagePolicy.shouldExcludeOwnPackage(decision, hasActivePlugins = true))
    }

    @Test
    fun switchingFromSelectOnlyToBypassAndAllAppsNeverRetainsOldList() {
        val selected = listOf("org.telegram.messenger", "dev.imranr.obtainium", "com.instagram.android")

        val includeDecision = VpnPackagePolicy.decide(include = selected, exclude = emptyList())
        assertEquals(VpnPackagePolicy.Decision.Include(selected), includeDecision)
        assertEquals(
            selected,
            VpnPackagePolicy.packagesForBuilder(includeDecision, "io.nekohasekai.sagernet", hasActivePlugins = false),
        )

        val bypassDecision = VpnPackagePolicy.decide(include = emptyList(), exclude = selected)
        assertEquals(VpnPackagePolicy.Decision.Exclude(selected), bypassDecision)
        assertTrue(VpnPackagePolicy.packagesForBuilder(bypassDecision, "io.nekohasekai.sagernet", hasActivePlugins = false).isEmpty())

        val allAppsDecision = VpnPackagePolicy.decide(include = emptyList(), exclude = emptyList())
        assertEquals(VpnPackagePolicy.Decision.AllApplications, allAppsDecision)
        assertFalse(VpnPackagePolicy.shouldIncludeOwnPackage(allAppsDecision, "io.nekohasekai.sagernet", hasActivePlugins = false, keepSelf = true))
    }

    @Test
    fun selectOnlyDeduplicatesAndKeepsOwnPackageOutWhenPluginsActive() {
        val decision = VpnPackagePolicy.decide(
            include = listOf("org.telegram.messenger", " org.telegram.messenger ", "io.nekohasekai.sagernet", ""),
            exclude = emptyList(),
        )
        assertEquals(
            VpnPackagePolicy.Decision.Include(listOf("org.telegram.messenger", "io.nekohasekai.sagernet")),
            decision,
        )
        assertEquals(
            listOf("org.telegram.messenger"),
            VpnPackagePolicy.packagesForBuilder(decision, "io.nekohasekai.sagernet", hasActivePlugins = true),
        )
        assertFalse(
            VpnPackagePolicy.shouldIncludeOwnPackage(decision, "io.nekohasekai.sagernet", hasActivePlugins = true, keepSelf = true),
        )
    }
}
