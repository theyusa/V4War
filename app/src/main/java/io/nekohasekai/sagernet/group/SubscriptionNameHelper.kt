package io.nekohasekai.sagernet.group

import java.net.URI
import java.net.URLDecoder

/**
 * Infers human-friendly subscription names from URLs (Hiddify `#fragment`, query params, GitHub repo names)
 * and HTTP `Content-Disposition` headers, avoiding raw IP addresses or `raw.githubusercontent.com` tab labels.
 */
object SubscriptionNameHelper {

    private val GENERIC_SEGMENTS = setOf(
        "sub", "subscribe", "subscription", "config", "configs", "index", "download",
        "all", "raw", "main", "master", "heads", "refs", "wireguard", "openvpn",
        "singbox", "sing-box", "clash", "xray", "v2ray", "auto", "get", "link",
    )
    private val CONFIG_EXTENSIONS = listOf(".zip", ".txt", ".yaml", ".yml", ".json", ".conf", ".ovpn", ".sub")
    private val UUID_OR_TOKEN = Regex("""^[0-9a-fA-F-]{16,}$""")
    private val IPV4_LITERAL = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun hostOf(url: String): String = runCatching { URI(url.trim()).host.orEmpty() }.getOrDefault("")

    fun suggestFromUrl(url: String): String {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return ""
        val host = uri.host.orEmpty()

        // 1. URL #fragment (Hiddify / standard subscription remark convention, e.g. .../#theyusa)
        val rawFragment = uri.rawFragment.orEmpty()
        if (rawFragment.isNotBlank()) {
            val decoded = decodeUrlPart(rawFragment).trim()
            if (decoded.isNotEmpty()) return cleanTitle(decoded)
        }

        // 2. Explicit query parameter (?name=, ?title=, ?remark=)
        val rawQuery = uri.rawQuery.orEmpty()
        if (rawQuery.isNotBlank()) {
            for (pair in rawQuery.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = decodeUrlPart(pair.substring(0, eq)).trim().lowercase()
                if (key == "name" || key == "title" || key == "remark" || key == "remarks") {
                    val value = decodeUrlPart(pair.substring(eq + 1)).trim()
                    if (value.isNotEmpty()) return cleanTitle(value)
                }
            }
        }

        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }.map { decodeUrlPart(it).trim() }

        // 3. GitHub / jsDelivr raw repo URLs -> repository name (e.g. raw.githubusercontent.com/user/openproxylist/...)
        val lowerHost = host.lowercase()
        if (lowerHost == "raw.githubusercontent.com" && segments.size >= 2) {
            return cleanTitle(segments[1])
        }
        if (lowerHost == "cdn.jsdelivr.net" && segments.size >= 3 && segments[0].equals("gh", ignoreCase = true)) {
            return cleanTitle(segments[2].substringBefore('@'))
        }

        // 4. Meaningful filename when host is a raw IP or generic paste/gist host
        if (isRawIp(host) || lowerHost == "gist.githubusercontent.com" || lowerHost == "pastebin.com") {
            val candidate = segments.asReversed().firstNotNullOfOrNull { seg ->
                val stripped = stripConfigExtension(seg)
                val lower = stripped.lowercase()
                if (stripped.length in 2..48 && lower !in GENERIC_SEGMENTS && !UUID_OR_TOKEN.matches(stripped)) {
                    stripped
                } else {
                    null
                }
            }
            if (!candidate.isNullOrBlank()) return cleanTitle(candidate)
        }

        return host
    }

    fun extractFilenameFromContentDisposition(header: String): String {
        if (header.isBlank()) return ""
        // Prefer RFC 5987 filename*=UTF-8''...
        val extMatch = Regex("""filename\*\s*=\s*(?:[^']*)'[^']*'([^;\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)?.trim()
        if (!extMatch.isNullOrBlank()) {
            val decoded = stripConfigExtension(decodeUrlPart(extMatch).trim().trim('"'))
            if (decoded.isNotEmpty()) return cleanTitle(decoded)
        }
        val plainMatch = Regex("""filename\s*=\s*"([^"]+)"|filename\s*=\s*([^;\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(header)
        val raw = (plainMatch?.groupValues?.getOrNull(1)?.ifBlank { null }
            ?: plainMatch?.groupValues?.getOrNull(2))?.trim()?.trim('"').orEmpty()
        if (raw.isBlank()) return ""
        return cleanTitle(stripConfigExtension(raw))
    }

    /**
     * Auto-renames a group from server metadata (`Profile-Title` / `Content-Disposition`) ONLY when the group's
     * current name is still empty or the raw URL host/IP — never overwriting user-chosen or `#fragment` names.
     */
    fun shouldAutoRename(currentName: String, url: String, newTitle: String): Boolean {
        val candidate = cleanTitle(newTitle)
        if (candidate.isEmpty()) return false
        val current = currentName.trim()
        if (current.isEmpty()) return true
        val host = hostOf(url)
        return host.isNotEmpty() && current.equals(host, ignoreCase = true)
    }

    private fun isRawIp(host: String): Boolean = IPV4_LITERAL.matches(host) || host.contains(':')

    private fun stripConfigExtension(name: String): String {
        val lower = name.lowercase()
        for (ext in CONFIG_EXTENSIONS) {
            if (lower.endsWith(ext) && name.length > ext.length) {
                return name.substring(0, name.length - ext.length)
            }
        }
        return name
    }

    private fun decodeUrlPart(raw: String): String = runCatching {
        URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(raw)

    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("""[\r\n\t]+"""), " ").trim().take(64)
}
