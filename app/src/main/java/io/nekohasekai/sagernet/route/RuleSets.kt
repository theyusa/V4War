package io.nekohasekai.sagernet.route

import java.util.zip.CRC32

object RuleSets {
    /** ruleset_mirror values (Const.hpp:51-61). */
    const val MIRROR_GITHUB = 0
    const val MIRROR_CLOUDFLARE = 1
    const val MIRROR_GCORE = 2
    const val MIRROR_QUANTIL = 3
    const val MIRROR_FASTLY = 4
    const val MIRROR_CDN = 5

    /** An http(s) URL whose file name contains ".srs" (get_rule_set_name, RouteRule.h:90-97). */
    fun isUrl(entry: String): Boolean {
        val parts = UrlText.parse(entry.trim()) ?: return false
        if (parts.scheme != "http" && parts.scheme != "https") return false
        return UrlText.fileName(entry.trim()).contains(".srs")
    }

    /**
     * The rule-set tag of a rule_set entry: names unchanged; URLs become `<file with .srs→-srs>-<crc32 of the URL>`.
     * The desktop hashes with qHash, but the tag only has to be stable and shared by the rule and its definition.
     */
    fun tagFor(entry: String): String {
        val e = entry.trim()
        if (!isUrl(e)) return e
        val crc = CRC32().apply { update(e.toByteArray(Charsets.UTF_8)) }.value
        return UrlText.fileName(e).replace(".srs", "-srs") + "-" + java.lang.Long.toHexString(crc).padStart(8, '0')
    }

    private val JSDELIVR_HOSTS = setOf(
        "testingcf.jsdelivr.net",
        "gcore.jsdelivr.net",
        "quantil.jsdelivr.net",
        "fastly.jsdelivr.net",
        "cdn.jsdelivr.net",
    )

    private val FALLBACK_MIRROR_ORDER = intArrayOf(
        MIRROR_CDN,
        MIRROR_FASTLY,
        MIRROR_GCORE,
        MIRROR_CLOUDFLARE,
        MIRROR_QUANTIL,
        MIRROR_GITHUB,
    )

    private data class GitHubRawRef(val owner: String, val repo: String, val ref: String, val filePath: String)

    private fun parseGitHubOrJsDelivr(url: String): GitHubRawRef? {
        val parts = UrlText.parse(url.trim()) ?: return null
        val host = parts.host.lowercase()
        val segments = parts.path.split('/').filter { it.isNotEmpty() }
        if (host == "raw.githubusercontent.com") {
            if (segments.size < 4) return null
            return GitHubRawRef(segments[0], segments[1], segments[2], segments.drop(3).joinToString("/"))
        }
        if (host in JSDELIVR_HOSTS && segments.size >= 4 && segments[0] == "gh") {
            val repoAndRef = segments[2]
            val at = repoAndRef.indexOf('@')
            if (at <= 0 || at >= repoAndRef.length - 1) return null
            return GitHubRawRef(
                owner = segments[1],
                repo = repoAndRef.substring(0, at),
                ref = repoAndRef.substring(at + 1),
                filePath = segments.drop(3).joinToString("/"),
            )
        }
        return null
    }

    /**
     * Rewrites both `raw.githubusercontent.com` and existing `*.jsdelivr.net/gh/...` URLs to the chosen mirror,
     * including back to `raw.githubusercontent.com` when [MIRROR_GITHUB] is selected.
     */
    fun mirrorLink(url: String, mirror: Int): String {
        val ref = parseGitHubOrJsDelivr(url) ?: return url
        if (mirror == MIRROR_GITHUB) {
            return "https://raw.githubusercontent.com/${ref.owner}/${ref.repo}/${ref.ref}/${ref.filePath}"
        }
        val base = when (mirror) {
            MIRROR_GCORE -> "https://gcore.jsdelivr.net/gh"
            MIRROR_QUANTIL -> "https://quantil.jsdelivr.net/gh"
            MIRROR_FASTLY -> "https://fastly.jsdelivr.net/gh"
            MIRROR_CDN -> "https://cdn.jsdelivr.net/gh"
            else -> "https://testingcf.jsdelivr.net/gh"
        }
        return "$base/${ref.owner}/${ref.repo}@${ref.ref}/${ref.filePath}"
    }

    /** Ordered candidate URLs: [preferredMirror] first, then the remaining mirrors as automatic fallbacks. */
    fun mirrorCandidates(url: String, preferredMirror: Int): List<String> {
        val out = LinkedHashSet<String>()
        out.add(mirrorLink(url, preferredMirror))
        for (mirror in FALLBACK_MIRROR_ORDER) {
            out.add(mirrorLink(url, mirror))
        }
        return out.toList()
    }
}
