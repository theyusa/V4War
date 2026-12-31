package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.RuleSets
import io.nekohasekai.sagernet.route.UrlText
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads remote `.srs` rule-sets directly while the VPN is off into `<working_dir>/rulesets/<tag>.srs`
 * using multi-mirror fallback. [io.nekohasekai.sagernet.outbound.config.ConfigGenerator] wires any valid
 * pre-fetched file as sing-box's `initial_path` so the router starts immediately with real rules instead of
 * an empty placeholder.
 */
object RuleSetPrefetcher {

    private const val DIR_NAME = "rulesets"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000
    internal const val MAX_SRS_BYTES = 32 * 1024 * 1024

    data class DownloadedSet(val tag: String, val label: String, val bytes: Int)
    data class FailedSet(val tag: String, val label: String, val error: String)
    data class Result(val downloaded: List<DownloadedSet>, val failed: List<FailedSet>)
    data class CachedSet(val tag: String, val file: File, val bytes: Long, val lastModified: Long)

    fun cacheDir(): File = File(File(app.filesDir, CoreRuntime.WORKING_DIR), DIR_NAME)

    fun relativePath(tag: String): String = "$DIR_NAME/${safeFileName(tag)}.srs"

    /** Lists all valid `.srs` files currently stored in the prefetch/custom folder. */
    fun listCached(dir: File = cacheDir()): List<CachedSet> {
        val files = dir.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.name.endsWith(".srs") && it.length() > 4L && hasSrsMagic(it) }
            .map { file ->
                CachedSet(
                    tag = file.name.removeSuffix(".srs"),
                    file = file,
                    bytes = file.length(),
                    lastModified = file.lastModified(),
                )
            }
            .sortedBy { it.tag.lowercase() }
            .toList()
    }

    /** Validates SRS binary header and stores a user-supplied `.srs` file under [tag]. */
    fun importLocal(tag: String, bytes: ByteArray, dir: File = cacheDir()): CachedSet {
        if (bytes.size > MAX_SRS_BYTES) throw IOException("file too large")
        if (!isValidSrsBytes(bytes)) throw IOException("invalid SRS binary payload")
        val clean = safeFileName(tag.removeSuffix(".srs").trim()).ifBlank { "custom" }
        val dest = File(dir, "$clean.srs")
        writeAtomically(dest, bytes)
        return CachedSet(clean, dest, dest.length(), dest.lastModified())
    }

    /** Removes a cached or locally imported `.srs` file by [tag]. */
    fun deleteCached(tag: String, dir: File = cacheDir()): Boolean {
        val dest = File(dir, "${safeFileName(tag)}.srs")
        return dest.isFile && dest.delete()
    }

    /** Refreshes a single remote catalog `.srs` rule-set by [tag] using multi-mirror fallback. */
    fun refreshSingle(
        tag: String,
        catalog: RuleSetCatalog,
        mirror: Int = DataStore.rulesetMirror,
        dir: File = cacheDir(),
    ): DownloadedSet {
        val url = catalog.urlOf(tag)
            ?: throw IOException("not in remote catalog")
        val bytes = downloadWithMirrors(url, mirror)
        val dest = File(dir, "${safeFileName(tag)}.srs")
        writeAtomically(dest, bytes)
        return DownloadedSet(tag, tag, bytes.size)
    }

    /** Scans the prefetch folder for valid `.srs` files and returns `tag -> relativePath`. */
    fun availablePaths(dir: File = cacheDir()): Map<String, String> {
        val files = dir.listFiles() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (file in files) {
            if (!file.isFile || !file.name.endsWith(".srs") || file.length() <= 4L) continue
            if (!hasSrsMagic(file)) continue
            val tag = file.name.removeSuffix(".srs")
            out[tag] = "$DIR_NAME/${file.name}"
        }
        return out
    }

    /** Downloads every remote `.srs` referenced by enabled rules in [profile]. */
    fun prefetchProfile(
        profile: RouteProfile,
        catalog: RuleSetCatalog,
        mirror: Int = DataStore.rulesetMirror,
        onProgress: (index: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): Result {
        val targets = resolveTargets(profile, catalog)
        if (targets.isEmpty()) return Result(emptyList(), emptyList())

        val dir = cacheDir()
        dir.mkdirs()
        val downloaded = ArrayList<DownloadedSet>()
        val failed = ArrayList<FailedSet>()

        for ((i, target) in targets.withIndex()) {
            val (tag, label, url) = target
            onProgress(i + 1, targets.size, label)
            try {
                val bytes = downloadWithMirrors(url, mirror)
                val dest = File(dir, "${safeFileName(tag)}.srs")
                writeAtomically(dest, bytes)
                downloaded.add(DownloadedSet(tag, label, bytes.size))
            } catch (e: Exception) {
                Logs.w("rule-set prefetch failed ($tag): ${e.readableMessage}")
                failed.add(FailedSet(tag, label, e.readableMessage))
            }
        }
        return Result(downloaded, failed)
    }

    internal fun resolveTargets(profile: RouteProfile, catalog: RuleSetCatalog): List<Triple<String, String, String>> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<Triple<String, String, String>>()
        for (rule in profile.rules) {
            if (rule.disabled) continue
            for (raw in rule.rule_set) {
                val entry = raw.trim()
                if (entry.isEmpty()) continue
                val tag = RuleSets.tagFor(entry)
                if (!seen.add(tag)) continue
                val url = if (RuleSets.isUrl(entry)) entry else catalog.urlOf(entry)
                if (url.isNullOrBlank()) continue
                val label = if (RuleSets.isUrl(entry)) UrlText.fileName(entry).ifBlank { entry } else entry
                out.add(Triple(tag, label, url))
            }
        }
        return out
    }

    internal fun isValidSrsBytes(bytes: ByteArray): Boolean =
        bytes.size > 4 && bytes[0] == 0x53.toByte() && bytes[1] == 0x52.toByte() && bytes[2] == 0x53.toByte()

    private fun hasSrsMagic(file: File): Boolean = try {
        val header = ByteArray(4)
        file.inputStream().use { it.read(header) == 4 } &&
            header[0] == 0x53.toByte() && header[1] == 0x52.toByte() && header[2] == 0x53.toByte()
    } catch (_: Exception) {
        false
    }

    private fun downloadWithMirrors(url: String, mirror: Int): ByteArray {
        var lastError: Exception? = null
        for (candidate in RuleSets.mirrorCandidates(url, mirror)) {
            if (Thread.currentThread().isInterrupted) throw IOException("cancelled")
            try {
                val bytes = fetchBytes(candidate)
                if (!isValidSrsBytes(bytes)) {
                    throw IOException("invalid SRS binary payload")
                }
                return bytes
            } catch (e: Exception) {
                lastError = e
                Logs.w("rule-set prefetch mirror failed ($candidate): ${e.readableMessage}")
            }
        }
        throw lastError ?: IOException("no mirror succeeded")
    }

    private fun fetchBytes(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "V4War")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_SRS_BYTES) throw IOException("file too large")
            return conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_SRS_BYTES) throw IOException("file too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun writeAtomically(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) {
            if (!dest.delete() || !tmp.renameTo(dest)) {
                tmp.delete()
                throw IOException("cannot write ${dest.name}")
            }
        }
    }

    private fun safeFileName(tag: String): String =
        tag.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
