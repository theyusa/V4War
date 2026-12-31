package io.nekohasekai.sagernet.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleSetProgressTest {
    @Test fun onlyRemoteBinarySetsAreAnnouncedAsSrs() {
        val json = """{"route":{"rule_set":[
            {"type":"remote","tag":"geoip","format":"binary"},
            {"type":"remote","tag":"geosite","url":"https://example.org/item.srs?rev=3"},
            {"type":"remote","tag":"json","format":"source"},
            {"type":"local","tag":"local","format":"binary"}
        ]}}"""
        val sets = io.nekohasekai.sagernet.bg.proto.DeferredRuleSets
        assertEquals(listOf("geoip", "geosite"), sets.remoteTags(json, binaryOnly = true))
        assertEquals(listOf("geoip", "geosite", "json"), sets.remoteTags(json))
    }

    @Test fun onlyActiveSafeTagsReachTheUi() {
        val tags = listOf("geoip-tr", "invalid?tag")
        fun parse(tag: String) = RuleSetProgress.downloadTag("router: updating rule-set $tag from URL: https://example.org/path", tags)
        assertEquals("geoip-tr", parse("geoip-tr"))
        assertNull(parse("other"))
        assertNull(parse("invalid?tag"))
        assertNull(RuleSetProgress.downloadTag("restored geoip-tr", tags))
    }
}
