package io.nekohasekai.sagernet.plugin

import android.os.Build
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.USER_AGENT
import io.nekohasekai.sagernet.update.Semver
import io.nekohasekai.sagernet.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URI

enum class PluginInstallState {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE,
}

data class PluginRemoteRelease(
    val protocolType: String,
    val latestVersion: String,
    val downloadUrl: String,
    val packageName: String = "",
    val size: Long = 0L,
    val sha256: String = "",
)

data class PluginResolvedStatus(
    val state: PluginInstallState,
    val installedVersion: String?,
    val targetVersion: String?,
    val downloadUrl: String,
    val packageName: String = "",
    val apkSize: Long = 0L,
    val apkSha256: String = "",
)

/**
 * Resolves plugin install/update status against both catalog minimums and remote releases
 * published under [PluginManager.PLUGIN_REPO_URL].
 */
object PluginUpdateChecker {

    private const val RELEASES_API = "https://api.github.com/repos/theyusa/v4war-plugins/releases?per_page=30"
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private const val MANIFEST_NAME = "plugins-manifest.json"
    internal const val MAX_MANIFEST_BYTES = 256 * 1024
    internal const val MAX_API_BYTES = 2 * 1024 * 1024
    private val TAG_VERSION_REGEX = Regex("""^([a-z0-9_-]+?)[-_]v([0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+][a-zA-Z0-9.-]+)?)$""", RegexOption.IGNORE_CASE)

    @Volatile
    private var cachedAtMs: Long = 0L

    @Volatile
    private var cachedReleases: Map<String, PluginRemoteRelease> = emptyMap()

    @Volatile
    internal var releaseFetcher: () -> Map<String, PluginRemoteRelease> = { queryGithubReleases() }

    @JvmStatic
    fun isSafeHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 0x20 }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }

    @JvmStatic
    fun resolveStatus(
        @Suppress("UNUSED_PARAMETER") entry: PluginCatalogEntry?,
        installed: ProtocolPlugin?,
        remote: PluginRemoteRelease? = null,
    ): PluginResolvedStatus {
        val targetVersion = remote?.latestVersion?.takeIf { it.isNotBlank() }
        val downloadUrl = remote?.downloadUrl?.takeIf { isSafeHttpsUrl(it) }
            ?: PluginManager.PLUGIN_RELEASES_URL
        val pkgName = installed?.packageName?.ifBlank { null }
            ?: remote?.packageName?.ifBlank { null }
            ?: ""
        val apkSize = remote?.size ?: 0L
        val apkSha256 = remote?.sha256.orEmpty()
        if (installed == null) {
            return PluginResolvedStatus(
                state = PluginInstallState.NOT_INSTALLED,
                installedVersion = null,
                targetVersion = targetVersion,
                downloadUrl = downloadUrl,
                packageName = pkgName,
                apkSize = apkSize,
                apkSha256 = apkSha256,
            )
        }
        val installedVer = installed.versionName.trim().ifEmpty { "0.0.0" }
        val state = if (targetVersion != null && isNewerVersion(targetVersion, installedVer)) {
            PluginInstallState.UPDATE_AVAILABLE
        } else {
            PluginInstallState.INSTALLED
        }
        return PluginResolvedStatus(
            state = state,
            installedVersion = installedVer,
            targetVersion = targetVersion,
            downloadUrl = downloadUrl,
            packageName = pkgName,
            apkSize = apkSize,
            apkSha256 = apkSha256,
        )
    }

    @JvmStatic
    fun cachedRelease(protocolType: String): PluginRemoteRelease? =
        cachedReleases[protocolType.lowercase()]

    @JvmStatic
    fun isNewerVersion(candidate: String, installed: String): Boolean {
        val diff = Semver.compare(candidate.trim(), installed.trim()) ?: return false
        return diff > 0
    }

    /**
     * Fetches latest release metadata for external plugins. Never throws; returns cached/empty
     * map if the device is offline or the releases repository has no releases yet.
     */
    suspend fun fetchLatestReleases(forceRefresh: Boolean = false): Map<String, PluginRemoteRelease> {
        val now = System.currentTimeMillis()
        val snapshot = cachedReleases
        if (!forceRefresh && snapshot.isNotEmpty() && now - cachedAtMs < CACHE_TTL_MS) {
            return snapshot.toMap()
        }
        val fresh = withContext(Dispatchers.IO) {
            runCatching { releaseFetcher() }.getOrDefault(emptyMap())
        }
        if (fresh.isNotEmpty()) {
            val immutable = fresh.toMap()
            cachedReleases = immutable
            cachedAtMs = System.currentTimeMillis()
            return immutable.toMap()
        }
        return cachedReleases.toMap()
    }

    internal fun resetCacheForTest(releases: Map<String, PluginRemoteRelease>, atMs: Long) {
        cachedReleases = releases.toMap()
        cachedAtMs = atMs
    }

    internal fun cachedAtMsForTest(): Long = cachedAtMs

    internal fun readManifestStream(input: InputStream): String =
        String(UpdateChecker.readLimited(input, MAX_MANIFEST_BYTES), Charsets.UTF_8)

    internal fun readApiStream(input: InputStream): String =
        String(UpdateChecker.readLimited(input, MAX_API_BYTES), Charsets.UTF_8)

    private fun queryGithubReleases(): Map<String, PluginRemoteRelease> {
        val client = UpdateChecker.httpClient(timeoutSeconds = 8)
        val reqBuilder = Request.Builder()
            .url(RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
        UpdateChecker.run { reqBuilder.applyGithubAuth() }
        val req = reqBuilder.build()
        val bodyText = client.newCall(req).execute().use { resp ->
            if (UpdateChecker.isGithubRateLimited(resp.code, resp.header("X-RateLimit-Remaining"))) {
                Logs.w("PluginUpdateChecker: GitHub API rate limit exceeded (HTTP ${resp.code})")
                return emptyMap()
            }
            if (!resp.isSuccessful) return emptyMap()
            val stream = resp.body?.byteStream() ?: return emptyMap()
            readApiStream(stream)
        }
        if (bodyText.isBlank()) return emptyMap()

        val result = HashMap<String, PluginRemoteRelease>()
        val releases = JSONArray(bodyText)
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name").trim()
            val htmlUrl = rel.optString("html_url").takeIf { isSafeHttpsUrl(it) }
                ?: PluginManager.PLUGIN_RELEASES_URL
            val assets = rel.optJSONArray("assets")

            // Optional manifest inside a release asset overrides individual tag guesses.
            if (assets != null) {
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    if (asset.optString("name") == MANIFEST_NAME) {
                        val manifestUrl = asset.optString("browser_download_url")
                        if (isSafeHttpsUrl(manifestUrl)) {
                            parseManifestInto(client, manifestUrl, result)
                        }
                    }
                }
            }

            val match = TAG_VERSION_REGEX.matchEntire(tag) ?: continue
            val proto = match.groupValues[1].lowercase()
            val ver = match.groupValues[2]
            val bestAsset = pickBestAsset(assets)
            val downloadUrl = bestAsset?.first?.takeIf { isSafeHttpsUrl(it) } ?: htmlUrl
            val assetSize = bestAsset?.second ?: 0L
            recordIfNewer(result, PluginRemoteRelease(proto, ver, downloadUrl, size = assetSize))
        }
        return result
    }

    @JvmStatic
    fun parseManifestJson(jsonText: String): Map<String, PluginRemoteRelease> {
        if (jsonText.isBlank()) return emptyMap()
        val pluginsObj = JSONObject(jsonText).optJSONObject("plugins") ?: return emptyMap()
        val parsed = HashMap<String, PluginRemoteRelease>()
        for (protoKey in pluginsObj.keys()) {
            val item = pluginsObj.optJSONObject(protoKey) ?: continue
            val version = item.optString("version").trim()
            if (version.isEmpty()) continue
            val url = item.optString("downloadUrl").takeIf { isSafeHttpsUrl(it) }
                ?: PluginManager.PLUGIN_RELEASES_URL
            val pkg = item.optString("package").trim()
            val size = item.optLong("size", 0L).coerceAtLeast(0L)
            val sha256 = item.optString("sha256").trim().lowercase()
            recordIfNewer(
                parsed,
                PluginRemoteRelease(
                    protocolType = protoKey.lowercase(),
                    latestVersion = version,
                    downloadUrl = url,
                    packageName = pkg,
                    size = size,
                    sha256 = sha256,
                ),
            )
        }
        return parsed
    }

    private fun parseManifestInto(
        client: okhttp3.OkHttpClient,
        manifestUrl: String,
        into: MutableMap<String, PluginRemoteRelease>,
    ) {
        if (!isSafeHttpsUrl(manifestUrl)) return
        runCatching {
            val req = Request.Builder()
                .url(manifestUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            val body = client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.byteStream()?.let { readManifestStream(it) }.orEmpty()
            }
            for ((_, release) in parseManifestJson(body)) {
                recordIfNewer(into, release)
            }
        }
    }

    internal fun recordIfNewer(
        into: MutableMap<String, PluginRemoteRelease>,
        candidate: PluginRemoteRelease,
    ) {
        val prev = into[candidate.protocolType]
        if (prev == null) {
            into[candidate.protocolType] = candidate
            return
        }
        val cmp = Semver.compare(candidate.latestVersion.trim(), prev.latestVersion.trim()) ?: return
        if (cmp > 0 || (cmp == 0 && prev.sha256.isBlank() &&
                (candidate.sha256.isNotBlank() || (prev.size <= 0L && candidate.size > 0L)))
        ) {
            into[candidate.protocolType] = candidate
        }
    }

    private fun pickBestAsset(assets: JSONArray?): Pair<String, Long>? {
        if (assets == null || assets.length() == 0) return null
        val apks = ArrayList<Triple<String, String, Long>>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            val size = asset.optLong("size", 0L).coerceAtLeast(0L)
            if (name.endsWith(".apk", ignoreCase = true) && isSafeHttpsUrl(url)) {
                apks.add(Triple(name, url, size))
            }
        }
        if (apks.isEmpty()) return null
        val abis = runCatching { Build.SUPPORTED_ABIS.toList() }.getOrDefault(emptyList())
        for (abi in abis) {
            apks.firstOrNull { (name, _, _) -> name.contains(abi, ignoreCase = true) }?.let { return it.second to it.third }
        }
        return (apks.firstOrNull { (name, _, _) -> name.contains("universal", ignoreCase = true) } ?: apks.first())
            .let { it.second to it.third }
    }
}
