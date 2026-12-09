package io.nekohasekai.sagernet.plugin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import io.nekohasekai.sagernet.SagerNet

/**
 * Metadata descriptor for an installed external protocol plugin APK discovered via
 * [PluginManager.ACTION_PROTOCOL_PLUGIN].
 */
data class ProtocolPlugin(
    val packageName: String,
    val label: String,
    val protocolType: String,
    val schemes: List<String>,
    val binaryName: String,
    val versionName: String,
    val nativeLibraryDir: String = "",
)

/**
 * Discovers installed external protocol plugin APKs using the
 * `io.v4war.lite.plugin.ACTION_PROTOCOL_PLUGIN` intent and manifest meta-data
 * (`protocol_type`, `schemes`, `binary_name`).
 */
object PluginManager {

    const val ACTION_PROTOCOL_PLUGIN = "io.v4war.lite.plugin.ACTION_PROTOCOL_PLUGIN"

    const val META_PROTOCOL_TYPE = "io.v4war.lite.plugin.protocol_type"
    const val META_SCHEMES = "io.v4war.lite.plugin.schemes"
    const val META_BINARY_NAME = "io.v4war.lite.plugin.binary_name"

    private const val ALT_META_PROTOCOL_TYPE = "protocol_type"
    private const val ALT_META_SCHEMES = "schemes"
    private const val ALT_META_BINARY_NAME = "binary_name"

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
        val intent = Intent(ACTION_PROTOCOL_PLUGIN)
        val services = queryServices(pm, intent)
        val activities = queryActivities(pm, intent)

        val seen = HashSet<Pair<String, String>>()
        val result = ArrayList<ProtocolPlugin>()
        for (info in services + activities) {
            val compInfo = info.serviceInfo ?: info.activityInfo ?: continue
            val appInfo = compInfo.applicationInfo ?: continue
            val pkg = compInfo.packageName ?: continue
            val meta = compInfo.metaData
            val plugin = parsePlugin(
                packageName = pkg,
                label = info.loadLabel(pm).toString().ifBlank { pkg },
                meta = meta,
                versionName = resolveVersionName(pm, pkg),
                nativeLibraryDir = appInfo.nativeLibraryDir.orEmpty(),
            ) ?: continue
            if (seen.add(plugin.packageName to plugin.protocolType)) {
                result.add(plugin)
            }
        }
        return result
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
        val scheme = extractScheme(linkOrScheme) ?: return null
        return listInstalledPlugins(context).firstOrNull { plugin ->
            plugin.schemes.any { it.equals(scheme, ignoreCase = true) } ||
                plugin.protocolType.equals(scheme, ignoreCase = true)
        }
    }

    /** Null-safe variant usable from parser code that may run outside a live Android [Application] (e.g. JVM tests). */
    @JvmStatic
    fun findBySchemeOrNull(linkOrScheme: String): ProtocolPlugin? {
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
    ): ProtocolPlugin? {
        if (meta == null) return null
        val protocolType = (meta.getString(META_PROTOCOL_TYPE) ?: meta.getString(ALT_META_PROTOCOL_TYPE))
            ?.trim()?.lowercase().orEmpty()
        val binaryName = (meta.getString(META_BINARY_NAME) ?: meta.getString(ALT_META_BINARY_NAME))
            ?.trim().orEmpty()
        if (protocolType.isEmpty() || binaryName.isEmpty()) return null

        val rawSchemes = (meta.getString(META_SCHEMES) ?: meta.getString(ALT_META_SCHEMES)).orEmpty()
        val schemes = rawSchemes.split(',', ';', ' ')
            .map { it.trim().lowercase().removeSuffix("://") }
            .filter { it.isNotEmpty() }
            .distinct()
        return ProtocolPlugin(
            packageName = packageName,
            label = label,
            protocolType = protocolType,
            schemes = schemes.ifEmpty { listOf(protocolType) },
            binaryName = binaryName,
            versionName = versionName,
            nativeLibraryDir = nativeLibraryDir,
        )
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
    private fun resolveVersionName(pm: PackageManager, packageName: String): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getPackageInfo(packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")
}
