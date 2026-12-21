package io.nekohasekai.sagernet.plugin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import androidx.core.content.pm.PackageInfoCompat
import io.nekohasekai.sagernet.R
import java.security.MessageDigest
import io.nekohasekai.sagernet.SagerNet

/**
 * Catalog entry for an external protocol plugin supported by V4War's plugin bridge.
 */
data class PluginCatalogEntry(
    val protocolType: String,
    val displayName: String,
    val schemes: List<String>,
    val summary: String,
    val category: String = "",
)

/**
 * Match result when an imported URI scheme belongs to an uninstalled catalog protocol plugin.
 */
data class MissingPluginMatch(
    val entry: PluginCatalogEntry,
    val scheme: String,
)

/**
 * Metadata descriptor for an installed external protocol plugin APK discovered via
 * [PluginManager.ACTION_V4WAR_PLUGIN], [PluginManager.ACTION_PROTOCOL_PLUGIN], or
 * [PluginManager.ACTION_SAGERNET_PLUGIN].
 */
data class ProtocolPlugin(
    val packageName: String,
    val label: String,
    val protocolType: String,
    val schemes: List<String>,
    val binaryName: String,
    val versionName: String,
    val nativeLibraryDir: String = "",
    val versionCode: Long = 0L,
    val settingsActivity: String? = null,
    val signerSha256: Set<String> = emptySet(),
    val trustedSigner: Boolean = false,
)

/**
 * Discovers installed external protocol plugin APKs using V4War, legacy V4War Lite,
 * and SagerNet/Matsuri native plugin intent actions & metadata.
 */
object PluginManager {

    const val ACTION_V4WAR_PLUGIN = "tr.theyusa.v4war.plugin.ACTION_PROTOCOL_PLUGIN"
    const val ACTION_V4WAR_PLUGIN_SETTINGS = "tr.theyusa.v4war.plugin.ACTION_PLUGIN_SETTINGS"
    const val ACTION_PROTOCOL_PLUGIN = "io.v4war.lite.plugin.ACTION_PROTOCOL_PLUGIN"
    const val ACTION_SAGERNET_PLUGIN = "io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN"

    const val META_V4WAR_PROTOCOL_TYPE = "tr.theyusa.v4war.plugin.protocol_type"
    const val META_V4WAR_SCHEMES = "tr.theyusa.v4war.plugin.schemes"
    const val META_V4WAR_BINARY_NAME = "tr.theyusa.v4war.plugin.binary_name"

    const val META_PROTOCOL_TYPE = "io.v4war.lite.plugin.protocol_type"
    const val META_SCHEMES = "io.v4war.lite.plugin.schemes"
    const val META_BINARY_NAME = "io.v4war.lite.plugin.binary_name"

    const val META_SAGERNET_ID = "io.nekohasekai.sagernet.plugin.id"
    const val META_SAGERNET_EXECUTABLE = "io.nekohasekai.sagernet.plugin.executable_path"

    const val PLUGIN_REPO_URL = "https://github.com/theyusa/v4war-plugins"
    const val PLUGIN_RELEASES_URL = "https://github.com/theyusa/v4war-plugins/releases"

    private const val ALT_META_PROTOCOL_TYPE = "protocol_type"
    private const val ALT_META_SCHEMES = "schemes"
    private const val ALT_META_BINARY_NAME = "binary_name"

    @JvmField
    val SUPPORTED_CATALOG: List<PluginCatalogEntry> = listOf(
        PluginCatalogEntry("juicity", "Juicity", listOf("juicity"), "QUIC-based proxy protocol", "QUIC"),
        PluginCatalogEntry("mieru", "Mieru", listOf("mieru", "mierus"), "TCP/UDP multiplexed encrypted proxy", "TCP/UDP"),
        PluginCatalogEntry("naive", "NaiveProxy", listOf("naive", "naive+https", "naive+quic"), "Chromium network stack HTTP/2 & HTTP/3 proxy", "HTTP/2 · HTTP/3"),
        PluginCatalogEntry("dnstt", "DNSTT", listOf("dnst", "dnstt"), "DNS tunnel over DoH/DoT/UDP", "DNS Tunnel"),
        PluginCatalogEntry("masterdns", "MasterDNS", listOf("masterdns", "stormdns"), "Multi-resolver encrypted DNS tunnel", "DNS Tunnel"),
        PluginCatalogEntry("slipnet", "SlipNet", listOf("slipnet", "slipnet-enc", "slipnet-bundle-enc"), "Slipstream/SlipNet DNS tunnel", "DNS Tunnel"),
        PluginCatalogEntry("tor", "Tor", listOf("tor"), "Onion routing daemon via pluggable transports", "Onion"),
    )

    // Both application variants use the same separately signed protocol APKs.
    internal const val PLUGIN_RELEASE_SHA256 =
        "f84f9597aeb22db18d7d030df08b3a2f764b03aea3cfc55260a719fccdb3791d"

    internal fun officialPackage(protocol: String): String? =
        findCatalogEntry(protocol)?.let { "tr.theyusa.v4war.plugin." + it.protocolType }

    internal fun isTrustedSigner(
        protocol: String,
        packageName: String,
        pluginSigners: Set<String>,
        hostSigners: Set<String>,
    ): Boolean {
        if (packageName.startsWith("tr.theyusa.v4war.plugin.")) {
            return packageName == officialPackage(protocol) && pluginSigners == setOf(PLUGIN_RELEASE_SHA256)
        }
        return hostSigners.isNotEmpty() && pluginSigners == hostSigners
    }

    @JvmStatic
    fun findCatalogEntry(protocolType: String): PluginCatalogEntry? {
        val target = protocolType.trim().lowercase()
        if (target.isEmpty()) return null
        return SUPPORTED_CATALOG.firstOrNull { it.protocolType.equals(target, ignoreCase = true) }
    }

    /** Looks up a catalog entry whose schemes or protocolType match [schemeOrLink]. */
    @JvmStatic
    fun findCatalogByScheme(schemeOrLink: String): PluginCatalogEntry? {
        val scheme = extractScheme(schemeOrLink) ?: return null
        return SUPPORTED_CATALOG.firstOrNull { entry ->
            entry.schemes.any { it.equals(scheme, ignoreCase = true) } ||
                entry.protocolType.equals(scheme, ignoreCase = true)
        }
    }

    /**
     * Scans lines in [text] and returns the first scheme belonging to a supported catalog plugin
     * that is NOT currently installed on this device.
     */
    @JvmStatic
    fun findMissingPluginMatch(context: Context?, text: String): MissingPluginMatch? {
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("#")) continue
            val idx = line.indexOf("://")
            if (idx <= 0) continue
            val scheme = line.substring(0, idx).trim().lowercase()
            val dnstProto = PluginOutbound.resolveDnstTarget(line)?.first
            val catalog = dnstProto?.let(::findCatalogEntry) ?: findCatalogByScheme(scheme) ?: continue
            val byScheme = if (context != null) findByScheme(context, line) else findBySchemeOrNull(line)
            val byProto = if (context != null) findByProtocol(context, catalog.protocolType) else findByProtocolOrNull(catalog.protocolType)
            if (byScheme == null && byProto == null) {
                return MissingPluginMatch(catalog, scheme)
            }
        }
        return null
    }

    /**
     * Returns a [MissingPluginMatch] only when [text] contains at least one link and every
     * non-empty/non-comment line in [text] points to an uninstalled catalog protocol plugin.
     */
    @JvmStatic
    fun isOnlyMissingPluginLinks(context: Context?, text: String): MissingPluginMatch? {
        var firstMatch: MissingPluginMatch? = null
        var hasLines = false
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("#")) continue
            hasLines = true
            val idx = line.indexOf("://")
            if (idx <= 0) return null
            val scheme = line.substring(0, idx).trim().lowercase()
            val dnstProto = PluginOutbound.resolveDnstTarget(line)?.first
            val catalog = dnstProto?.let(::findCatalogEntry) ?: findCatalogByScheme(scheme) ?: return null
            val installed = if (context != null) {
                findByScheme(context, line) ?: findByProtocol(context, catalog.protocolType)
            } else {
                findBySchemeOrNull(line) ?: findByProtocolOrNull(catalog.protocolType)
            }
            if (installed != null) return null
            if (firstMatch == null) {
                firstMatch = MissingPluginMatch(catalog, scheme)
            }
        }
        return if (hasLines) firstMatch else null
    }

    /** Returns the drawable icon resource associated with [protocolType]. */
    @JvmStatic
    fun iconResFor(protocolType: String): Int = when (protocolType.trim().lowercase()) {
        "juicity" -> R.drawable.ic_baseline_speed_24
        "mieru" -> R.drawable.ic_baseline_stream_24
        "tor" -> R.drawable.ic_protocol_tor
        "naive" -> R.drawable.ic_protocol_naive
        "dnstt" -> R.drawable.ic_action_dns
        "masterdns" -> R.drawable.ic_hardware_router
        "slipnet" -> R.drawable.ic_baseline_multiple_stop_24
        else -> R.drawable.ic_baseline_extension_24
    }

    private val QUERY_ACTIONS = listOf(
        ACTION_V4WAR_PLUGIN,
        ACTION_PROTOCOL_PLUGIN,
        ACTION_SAGERNET_PLUGIN,
    )

    @Volatile
    private var overridePlugins: List<ProtocolPlugin>? = null

    /** Installs a fixed plugin list for JVM unit testing; pass null to restore package manager discovery. */
    @JvmStatic
    fun setPluginsForTest(plugins: List<ProtocolPlugin>?) {
        overridePlugins = plugins
    }

    /**
     * Lists all installed external protocol plugins. Returns an empty list if none are installed.
     */
    @JvmStatic
    fun listInstalledPlugins(context: Context): List<ProtocolPlugin> {
        overridePlugins?.let { return it }
        val pm = context.packageManager ?: return emptyList()

        val hostSigners = signerDigests(pm, context.packageName)
        val signerCache = HashMap<String, Set<String>>()
        val seen = HashMap<Pair<String, String>, Int>()
        val result = ArrayList<ProtocolPlugin>()
        for ((actionIndex, action) in QUERY_ACTIONS.withIndex()) {
            val intent = Intent(action)
            val candidates = queryServices(pm, intent) + queryActivities(pm, intent) + queryProviders(pm, intent)
            for (info in candidates) {
                val compInfo = info.serviceInfo ?: info.activityInfo ?: info.providerInfo ?: continue
                val appInfo = compInfo.applicationInfo ?: continue
                val pkg = compInfo.packageName ?: continue
                val (versionName, versionCode) = resolveVersionInfo(pm, pkg)
                val pluginSigners = signerCache.getOrPut(pkg) { signerDigests(pm, pkg) }
                val parsed = parsePlugin(
                    packageName = pkg,
                    label = info.loadLabel(pm).toString().ifBlank { pkg },
                    meta = compInfo.metaData,
                    versionName = versionName,
                    nativeLibraryDir = appInfo.nativeLibraryDir.orEmpty(),
                    versionCode = versionCode,
                    settingsActivity = resolveSettingsActivity(pm, pkg),
                    signerSha256 = pluginSigners,
                ) ?: continue
                val trusted = isTrustedSigner(parsed.protocolType, pkg, pluginSigners, hostSigners)
                if (pkg.startsWith("tr.theyusa.v4war.plugin.") && !trusted) continue
                val plugin = parsed.copy(trustedSigner = trusted)
                val key = plugin.packageName to plugin.protocolType
                if (key !in seen) {
                    seen[key] = actionIndex
                    result.add(plugin)
                } else if (actionIndex < (seen[key] ?: Int.MAX_VALUE)) {
                    seen[key] = actionIndex
                }
            }
        }
        return sortPlugins(result, seen)
    }

    /** Looks up an installed plugin handling [protocolType] (case-insensitive). */
    @JvmStatic
    fun findByProtocol(context: Context, protocolType: String): ProtocolPlugin? {
        val target = protocolType.trim().lowercase()
        if (target.isEmpty()) return null
        return listInstalledPlugins(context).firstOrNull { it.protocolType.equals(target, ignoreCase = true) }
    }

    /** Looks up an installed plugin handling the scheme of [linkOrScheme] (e.g. `hy2://...` or `hy2`). */
    @JvmStatic
    fun findByScheme(context: Context, linkOrScheme: String): ProtocolPlugin? {
        PluginOutbound.resolveDnstTarget(linkOrScheme)?.first?.let { dnstProto ->
            return findByProtocol(context, dnstProto)
        }
        val scheme = extractScheme(linkOrScheme) ?: return null
        return listInstalledPlugins(context).firstOrNull { plugin ->
            plugin.schemes.any { it.equals(scheme, ignoreCase = true) } ||
                plugin.protocolType.equals(scheme, ignoreCase = true)
        }
    }

    /** Null-safe variant usable from parser code that may run outside a live Android [Application] (e.g. JVM tests). */
    @JvmStatic
    fun findBySchemeOrNull(linkOrScheme: String): ProtocolPlugin? {
        PluginOutbound.resolveDnstTarget(linkOrScheme)?.first?.let { dnstProto ->
            return findByProtocolOrNull(dnstProto)
        }
        val scheme = extractScheme(linkOrScheme) ?: return null
        overridePlugins?.let { list ->
            return list.firstOrNull { p ->
                p.schemes.any { it.equals(scheme, ignoreCase = true) } ||
                    p.protocolType.equals(scheme, ignoreCase = true)
            }
        }
        val appCtx = runCatching { SagerNet.application }.getOrNull() ?: return null
        return findByScheme(appCtx, linkOrScheme)
    }

    @JvmStatic
    fun findByProtocolOrNull(protocolType: String): ProtocolPlugin? {
        val target = protocolType.trim().lowercase()
        if (target.isEmpty()) return null
        overridePlugins?.let { list ->
            return list.firstOrNull { it.protocolType.equals(target, ignoreCase = true) }
        }
        val appCtx = runCatching { SagerNet.application }.getOrNull() ?: return null
        return findByProtocol(appCtx, target)
    }

    internal fun parsePlugin(
        packageName: String,
        label: String,
        meta: Bundle?,
        versionName: String,
        nativeLibraryDir: String,
        versionCode: Long = 0L,
        settingsActivity: String? = null,
        signerSha256: Set<String> = emptySet(),
        trustedSigner: Boolean = false,
    ): ProtocolPlugin? {
        if (meta == null) return null
        val values = HashMap<String, String?>(12)
        for (key in METADATA_KEYS) {
            meta.getString(key)?.let { values[key] = it }
        }
        return parsePluginMetadata(
            packageName, label, values, versionName, nativeLibraryDir, versionCode, settingsActivity,
            signerSha256, trustedSigner,
        )
    }

    @JvmStatic
    fun parsePluginMetadata(
        packageName: String,
        label: String,
        values: Map<String, String?>,
        versionName: String = "",
        nativeLibraryDir: String = "",
        versionCode: Long = 0L,
        settingsActivity: String? = null,
        signerSha256: Set<String> = emptySet(),
        trustedSigner: Boolean = false,
    ): ProtocolPlugin? {
        val rawProtocol = (
            values[META_V4WAR_PROTOCOL_TYPE]
                ?: values[META_PROTOCOL_TYPE]
                ?: values[ALT_META_PROTOCOL_TYPE]
                ?: values[META_SAGERNET_ID]?.removeSuffix("-plugin")
            )?.trim()?.lowercase().orEmpty()
        if (rawProtocol.isEmpty()) return null

        val binaryName = (
            values[META_V4WAR_BINARY_NAME]
                ?: values[META_BINARY_NAME]
                ?: values[ALT_META_BINARY_NAME]
                ?: values[META_SAGERNET_EXECUTABLE]
            )?.trim().orEmpty().ifEmpty {
            if (values[META_SAGERNET_ID] != null) "lib$rawProtocol.so" else ""
        }
        if (!isSafeBinaryName(binaryName)) return null

        val rawSchemes = (
            values[META_V4WAR_SCHEMES]
                ?: values[META_SCHEMES]
                ?: values[ALT_META_SCHEMES]
            ).orEmpty()
        val parsedSchemes = rawSchemes.split(',', ';', ' ')
            .map { it.trim().lowercase().removeSuffix("://") }
            .filter { it.isNotEmpty() }
            .distinct()
        val catalogSchemes = SUPPORTED_CATALOG.firstOrNull { it.protocolType == rawProtocol }?.schemes
        return ProtocolPlugin(
            packageName = packageName,
            label = label,
            protocolType = rawProtocol,
            schemes = parsedSchemes.ifEmpty { catalogSchemes ?: listOf(rawProtocol) },
            binaryName = binaryName,
            versionName = versionName,
            nativeLibraryDir = nativeLibraryDir,
            versionCode = versionCode,
            settingsActivity = settingsActivity,
            signerSha256 = signerSha256,
            trustedSigner = trustedSigner,
        )
    }

    /**
     * Deterministic plugin ordering: verified trusted signer first, then higher-priority intent action,
     * then higher versionCode, then lexicographical packageName.
     */
    internal fun sortPlugins(
        plugins: List<ProtocolPlugin>,
        actionPriority: Map<Pair<String, String>, Int> = emptyMap(),
    ): List<ProtocolPlugin> = plugins.sortedWith(
        compareByDescending<ProtocolPlugin> { it.trustedSigner }
            .thenBy { actionPriority[it.packageName to it.protocolType] ?: Int.MAX_VALUE }
            .thenByDescending { it.versionCode }
            .thenBy { it.packageName }
    )

    private val METADATA_KEYS = listOf(
        META_V4WAR_PROTOCOL_TYPE,
        META_V4WAR_SCHEMES,
        META_V4WAR_BINARY_NAME,
        META_PROTOCOL_TYPE,
        META_SCHEMES,
        META_BINARY_NAME,
        ALT_META_PROTOCOL_TYPE,
        ALT_META_SCHEMES,
        ALT_META_BINARY_NAME,
        META_SAGERNET_ID,
        META_SAGERNET_EXECUTABLE,
    )

    @JvmStatic
    fun isSafeBinaryName(binaryName: String): Boolean {
        val trimmed = binaryName.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return false
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") || trimmed.contains('\u0000')) {
            return false
        }
        return true
    }

    internal fun extractScheme(linkOrScheme: String): String? {
        val idx = linkOrScheme.indexOf("://")
        val raw = if (idx > 0) linkOrScheme.substring(0, idx) else linkOrScheme
        val trimmed = raw.trim().lowercase()
        return trimmed.takeIf { it.isNotEmpty() }
    }

    @Suppress("DEPRECATION")
    private fun queryServices(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            pm.queryIntentActivities(intent, PackageManager.GET_META_DATA)
        }

    @Suppress("DEPRECATION")
    private fun queryProviders(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentContentProviders(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            pm.queryIntentContentProviders(intent, PackageManager.GET_META_DATA)
        }

    @Suppress("DEPRECATION")
    private fun resolveVersionInfo(pm: PackageManager, packageName: String): Pair<String, Long> = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getPackageInfo(packageName, 0)
        }
        info.versionName.orEmpty() to PackageInfoCompat.getLongVersionCode(info)
    }.getOrDefault("" to 0L)

    @Suppress("DEPRECATION")
    private fun signerDigests(pm: PackageManager, packageName: String): Set<String> = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageInfo(packageName, flags)
        }
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        signatures?.mapTo(HashSet()) { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        } ?: emptySet()
    }.getOrDefault(emptySet())

    @Suppress("DEPRECATION")
    private fun resolveSettingsActivity(pm: PackageManager, packageName: String): String? = runCatching {
        val intent = Intent(ACTION_V4WAR_PLUGIN_SETTINGS).setPackage(packageName)
        val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(intent, 0)
        }
        matches.firstOrNull()?.activityInfo?.name
    }.getOrNull()
}
