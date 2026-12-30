package io.nekohasekai.sagernet.database

import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.fetchText
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.route.RouteShare
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.RuleSets
import java.io.File
import java.io.IOException
import java.util.TreeSet

/**
 * The snapshot of https://github.com/throneproj/routeprofiles: `srslist.h` from the rule-set branch and the files
 * of the profile branch. CI bundles one into the assets (`routeprofiles/`); [refresh] keeps a newer copy in
 * `filesDir/routeprofiles/`, which wins over the bundle file by file.
 */
object RouteRepo {
    const val SRS_LIST = "srslist.h"
    const val FDEGHY_IRAN_URL = "builtin://fdeghy-iran"
    const val METACUBEX_RUSSIA_URL = "builtin://metacubex-russia"
    const val SAGERNET_RUSSIA_URL = "builtin://sagernet-russia"
    const val METACUBEX_CHINA_URL = "builtin://metacubex-china"
    const val METACUBEX_CHINA_GFW_URL = "builtin://metacubex-china-gfw"

    private data class BuiltinPreset(
        val country: String,
        val url: String,
        val name: String,
        val snapshotJson: String,
    )

    private val BUILTIN_PRESETS = listOf(
        BuiltinPreset(
            country = "Iran",
            url = FDEGHY_IRAN_URL,
            name = "Bypass Iran (FDeghy)",
            snapshotJson = """{"kind":"throne-route-profile","v":1,"name":"Bypass Iran (FDeghy)","default_outbound":"proxy","rules":[{"name":"Iran TLD (.ir)","type":"simple","action":"route","outbound":"direct","domain_suffix":[".ir"]},{"name":"Iran Rule-Sets (FDeghy)","type":"simple","action":"route","outbound":"direct","rule_set":["https://raw.githubusercontent.com/FDeghy/Iran-sing-box-rules/rule-set/geosite-ir.srs","https://raw.githubusercontent.com/FDeghy/Iran-sing-box-rules/rule-set/geoip-ir.srs"]}]}""",
        ),
        BuiltinPreset(
            country = "Russia",
            url = METACUBEX_RUSSIA_URL,
            name = "Bypass Russia (MetaCubeX)",
            snapshotJson = """{"kind":"throne-route-profile","v":1,"name":"Bypass Russia (MetaCubeX)","default_outbound":"proxy","rules":[{"name":"Russia TLD (.ru/.su/.рф)","type":"simple","action":"route","outbound":"direct","domain_suffix":[".ru",".su",".xn--p1ai"]},{"name":"Russia Rule-Sets (MetaCubeX)","type":"simple","action":"route","outbound":"direct","rule_set":["https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/category-ru.srs","https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geoip/ru.srs"]}]}""",
        ),
        BuiltinPreset(
            country = "Russia",
            url = SAGERNET_RUSSIA_URL,
            name = "Bypass Russia (SagerNet)",
            snapshotJson = """{"kind":"throne-route-profile","v":1,"name":"Bypass Russia (SagerNet)","default_outbound":"proxy","rules":[{"name":"Russia TLD (.ru/.su/.рф)","type":"simple","action":"route","outbound":"direct","domain_suffix":[".ru",".su",".xn--p1ai"]},{"name":"Russia Rule-Sets (SagerNet)","type":"simple","action":"route","outbound":"direct","rule_set":["https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-category-ru.srs","https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-ru.srs"]}]}""",
        ),
        BuiltinPreset(
            country = "China",
            url = METACUBEX_CHINA_URL,
            name = "Bypass China (MetaCubeX)",
            snapshotJson = """{"kind":"throne-route-profile","v":1,"name":"Bypass China (MetaCubeX)","default_outbound":"proxy","rules":[{"name":"China TLD (.cn)","type":"simple","action":"route","outbound":"direct","domain_suffix":[".cn"]},{"name":"China Rule-Sets (MetaCubeX)","type":"simple","action":"route","outbound":"direct","rule_set":["https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/cn.srs","https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geoip/cn.srs"]}]}""",
        ),
        BuiltinPreset(
            country = "China",
            url = METACUBEX_CHINA_GFW_URL,
            name = "Proxy GFW (MetaCubeX)",
            snapshotJson = """{"kind":"throne-route-profile","v":1,"name":"Proxy GFW (MetaCubeX)","default_outbound":"direct","rules":[{"name":"GFW Blocked (MetaCubeX)","type":"simple","action":"route","outbound":"proxy","rule_set":["https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/geosite/gfw.srs"]}]}""",
        ),
    )

    private val BUILTIN_BY_URL = BUILTIN_PRESETS.associateBy { it.url }

    fun isBuiltinUrl(url: String): Boolean = url.trim() in BUILTIN_BY_URL

    private const val DIR = "routeprofiles"
    private const val PROFILE_DIR = "profile"
    private const val REPO = "https://raw.githubusercontent.com/throneproj/routeprofiles"
    private const val PROFILE_URL_PREFIX = "$REPO/profile/"
    private const val SRS_LIST_URL = "$REPO/rule-set/$SRS_LIST"
    private const val LISTING_URL = "https://api.github.com/repos/throneproj/routeprofiles/contents/?ref=profile"
    private const val BUNDLE_PREFIX = "Profile_"

    private val PROFILE_URL = Regex("^(?i:https?://raw\\.githubusercontent\\.com/throneproj/routeprofiles)/profile/([^/?#]+)$")

    /** A `Profile_<Country>` file: the remote profiles "Download profiles" adds for that country. */
    class Bundle(val country: String, val entries: List<RouteShare.RemoteEntry>)

    private val cacheDir: File get() = File(app.filesDir, DIR)

    internal fun srsListFile(): File = File(cacheDir, SRS_LIST)

    /** A bundled snapshot file (`assets/routeprofiles/<path>`), null when the build has none. */
    internal fun readAsset(path: String): String? = try {
        app.assets.open("$DIR/$path").bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        null
    }

    fun bundles(): List<Bundle> {
        val byCountry = BUILTIN_PRESETS.groupBy { it.country.lowercase() }
        val seenCountries = HashSet<String>()
        val list = profileFileNames().filter { it.startsWith(BUNDLE_PREFIX) }.mapNotNull { file ->
            val text = profileFile(file) ?: return@mapNotNull null
            val entries = try {
                RouteShare.fromRemoteRoutesLink(text)
            } catch (e: IllegalArgumentException) {
                Logs.w("route bundle $file: ${e.message}")
                null
            } ?: return@mapNotNull null
            val country = file.removePrefix(BUNDLE_PREFIX).replace('_', ' ')
            val key = country.lowercase()
            seenCountries.add(key)
            val extras = byCountry[key].orEmpty()
                .filter { preset -> entries.none { it.url == preset.url } }
                .map { RouteShare.RemoteEntry(it.url, it.name) }
            Bundle(country, entries + extras)
        }.toMutableList()
        for ((key, presets) in byCountry) {
            if (key !in seenCountries && presets.isNotEmpty()) {
                list.add(Bundle(presets.first().country, presets.map { RouteShare.RemoteEntry(it.url, it.name) }))
            }
        }
        return list
    }

    /** The snapshot's content for a `raw.githubusercontent.com/throneproj/routeprofiles/profile/<file>` URL or built-in preset. */
    fun snapshot(url: String): String? {
        val trimmed = url.trim()
        BUILTIN_BY_URL[trimmed]?.let { return it.snapshotJson }
        val file = PROFILE_URL.matchEntire(trimmed)?.groupValues?.get(1) ?: return null
        return profileFile(file)
    }

    /**
     * Downloads srslist.h and every profile-branch file through the rule-set mirror into the runtime copy. The
     * branch is listed through the GitHub API, or taken from the snapshot's file names when the API is unreachable.
     * Returns the errors, one per line, or null.
     */
    fun refresh(): String? {
        val mirror = DataStore.rulesetMirror
        val errors = ArrayList<String>()
        val viaProxy = if (DataStore.rulesetDownloadAfterVpn) {
            DataStore.serviceState.connected
        } else {
            io.nekohasekai.sagernet.ktx.appRequestsViaProxy()
        }
        try {
            val text = fetchWithMirrorFallback(SRS_LIST_URL, mirror, viaProxy)
            if (RuleSetCatalog.parseSrsList(text).size == 0) {
                errors.add("$SRS_LIST: no rule-sets in the download")
            } else {
                writeAtomically(srsListFile(), text)
            }
        } catch (e: Exception) {
            errors.add("$SRS_LIST: ${e.readableMessage}")
        }
        val names = try {
            listProfileBranch(viaProxy)
        } catch (e: Exception) {
            Logs.w("routeprofiles listing: ${e.readableMessage}")
            null
        } ?: profileFileNames()
        val profileDir = File(cacheDir, PROFILE_DIR)
        for (name in names) {
            try {
                writeAtomically(
                    File(profileDir, name),
                    fetchWithMirrorFallback(PROFILE_URL_PREFIX + name, mirror, viaProxy),
                )
            } catch (e: Exception) {
                errors.add("$name: ${e.readableMessage}")
            }
        }
        RouteManager.invalidateCatalog()
        return errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun fetchWithMirrorFallback(url: String, mirror: Int, viaProxy: Boolean): String {
        var lastError: Exception? = null
        for (candidate in RuleSets.mirrorCandidates(url, mirror)) {
            try {
                return fetchText(candidate, viaProxy = viaProxy).body
            } catch (e: Exception) {
                lastError = e
                Logs.w("routeprofiles mirror failed ($candidate): ${e.readableMessage}")
            }
        }
        throw lastError ?: IOException("no mirror succeeded for $url")
    }

    private fun listProfileBranch(viaProxy: Boolean): List<String>? {
        val listing = JsonInput.parseValue(fetchText(LISTING_URL, viaProxy = viaProxy).body) as? JsonArray ?: return null
        val names = listing.mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            entry.string("name").takeIf { entry.string("type") == "file" && isPlainFileName(it) }
        }
        return names.takeIf { it.isNotEmpty() }
    }

    private fun profileFile(name: String): String? {
        if (!isPlainFileName(name)) return null
        val file = File(File(cacheDir, PROFILE_DIR), name)
        if (file.isFile) {
            try {
                return file.readText()
            } catch (e: IOException) {
                Logs.w(e)
            }
        }
        return readAsset("$PROFILE_DIR/$name")
    }

    private fun profileFileNames(): Set<String> {
        val names = TreeSet<String>()
        File(cacheDir, PROFILE_DIR).list()?.let { names.addAll(it) }
        try {
            app.assets.list("$DIR/$PROFILE_DIR")?.let { names.addAll(it) }
        } catch (e: IOException) {
            Logs.w(e)
        }
        return names.filterTo(TreeSet()) { isPlainFileName(it) && !it.endsWith(".tmp") }
    }

    private fun isPlainFileName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && name.none { it == '/' || it == '\\' }

    private fun writeAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot write ${file.name}")
        }
    }
}
