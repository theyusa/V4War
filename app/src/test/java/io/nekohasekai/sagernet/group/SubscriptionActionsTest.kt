package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.database.SubUserInfo
import io.nekohasekai.sagernet.ktx.HttpGetResponse
import io.nekohasekai.sagernet.ktx.withoutDeviceHeaders
import io.nekohasekai.sagernet.outbound.import.LinkedSubscription
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.import.ReportAction
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test

class SubscriptionActionsTest {
    @Test fun providerOnlyDocumentOffersUniqueLinksWithoutLoggingTokens() {
        val result = ProfileImport.parse("""
            proxy-providers:
              one: {Type: http, URL: "https://example.org/p?token=secret"}
              two: {type: http, url: "https://example.org/p?token=secret"}
              local: {type: file, path: ./proxies.yaml}
              invalid: {type: http, url: "file:///etc/example"}
        """.trimIndent())
        assertTrue(result.outbounds.isEmpty())
        val report = result.report()
        assertTrue(report.hasProblems())
        assertFalse(report.text().contains("secret"))
        assertTrue(report.actions.isEmpty())
        report.offerLinkedSubscriptions()
        report.offerLinkedSubscriptions()
        val action = ReportAction.fromJson(ReportAction.toJson(report.actions)).single()
        assertEquals(ReportAction.ADD_SUBSCRIPTIONS, action.kind)
        assertEquals("https://example.org/p?token=secret", action.subscriptions.single().url)
    }

    @Test fun providerCountIsBoundedAndActionsRejectUnexpectedSchemes() {
        val providers = (1..65).joinToString("\n") { "  p$it: {type: http, url: https://example.org/$it}" }
        val report = ProfileImport.parse("proxy-providers:\n$providers").report()
        assertEquals(64, report.linkedSubscriptions.size)
        assertTrue(report.hasErrors())
        report.offerLinkedSubscriptions()
        val encoded = ReportAction.toJson(report.actions)
        assertTrue(ReportAction.fromJson(encoded.replace("https:", "file:")).single().subscriptions.isEmpty())
    }

    @Test fun anchoredProvidersCoexistWithLocalProfiles() {
        val report = ProfileImport.parse("""
            template: &provider
              type: http
              url: https://example.org/list
            proxy-providers:
              remote: *provider
            proxies:
              - {name: Local, type: socks5, server: localhost, port: 1080}
        """.trimIndent())
        assertEquals(1, report.outbounds.size)
        assertEquals("remote", report.report().linkedSubscriptions.single().name)
    }

    @Test fun wrappersAreDecodedOnceAndDoNotImportAsProfiles() {
        val wrapped = "sing-box://import-remote-profile?url=https%3A%2F%2Fexample.org%2Fa%3Fk%3Dabc%252Fdef&name=Test"
        val link = ProfileImport.parse(wrapped).report().linkedSubscriptions.single()
        assertEquals("Test", link.name)
        assertEquals("https://example.org/a?k=abc%2Fdef", link.url)
        assertNull(LinkedSubscription.unwrap("happ://add/file:///tmp/demo"))
        assertNull(LinkedSubscription.fromUrl("test", "https://name:pass@example.org/sub"))
        assertNull(LinkedSubscription.unwrap("v4war://add/https://example.org"))
    }

    @Test fun hwidRefusalDoesNotTreatAnOrdinaryForbiddenResponseAsADeviceLimit() {
        fun response(status: Int, body: String = "", vararg headers: String) =
            SubscriptionFetch.hwidAnswerOf(HttpGetResponse(body.toByteArray(), Headers.headersOf(*headers), "", status))
        assertFalse(response(403, "forbidden").refused())
        assertTrue(response(403, "HWID header required").required())
        assertTrue(response(403, "Device limit reached").limitReached)
        assertTrue(response(200, "", "x-hwid-blocked", "True").refused())
        assertTrue(response(401, "", "x-hwid-active", "true").required())
        assertFalse(response(200, "", "x-hwid-active", "true").refused())
    }

    @Test fun redirectsStripAllDeviceHeadersWithoutDroppingUserAgent() {
        val headers = Headers.headersOf("X-HWID", "id", "x-device-model", "model", "x-device-os", "Android",
            "x-ver-os", "15", "User-Agent", "test")
        val stripped = withoutDeviceHeaders(headers)
        assertEquals(1, stripped.size)
        assertEquals("test", stripped["User-Agent"])
    }

    @Test fun refillSurvivesStorageIndependentlyOfExpiry() {
        for (raw in listOf("1800000000", "1800000000000")) {
            val info = SubscriptionMetadata.read({ if (it == "subscription-refill-date") raw else "" }, "")
            assertTrue(info.valid)
            val restored = SubUserInfo.parse(info.toJsonString())
            assertEquals(1800000000L, restored.refill)
            assertEquals(0L, restored.expire)
        }
        assertEquals(0L, SubUserInfo.parse("{}").refill)
    }
}
