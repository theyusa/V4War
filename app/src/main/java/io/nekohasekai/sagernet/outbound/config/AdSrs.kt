package io.nekohasekai.sagernet.outbound.config

import io.nekohasekai.sagernet.route.RuleSets
import java.net.URI

/** Explicit routing sources. Local selections are keys into the verified cache, never user paths. */
object AdSrs {
    const val ALL = "geosite-category-ads-all"
    const val ALL_URL = "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-category-ads-all.srs"
    const val LOCAL = "local:"
    data class Source(val tag: String, val url: String? = null, val path: String? = null)

    fun validUrl(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.fragment == null && uri.rawPath.endsWith(".srs") && RuleSets.isUrl(raw)
    }.getOrDefault(false)

    fun resolve(raw: String, paths: Map<String, String>): Source? {
        if (raw == ALL || raw == ALL_URL) return Source(ALL, url = ALL_URL)
        if (raw.startsWith(LOCAL)) {
            val name = raw.removePrefix(LOCAL)
            val file = paths[name] ?: return null
            return Source("ads-local-$name", path = file)
        }
        if (!validUrl(raw)) return null
        return Source(RuleSets.tagFor(raw), url = raw)
    }
}
