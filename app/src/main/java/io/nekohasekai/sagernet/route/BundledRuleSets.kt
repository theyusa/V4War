package io.nekohasekai.sagernet.route

import java.io.File
import java.io.InputStream

/**
 * Registry and cache helper for optional bundled `.srs` rule-set assets shipped under `assets/rulesets/`.
 * When a rule-set tag is present in the APK assets, callers can materialize it locally before falling back
 * to remote downloads / [io.nekohasekai.sagernet.bg.proto.DeferredRuleSets].
 */
object BundledRuleSets {

    const val ASSET_DIR = "rulesets"

    /** Normalized asset path for a rule-set tag (e.g. `geoip-tr` -> `rulesets/geoip-tr.srs`). */
    fun assetPath(tag: String): String {
        val clean = tag.trim().removeSuffix(".srs")
        return "$ASSET_DIR/$clean.srs"
    }

    /** Returns the subset of [availableAssets] that are `.srs` rule-set files, normalized to bare tags. */
    fun tagsFromAssets(availableAssets: Iterable<String>): Set<String> = buildSet {
        for (name in availableAssets) {
            val clean = name.trim()
            if (clean.endsWith(".srs", ignoreCase = true) && clean.length > 4) {
                add(clean.substringBeforeLast('.'))
            }
        }
    }

    /**
     * Copies a bundled `.srs` stream into [targetFile] atomically if the file does not already exist
     * or is empty. Returns true when [targetFile] is ready to use.
     */
    fun materializeIfMissing(
        targetFile: File,
        openAsset: () -> InputStream?,
    ): Boolean {
        if (targetFile.isFile && targetFile.length() > 0L) return true
        val stream = openAsset() ?: return false
        targetFile.parentFile?.mkdirs()
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        return try {
            stream.use { input ->
                tempFile.outputStream().buffered().use { output ->
                    input.copyTo(output)
                }
            }
            if (tempFile.length() <= 0L) {
                tempFile.delete()
                false
            } else {
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                true
            }
        } catch (_: Exception) {
            tempFile.delete()
            false
        }
    }
}
