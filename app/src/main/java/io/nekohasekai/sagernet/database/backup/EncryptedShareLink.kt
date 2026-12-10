package io.nekohasekai.sagernet.database.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Password-protected single-profile / batch share link format:
 * `v4wenc://<url-safe-base64(EncryptedBackup.encrypt(gzip(utf8Payload), password))>`
 *
 * Uses [EncryptedBackup]'s PBKDF2-HMAC-SHA256 + AES-256-GCM container with AAD integrity protection.
 * GZIP compression keeps the link compact enough for QR codes.
 */
object EncryptedShareLink {

    const val SCHEME_PREFIX = "v4wenc://"

    fun isEncryptedLink(text: String): Boolean =
        text.trim().startsWith(SCHEME_PREFIX, ignoreCase = true)

    fun encrypt(payload: String, password: CharArray): String {
        require(payload.isNotBlank()) { "Payload is empty" }
        require(password.isNotEmpty()) { "Password is empty" }
        val compressed = gzip(payload.toByteArray(Charsets.UTF_8))
        val out = ByteArrayOutputStream()
        EncryptedBackup.encrypt(compressed, password, out)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        return SCHEME_PREFIX + encoded
    }

    fun decrypt(link: String, password: CharArray): String {
        val trimmed = link.trim()
        if (!trimmed.startsWith(SCHEME_PREFIX, ignoreCase = true)) {
            throw IllegalArgumentException("Not a v4wenc:// link")
        }
        val body = trimmed.substring(SCHEME_PREFIX.length).trim()
        if (body.isEmpty()) throw IllegalArgumentException("Empty encrypted payload")
        val encrypted = try {
            Base64.getUrlDecoder().decode(body)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid base64 in encrypted link", e)
        }
        val compressed = EncryptedBackup.decrypt(ByteArrayInputStream(encrypted), password)
        return gunzip(compressed).toString(Charsets.UTF_8)
    }

    private fun gzip(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }

    private fun gunzip(input: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(input)).use { it.readBytes() }
}
