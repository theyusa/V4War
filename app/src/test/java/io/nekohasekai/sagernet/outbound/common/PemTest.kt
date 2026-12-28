package io.nekohasekai.sagernet.outbound.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PemTest {

    @Test
    fun extractsOnlyCertificatesOrFirstPrivateKeyFromMixedPemWithBomAndCrlf() {
        val cert1 = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----"
        val cert2 = "-----BEGIN CERTIFICATE-----\nBBBB\n-----END CERTIFICATE-----"
        val key1 = "-----BEGIN PRIVATE KEY-----\nCCCC\n-----END PRIVATE KEY-----"
        val key2 = "-----BEGIN RSA PRIVATE KEY-----\nDDDD\n-----END RSA PRIVATE KEY-----"
        val combined = "\uFEFF$cert1\r\n\r\n$key1\r\n$cert2\r\n$key2\r\n"

        val certs = Pem.fromFile(combined.toByteArray(Charsets.UTF_8), Pem.Kind.Certificate)
        assertEquals("$cert1\n$cert2", certs)
        assertFalse(certs.contains("PRIVATE KEY"))

        val key = Pem.fromFile(combined.toByteArray(Charsets.UTF_8), Pem.Kind.PrivateKey)
        assertEquals(key1, key)
        assertFalse(key.contains("CERTIFICATE"))
        assertFalse(key.contains("DDDD"))
    }

    @Test
    fun rejectsEmptyAndOversizedFilesAndWrapsDerOpenSshKey() {
        assertEquals("", Pem.fromFile(ByteArray(0), Pem.Kind.Certificate))
        assertEquals("", Pem.fromFile(ByteArray(Pem.MAX_FILE_SIZE + 1), Pem.Kind.Certificate))

        val openSsh = "openssh-key-v1\u0000payload".toByteArray(Charsets.ISO_8859_1)
        assertEquals("OPENSSH PRIVATE KEY", Pem.privateKeyType(openSsh))
        val wrapped = Pem.fromFile(openSsh, Pem.Kind.PrivateKey)
        assertTrue(wrapped.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----\n"))
        assertTrue(wrapped.endsWith("\n-----END OPENSSH PRIVATE KEY-----"))
    }

    @Test
    fun detectsPkcs8DerPrivateKeyAndRejectsGarbage() {
        val pkcs8 = byteArrayOf(0x30, 0x09, 0x02, 0x01, 0x00, 0x30, 0x00, 0x04, 0x02, 0x01, 0x02)
        assertEquals("PRIVATE KEY", Pem.privateKeyType(pkcs8))
        assertEquals("", Pem.fromFile("not a certificate".toByteArray(), Pem.Kind.Certificate))
        assertEquals("", Pem.fromFile("not a key".toByteArray(), Pem.Kind.PrivateKey))
    }
}
