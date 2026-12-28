package io.nekohasekai.sagernet.utils.toolbox

import org.junit.Assert.assertEquals
import org.junit.Test

class SniDomainListTest {
    @Test fun normalizesAndDeduplicatesInOrder() {
        assertEquals(listOf("example.org", "example.net", "example.com"),
            SniDomainList.parse("Example.org,\nhttps://example.net/path?q=1; example.org.  example.com"))
        assertEquals(emptyList<String>(), SniDomainList.parse(" , ; "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadLabels() { SniDomainList.parse("example.org\nbad..domain") }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCredentials() { SniDomainList.parse("https://user:password@example.org") }
}
