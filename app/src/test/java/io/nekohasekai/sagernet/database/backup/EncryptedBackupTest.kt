package io.nekohasekai.sagernet.database.backup

import io.nekohasekai.sagernet.outbound.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class EncryptedBackupTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val sqliteHeader = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1)

    private fun sampleContainer(): ByteArray {
        val db = temp.newFile("sample.db").apply { writeBytes(sqliteHeader) }
        val out = ByteArrayOutputStream()
        val meta = ThrBackup.androidMeta(ThrBackup.Parts(profiles = true, settings = true), "3.0.0", "dev-1", "Pixel")
        ThrBackup.write(out, meta, mapOf(ThrBackup.DATABASE to ThrBackup.Payload.FromFile(db)))
        return out.toByteArray()
    }

    @Test
    fun encryptDecryptRoundTrip() {
        val plain = sampleContainer()
        val encOut = ByteArrayOutputStream()
        EncryptedBackup.encrypt(plain, "s3cr3t!".toCharArray(), encOut, iterations = 10_000)
        val cipherBytes = encOut.toByteArray()

        assertTrue(EncryptedBackup.hasMagic(cipherBytes))
        assertTrue(EncryptedBackup.hasAnyBackupMagic(ByteArrayInputStream(cipherBytes)))
        assertTrue(EncryptedBackup.hasAnyBackupMagic(ByteArrayInputStream(plain)))
        assertFalse(EncryptedBackup.hasAnyBackupMagic(ByteArrayInputStream("NOPE".toByteArray())))

        val (kind, pb) = EncryptedBackup.sniff(ByteArrayInputStream(cipherBytes))
        assertEquals(EncryptedBackup.MagicKind.ENCRYPTED_V4WE, kind)

        val decrypted = EncryptedBackup.decrypt(pb, "s3cr3t!".toCharArray())
        assertArrayEquals(plain, decrypted)

        val dbOut = temp.newFile("restored.db").apply { delete() }
        val contents = ThrBackup.read(ByteArrayInputStream(decrypted), dbOut)
        assertEquals("Pixel", contents.deviceName)
        assertArrayEquals(sqliteHeader, dbOut.readBytes())
    }

    @Test
    fun wrongPasswordFailsAuthentication() {
        val encOut = ByteArrayOutputStream()
        EncryptedBackup.encrypt(sampleContainer(), "correct".toCharArray(), encOut, iterations = 10_000)
        try {
            EncryptedBackup.decrypt(ByteArrayInputStream(encOut.toByteArray()), "wrong".toCharArray())
            fail("expected WrongPasswordException")
        } catch (_: EncryptedBackup.WrongPasswordException) {
            // expected
        }
    }

    @Test
    fun tamperedHeaderFailsAad() {
        val encOut = ByteArrayOutputStream()
        EncryptedBackup.encrypt(sampleContainer(), "pw".toCharArray(), encOut, iterations = 10_000)
        val bytes = encOut.toByteArray()
        bytes[10] = (bytes[10].toInt() xor 0xFF).toByte()
        try {
            EncryptedBackup.decrypt(ByteArrayInputStream(bytes), "pw".toCharArray())
            fail("expected WrongPasswordException on tampered AAD")
        } catch (_: EncryptedBackup.WrongPasswordException) {
            // expected
        }
    }

    @Test
    fun unsupportedVersionAndTruncatedHeaderReportFormatErrors() {
        val encOut = ByteArrayOutputStream()
        EncryptedBackup.encrypt(sampleContainer(), "pw".toCharArray(), encOut, iterations = 10_000)
        val bytes = encOut.toByteArray()
        bytes[4] = 99
        try {
            EncryptedBackup.decrypt(ByteArrayInputStream(bytes), "pw".toCharArray())
            fail("expected UNSUPPORTED_VERSION")
        } catch (e: ThrBackup.FormatException) {
            assertEquals(ThrBackup.Kind.UNSUPPORTED_VERSION, e.kind)
        }

        try {
            EncryptedBackup.decrypt(ByteArrayInputStream(bytes.copyOf(10)), "pw".toCharArray())
            fail("expected CORRUPT")
        } catch (e: ThrBackup.FormatException) {
            assertEquals(ThrBackup.Kind.CORRUPT, e.kind)
        }
    }
}
