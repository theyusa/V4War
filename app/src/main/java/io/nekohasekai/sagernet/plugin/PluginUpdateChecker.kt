package io.nekohasekai.sagernet.plugin

import android.os.Build
import io.nekohasekai.sagernet.update.Semver
import io.nekohasekai.sagernet.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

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
    private val TAG_VERSION_REGEX = Regex("""^([a-z0-9_-]+?)[-_]v([0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+][a-zA-Z0-9.-]+)?)$""", RegexOption.IGNORE_CASE)

    @Volatile
    private var cachedAtMs: Long = 0L
    private val cachedReleases = ConcurrentHashMap<String, PluginRemoteRelease>()

    @JvmStatic
    fun resolveStatus(
        @Suppress("UNUSED_PARAMETER") entry: PluginCatalogEntry?,
        installed: ProtocolPlugin?,
        remote: PluginRemoteRelease? = null,
    ): PluginResolvedStatus {
        val targetVersion = remote?.latestVersion?.takeIf { it.isNotBlank() }
        val downloadUrl = remote?.downloadUrl?.takeIf { it.isNotBlank() }
            ?: PluginManager.PLUGIN_RELEASES_URL
        val pkgName = installed?.packageName?.ifBlank { null }
            ?: remote?.packageName?.ifBlank { null }
            ?: entry?.protocolType?.takeIf { it.isNotBlank() }?.let { "tr.theyusa.v4war.plugin.${it.lowercase()}" }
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
        if (!forceRefresh && cachedReleases.isNotEmpty() && now - cachedAtMs < CACHE_TTL_MS) {
            return cachedReleases.toMap()
        }
        val fresh = withContext(Dispatchers.IO) {
            runCatching { queryGithubReleases() }.getOrDefault(emptyMap())
        }
        if (fresh.isNotEmpty()) {
            cachedReleases.clear()
            cachedReleases.putAll(fresh)
            cachedAtMs = System.currentTimeMillis()
        } else if (forceRefresh) {
            cachedAtMs = System.currentTimeMillis()
        }
        return if (fresh.isNotEmpty()) fresh else cachedReleases.toMap()
    }

    private fun queryGithubReleases(): Map<String, PluginRemoteRelease> {
        val client = UpdateChecker.httpClient(timeoutSeconds = 8)
        val req = Request.Builder()
            .url(RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .build()
        val bodyText = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyMap()
            resp.body?.string().orEmpty()
        }
        if (bodyText.isBlank()) return emptyMap()

        val result = HashMap<String, PluginRemoteRelease>()
        val releases = JSONArray(bodyText)
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name").trim()
            val htmlUrl = rel.optString("html_url").ifBlank { PluginManager.PLUGIN_RELEASES_URL }
            val assets = rel.optJSONArray("assets")

            // Optional manifest inside a release asset overrides individual tag guesses.
            if (assets != null) {
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    if (asset.optString("name") == MANIFEST_NAME) {
                        val manifestUrl = asset.optString("browser_download_url")
                        if (manifestUrl.isNotBlank()) {
                            parseManifestInto(client, manifestUrl, result)
                        }
                    }
                }
            }

            val match = TAG_VERSION_REGEX.matchEntire(tag) ?: continue
            val proto = match.groupValues[1].lowercase()
            val ver = match.groupValues[2]
            val bestAsset = pickBestAsset(assets)
            val downloadUrl = bestAsset?.first ?: htmlUrl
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
            val url = item.optString("downloadUrl").ifBlank { PluginManager.PLUGIN_RELEASES_URL }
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
        runCatching {
            val body = client.newCall(Request.Builder().url(manifestUrl).build()).execute().use { r ->
                if (!r.isSuccessful) "" else r.body?.string().orEmpty()
            }
            for ((_, release) in parseManifestJson(body)) {
                recordIfNewer(into, release)
            }
        }
    }

    private fun recordIfNewer(
        into: MutableMap<String, PluginRemoteRelease>,
        candidate: PluginRemoteRelease,
    ) {
        val prev = into[candidate.protocolType]
        if (prev == null || isNewerVersion(candidate.latestVersion, prev.latestVersion)) {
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
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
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
