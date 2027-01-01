package io.nekohasekai.sagernet.group

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Hardened, pure in-memory ZIP archive extractor for VPN/proxy subscription bundles
 * (e.g. Hiddify Manager `/wireguard/` & `/openvpn/` ZIP feeds, Mullvad/Proton `.zip` packs).
 *
 * Defense-in-depth protections:
 * - Never writes to disk (immune to Zip-Slip path traversal).
 * - Enforces hard caps on compressed input size, total decompressed size, per-entry size,
 *   total entry count (including skipped/directory entries), and per-entry compression ratio
 *   (stops deflate / 42.zip bombs immediately).
 * - Rejects path-traversal segments (`..`), hidden/macOS metadata files, nested archives,
 *   binary/executable extensions, and non-text binary payloads (NUL / high control-byte ratio).
 */
object ZipConfigExtractor {

    const val MAX_ARCHIVE_BYTES = 16L * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 16L * 1024 * 1024
    const val MAX_ENTRY_UNCOMPRESSED_BYTES = 2L * 1024 * 1024
    const val MAX_ENTRIES = 256
    const val MAX_COMPRESSION_RATIO = 100L
    const val RATIO_CHECK_MIN_BYTES = 64L * 1024

    private val ALLOWED_EXTENSIONS = setOf(
        "conf", "ovpn", "json", "yaml", "yml", "txt", "xml", "cfg", "ini", "sub", "list",
    )

    private val BLOCKED_EXTENSIONS = setOf(
        "zip", "gz", "tgz", "tar", "7z", "rar", "xz", "bz2", "zst",
        "exe", "dll", "so", "apk", "dex", "jar", "class", "msi", "dmg", "pkg", "deb", "rpm",
        "sh", "bash", "zsh", "bat", "cmd", "ps1", "vbs", "js", "mjs", "cjs", "py", "pl", "rb", "elf", "bin",
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "svg", "pdf", "doc", "docx", "xls", "xlsx",
    )

    data class Entry(
        val path: String,
        val name: String,
        val text: String,
    )

    data class ExtractResult(
        val entries: List<Entry>,
        val skippedPaths: List<String> = emptyList(),
        val error: String? = null,
    )

    /** True for a ZIP local file header (`PK\x03\x04`) or empty archive end record (`PK\x05\x06`). */
    @JvmStatic
    fun isZip(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() &&
        bytes[1] == 0x4B.toByte() &&
        ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
            (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))

    /**
     * Extracts text configuration entries from [bytes] completely in memory.
     * Returns [ExtractResult.error] when a security limit is breached or the archive is malformed.
     */
    @JvmStatic
    fun extract(
        bytes: ByteArray,
        maxArchiveBytes: Long = MAX_ARCHIVE_BYTES,
        maxTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
        maxEntryBytes: Long = MAX_ENTRY_UNCOMPRESSED_BYTES,
        maxEntries: Int = MAX_ENTRIES,
        maxRatio: Long = MAX_COMPRESSION_RATIO,
    ): ExtractResult {
        if (!isZip(bytes)) return ExtractResult(emptyList(), error = "Not a ZIP archive")
        if (bytes.size.toLong() > maxArchiveBytes) {
            return ExtractResult(emptyList(), error = "ZIP archive exceeds ${maxArchiveBytes / (1024 * 1024)} MB limit")
        }
        return try {
            extractWithCharset(bytes, Charsets.UTF_8, maxTotalBytes, maxEntryBytes, maxEntries, maxRatio)
        } catch (_: IllegalArgumentException) {
            // Legacy code-page filenames (no UTF-8 flag) fail UTF-8 decoding; retry with ISO-8859-1.
            try {
                extractWithCharset(bytes, Charsets.ISO_8859_1, maxTotalBytes, maxEntryBytes, maxEntries, maxRatio)
            } catch (e: SecurityLimitException) {
                ExtractResult(emptyList(), error = e.message ?: "ZIP archive rejected")
            } catch (e: Exception) {
                ExtractResult(emptyList(), error = e.message ?: "Invalid ZIP archive")
            }
        } catch (e: SecurityLimitException) {
            ExtractResult(emptyList(), error = e.message ?: "ZIP archive rejected")
        } catch (e: Exception) {
            ExtractResult(emptyList(), error = e.message ?: "Invalid ZIP archive")
        }
    }

    private class SecurityLimitException(message: String) : Exception(message)

    private fun extractWithCharset(
        bytes: ByteArray,
        charset: Charset,
        maxTotalBytes: Long,
        maxEntryBytes: Long,
        maxEntries: Int,
        maxRatio: Long,
    ): ExtractResult {
        val entries = ArrayList<Entry>()
        val skipped = ArrayList<String>()
        var totalUncompressed = 0L
        var entryCount = 0
        val buffer = ByteArray(16 * 1024)

        ZipInputStream(ByteArrayInputStream(bytes), charset).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > maxEntries) {
                    throw SecurityLimitException("ZIP archive exceeds maximum of $maxEntries entries")
                }

                val rawPath = entry.name.orEmpty()
                val normalizedPath = rawPath.replace('\\', '/')
                val ignored = entry.isDirectory || isIgnoredOrUnsafePath(normalizedPath)
                val baseName = normalizedPath.substringAfterLast('/')
                val keep = !ignored && isAllowedFileName(baseName)
                // closeEntry() inflates unread data. Count even discarded entries against both limits.
                val remainingTotal = (maxTotalBytes - totalUncompressed).coerceAtLeast(0L)
                val entryCap = minOf(maxEntryBytes, remainingTotal)
                val out = if (keep) ByteArrayOutputStream() else null
                val size = readBoundedEntry(zip, entryCap, rawPath, out, buffer)
                totalUncompressed += size

                // Check compression ratio after reading so zip.compressedSize is populated by ZipInputStream.
                val compressed = entry.compressedSize
                if (compressed > 0L && size >= RATIO_CHECK_MIN_BYTES && size > compressed * maxRatio) {
                    throw SecurityLimitException("ZIP entry compression ratio exceeds safety limit ($rawPath)")
                }

                if (out == null) {
                    if (!ignored) skipped.add(rawPath)
                    zip.closeEntry()
                    continue
                }
                val data = out.toByteArray()
                // Reject nested ZIP archives regardless of filename extension.
                if (isZip(data)) {
                    skipped.add(rawPath)
                    zip.closeEntry()
                    continue
                }

                val text = decodeSafeText(data)?.trim()
                if (text.isNullOrEmpty()) {
                    skipped.add(rawPath)
                } else {
                    entries.add(Entry(rawPath, cleanProfileName(baseName), text))
                }
                zip.closeEntry()
            }
        }
        return ExtractResult(entries, skipped)
    }

    private fun isIgnoredOrUnsafePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith("/") || path.contains('\u0000')) return true
        val segments = path.split('/')
        for (segment in segments) {
            if (segment == ".." || segment.equals("__MACOSX", ignoreCase = true)) return true
        }
        val base = segments.lastOrNull().orEmpty()
        return base.isEmpty() || base.startsWith(".") || base.startsWith("._")
    }

    private fun isAllowedFileName(baseName: String): Boolean {
        val dot = baseName.lastIndexOf('.')
        if (dot <= 0 || dot == baseName.length - 1) return true
        val ext = baseName.substring(dot + 1).lowercase(Locale.ROOT)
        if (ext in BLOCKED_EXTENSIONS) return false
        return ext in ALLOWED_EXTENSIONS
    }

    private fun cleanProfileName(baseName: String): String {
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        return stem.filter { it >= ' ' && it != '\u007F' }.trim()
    }

    private fun readBoundedEntry(
        zip: ZipInputStream, maxBytes: Long, entryPath: String, out: ByteArrayOutputStream?, buffer: ByteArray,
    ): Long {
        var readTotal = 0L
        while (true) {
            val n = zip.read(buffer)
            if (n < 0) break
            readTotal += n
            if (readTotal > maxBytes) {
                throw SecurityLimitException("ZIP archive decompressed size exceeds safety limit ($entryPath)")
            }
            out?.write(buffer, 0, n)
        }
        return readTotal
    }

    /** BOM-aware UTF text decoder that rejects binary files (NUL bytes or >5% control characters). */
    internal fun decodeSafeText(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        fun startsWith(vararg prefix: Int) =
            bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }
        val bom = when {
            startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            startsWith(0xFF, 0xFE, 0x00, 0x00) -> Charset.forName("UTF-32LE") to 4
            startsWith(0x00, 0x00, 0xFE, 0xFF) -> Charset.forName("UTF-32BE") to 4
            startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> null
        }
        if (bom != null) return String(bytes, bom.second, bytes.size - bom.second, bom.first)
        val sample = minOf(bytes.size, 8192)
        var control = 0
        for (i in 0 until sample) {
            val c = bytes[i].toInt() and 0xFF
            if (c == 0) return null
            if (c < 0x20 && c != '\t'.code && c != '\n'.code && c != '\r'.code && c != 0x0B && c != 0x0C && c != 0x1B) {
                control++
            }
        }
        if (control * 20 > sample) return null
        return String(bytes, Charsets.UTF_8)
    }
}
