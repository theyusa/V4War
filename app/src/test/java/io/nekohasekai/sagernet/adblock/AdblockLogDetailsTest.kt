package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdblockLogDetailsTest {
    @Test
    fun preservesGenerationRuleAndAppForCnameEvent() {
        val original = AdblockLogDetails("ad", "dns", "com.example", "ads.example", "gen-111", "Example: browser")
        val event = AdblockLogDetails.decode("cname:detail:${original.toJson()}:tracker.ads.example")
        assertEquals(original.copy(cnameTarget = "tracker.ads.example"), event)
        assertEquals(event, AdblockLogDetails.fromJson(event!!.toJson()))
    }

    @Test
    fun readsLegacyCnameAndIgnoresPlainReasons() {
        assertEquals("tracker.example", AdblockLogDetails.decode("cname:ad:tracker.example")?.cnameTarget)
        assertNull(AdblockLogDetails.decode("security"))
        assertNull(AdblockLogDetails.decode("detail:invalid"))
    }
}
