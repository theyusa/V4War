package io.nekohasekai.sagernet.database.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EncryptedShareLinkTest {

    @Test
    fun roundTripPreservesPayload() {
        val original = "vless://11111111-2222-3333-4444-555555555555@example.com:443?security=reality&sni=example.com#T%C3%BCrkiye%20%F0%9F%87%B9%F0%9F%87%B7"
        val link = EncryptedShareLink.encrypt(original, "s3cr3t!".toCharArray())
        assertTrue(EncryptedShareLink.isEncryptedLink(link))
        assertFalse(link.contains("example.com"))
        val decrypted = EncryptedShareLink.decrypt(link, "s3cr3t!".toCharArray())
        assertEquals(original, decrypted)
    }

    @Test
    fun wrongPasswordThrowsWrongPasswordException() {
        val link = EncryptedShareLink.encrypt("trojan://pass@host.test:443#Node", "correct".toCharArray())
        try {
            EncryptedShareLink.decrypt(link, "wrong".toCharArray())
            fail("Expected WrongPasswordException")
        } catch (_: EncryptedBackup.WrongPasswordException) {
            // expected
        }
    }

    @Test
    fun detectsSchemeCaseInsensitively() {
        assertTrue(EncryptedShareLink.isEncryptedLink("  V4WENC://abc123  "))
        assertFalse(EncryptedShareLink.isEncryptedLink("vless://abc123"))
    }
}
