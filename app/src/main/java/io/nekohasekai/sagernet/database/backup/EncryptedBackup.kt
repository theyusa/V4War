package io.nekohasekai.sagernet.database.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected envelope ("V4WE") wrapping a standard `.v4wbackup` / `.thrbackup` container:
 *
 *   [0..3]   magic "V4WE"
 *   [4]      format version (1)
 *   [5..8]   PBKDF2-HMAC-SHA256 iterations (uint32 big-endian)
 *   [9..24]  random 16-byte salt
 *   [25..36] random 12-byte GCM IV
 *   [37..]   AES-256-GCM(key, iv, aad = header[0..36], plaintext = THRN container)
 */
object EncryptedBackup {

    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 120_000
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val HEADER_LEN = 4 + 1 + 4 + SALT_LEN + IV_LEN
    private const val MAX_PAYLOAD_BYTES = 128L shl 20

    private val MAGIC = byteArrayOf(0x56, 0x34, 0x57, 0x45) // "V4WE"
    private val random = SecureRandom()

    enum class MagicKind { PLAIN_THRN, ENCRYPTED_V4WE, UNKNOWN }

    class PasswordRequiredException : Exception("Backup is encrypted")
    class WrongPasswordException : Exception("Incorrect backup password")

    fun hasMagic(head4: ByteArray): Boolean = head4.size >= 4 &&
        head4[0] == MAGIC[0] && head4[1] == MAGIC[1] && head4[2] == MAGIC[2] && head4[3] == MAGIC[3]

    fun hasAnyBackupMagic(input: InputStream): Boolean = sniff(input).first != MagicKind.UNKNOWN

    /**
     * Reads up to 4 bytes to identify the container format and returns a [PushbackInputStream] with those bytes unread.
     */
    fun sniff(input: InputStream): Pair<MagicKind, PushbackInputStream> {
        val pb = PushbackInputStream(input, 4)
        val head = ByteArray(4)
        var n = 0
        while (n < 4) {
            val r = pb.read(head, n, 4 - n)
            if (r < 0) break
            n += r
        }
        if (n > 0) pb.unread(head, 0, n)
        val kind = when {
            n < 4 -> MagicKind.UNKNOWN
            hasMagic(head) -> MagicKind.ENCRYPTED_V4WE
            head[0] == 0x54.toByte() && head[1] == 0x48.toByte() && head[2] == 0x52.toByte() && head[3] == 0x4E.toByte() ->
                MagicKind.PLAIN_THRN
            else -> MagicKind.UNKNOWN
        }
        return kind to pb
    }

    fun encrypt(
        plainBytes: ByteArray,
        password: CharArray,
        out: OutputStream,
        iterations: Int = DEFAULT_ITERATIONS,
    ) {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Invalid iteration count" }

        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val header = ByteArray(HEADER_LEN)
        MAGIC.copyInto(header, 0)
        header[4] = VERSION.toByte()
        header[5] = (iterations ushr 24).toByte()
        header[6] = (iterations ushr 16).toByte()
        header[7] = (iterations ushr 8).toByte()
        header[8] = iterations.toByte()
        salt.copyInto(header, 9)
        iv.copyInto(header, 9 + SALT_LEN)

        val keyBytes = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            val encrypted = cipher.doFinal(plainBytes)
            out.write(header)
            out.write(encrypted)
            out.flush()
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decrypt(input: InputStream, password: CharArray): ByteArray {
        val header = readExactOrNull(input, HEADER_LEN)
            ?: throw ThrBackup.FormatException(ThrBackup.Kind.CORRUPT, "Damaged encrypted backup header")
        if (!hasMagic(header)) {
            throw ThrBackup.FormatException(ThrBackup.Kind.NOT_BACKUP, "Not a valid V4War backup file.")
        }
        val version = header[4].toInt() and 0xFF
        if (version != VERSION) {
            throw ThrBackup.FormatException(
                ThrBackup.Kind.UNSUPPORTED_VERSION,
                "Unsupported encrypted backup format version: $version",
                version.toLong(),
            )
        }
        val iterations = ((header[5].toInt() and 0xFF) shl 24) or
            ((header[6].toInt() and 0xFF) shl 16) or
            ((header[7].toInt() and 0xFF) shl 8) or
            (header[8].toInt() and 0xFF)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw ThrBackup.FormatException(ThrBackup.Kind.CORRUPT, "Invalid key derivation parameters")
        }
        val salt = header.copyOfRange(9, 9 + SALT_LEN)
        val iv = header.copyOfRange(9 + SALT_LEN, HEADER_LEN)
        val cipherBytes = readBounded(input, MAX_PAYLOAD_BYTES)

        val keyBytes = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            return try {
                cipher.doFinal(cipherBytes)
            } catch (_: AEADBadTagException) {
                throw WrongPasswordException()
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun readExactOrNull(input: InputStream, len: Int): ByteArray? {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(buf, off, len - off)
            if (r < 0) return if (off == 0) throw ThrBackup.FormatException(ThrBackup.Kind.NOT_BACKUP, "Empty file") else null
            off += r
        }
        return buf
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            total += r
            if (total > maxBytes) {
                throw ThrBackup.FormatException(ThrBackup.Kind.CORRUPT, "Encrypted backup exceeds maximum size")
            }
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }
}
