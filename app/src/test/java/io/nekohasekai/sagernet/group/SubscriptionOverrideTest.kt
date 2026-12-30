package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.database.SubscriptionOptions
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.common.XrayReality
import io.nekohasekai.sagernet.outbound.common.XrayTls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionOverrideTest {

    @Test
    fun subscriptionOptionsOverrideRoundTrip() {
        val defaults = SubscriptionOptions()
        assertEquals("{}", defaults.toJsonString())

        val customized = SubscriptionOptions(
            overrideTlsFragment = true,
            overrideUtls = "chrome",
            overrideRemoteDns = "https://1.1.1.1/dns-query",
        )
        val parsed = SubscriptionOptions.parse(customized.toJsonString())
        assertEquals(true, parsed.overrideTlsFragment)
        assertEquals("chrome", parsed.overrideUtls)
        assertEquals("https://1.1.1.1/dns-query", parsed.overrideRemoteDns)
        assertEquals("Fragment ✓ · uTLS: chrome · DNS", parsed.overrideSummary())
        assertEquals("", defaults.overrideSummary())
        assertTrue(defaults.sameFilters(customized))

        val forcedOff = SubscriptionOptions.parse(
            SubscriptionOptions(overrideTlsFragment = false).toJsonString()
        )
        assertEquals(false, forcedOff.overrideTlsFragment)
        assertEquals("", forcedOff.overrideUtls)
        assertEquals("", forcedOff.overrideRemoteDns)
    }

    @Test
    fun buildContextOverridesForceFragmentAndUtlsOnSingBoxTls() {
        val tls = Tls().apply {
            enabled = true
            server_name = "example.com"
            fragment = false
            fragment_unspecified = false
            utls.enabled = true
            utls.fingerPrint = "firefox"
        }

        val forcedOn = BuildContext.DEFAULT.withOverrides(tlsFragment = true, utls = "chrome")
        assertTrue(tls.fragmentEffectivelyOn(forcedOn))
        val utlsJson = tls.utls.build(forcedOn)
        assertTrue(utlsJson.bool("enabled"))
        assertEquals("chrome", utlsJson.string("fingerprint"))

        tls.fragment = true
        val forcedOff = BuildContext.DEFAULT.withOverrides(tlsFragment = false, utls = "unsafe")
        assertFalse(tls.fragmentEffectivelyOn(forcedOff))
        assertTrue(tls.utls.build(forcedOff).isEmpty())
    }

    @Test
    fun buildContextOverridesForceUtlsOnXrayTlsAndReality() {
        val xrayTls = XrayTls().apply { fingerprint = "firefox" }
        val xrayReality = XrayReality().apply { fingerprint = "ios" }
        val ctx = BuildContext.DEFAULT.withOverrides(utls = "safari")

        assertEquals("safari", xrayTls.build(ctx).string("fingerprint"))
        assertEquals("safari", xrayReality.build(ctx).string("fingerprint"))

        val defaultCtx = BuildContext.DEFAULT.withOverrides()
        assertNull(defaultCtx.forceFragmentOverride)
        assertFalse(defaultCtx.forceUtlsFingerprint)
        assertEquals("firefox", xrayTls.build(defaultCtx).string("fingerprint"))
    }
}
