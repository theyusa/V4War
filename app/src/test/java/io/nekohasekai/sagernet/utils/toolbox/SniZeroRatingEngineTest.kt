package io.nekohasekai.sagernet.utils.toolbox

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SniZeroRatingEngineTest {
    @Test
    fun certificateQueryUsesRegistrableDomain() {
        assertEquals("example.co.uk", SniZeroRatingEngine.certificateDomain("www.Example.co.uk."))
        assertNull(SniZeroRatingEngine.certificateDomain("127.0.0.1"))
        assertNull(SniZeroRatingEngine.certificateDomain("localhost"))
        assertNull(SniZeroRatingEngine.certificateDomain("co.uk"))
    }

    @Test
    fun certificateNamesStayWithinDomainAndIncludeLaterRecords() {
        val records = JSONArray()
        repeat(150) { records.put(JSONObject().put("name_value", "*.EXAMPLE.com\notherexample.com")) }
        records.put(JSONObject().put("name_value", "example.com\nwww.example.com\nother.org"))
        val result = SniZeroRatingEngine.parseCertificates("example.com", records, 42)
        assertEquals(151, result.certCount)
        assertEquals(listOf("example.com", "www.example.com"), result.hostnames)
    }

    @Test
    fun customHeadersPreserveValuesAndRejectUnsafeOverrides() {
        val headers = SniZeroRatingEngine.requestHeaders("X-Test: a:b\n\nX-Test: c")
        assertEquals(listOf("a:b", "c"), headers.values("x-test"))
        for (bad in listOf("Missing", "Bad name: a", "Host: other.example", "Transfer-Encoding: chunked")) {
            check(runCatching { SniZeroRatingEngine.requestHeaders(bad) }.isFailure)
        }
    }

    @Test
    fun urlsPreservePathAndExplicitPorts() {
        assertEquals("https://example.org:8443/a?b=2", SniZeroRatingEngine.targetUrl("example.org/a?b=2", 8443).toString())
        assertEquals("http://example.org:8080/a", SniZeroRatingEngine.targetUrl("http://example.org:8080/a", 443).toString())
        assertNull(SniZeroRatingEngine.targetUrl("https://user:secret@example.org", 443))
    }

    @Test
    fun linksIncludeProtocolRelativeAndEscapedHosts() {
        val body = """//assets.example.org/a https:\/\/img.example.org\/x https://example.org/"""
        val links = listOf("Link" to "<https://assets.example.org/a>")
        assertEquals(listOf("assets.example.org", "img.example.org"), SniZeroRatingEngine.pageHosts("example.org", body, links))
    }

    @Test
    fun certSpotterReadsDnsNameArrays() {
        val records = JSONArray().put(JSONObject().put("dns_names", JSONArray().put("*.example.org").put("other.org")))
        val result = SniZeroRatingEngine.parseCertificates("example.org", records, 10, useCertSpotter = true)
        assertEquals(listOf("example.org"), result.hostnames)
        assertEquals(1, result.certCount)
    }
}
