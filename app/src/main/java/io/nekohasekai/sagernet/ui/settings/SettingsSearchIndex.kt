package io.nekohasekai.sagernet.ui.settings

import android.content.Context
import android.content.res.XmlResourceParser
import androidx.annotation.StringRes
import androidx.annotation.XmlRes
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.root.RootClient
import io.nekohasekai.sagernet.database.DataStore
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

internal enum class SettingsSearchAction {
    OPEN_SCREEN,
    OPEN_PLUGINS,
    OPEN_BACKUP,
    RESET_SETTINGS,
}

internal data class SettingsSearchEntry(
    val key: String,
    val title: String,
    val summary: String,
    val screenClass: String,
    val screenTitle: String,
    val categoryTitle: String,
    val action: SettingsSearchAction = SettingsSearchAction.OPEN_SCREEN,
) {
    val breadcrumb: String
        get() = if (categoryTitle.isNotEmpty() && !categoryTitle.equals(screenTitle, ignoreCase = true)) {
            "$screenTitle › $categoryTitle"
        } else {
            screenTitle
        }
}

/**
 * Dynamically indexes all preference XML screens using the active [Context] resources so search
 * always matches the current app language and reflects every real setting without stale lists.
 */
internal object SettingsSearchIndex {

    private const val NS_ANDROID = "http://schemas.android.com/apk/res/android"
    private const val NS_APP = "http://schemas.android.com/apk/res-auto"

    private data class ScreenSpec(
        val fragmentClass: String,
        @XmlRes val xmlRes: Int,
        @StringRes val titleRes: Int,
        val requiresRootVisibility: Boolean = false,
    )

    private val SCREENS = listOf(
        ScreenSpec(GeneralSettingsFragment::class.java.name, R.xml.settings_general, R.string.settings_general),
        ScreenSpec(VpnSettingsFragment::class.java.name, R.xml.settings_vpn, R.string.ui_vpn),
        ScreenSpec(ProxySettingsFragment::class.java.name, R.xml.settings_proxy, R.string.ui_proxy),
        ScreenSpec(NetworkActionsFragment::class.java.name, R.xml.settings_network_actions, R.string.network_actions),
        ScreenSpec(DnsSettingsFragment::class.java.name, R.xml.settings_dns, R.string.settings_dns),
        ScreenSpec(DnsAdvancedSettingsFragment::class.java.name, R.xml.settings_dns_advanced, R.string.dns_advanced),
        ScreenSpec(RoutingSettingsFragment::class.java.name, R.xml.settings_routing, R.string.settings_routing),
        ScreenSpec(WarpSettingsFragment::class.java.name, R.xml.settings_warp, R.string.cag_warp),
        ScreenSpec(CoreSettingsFragment::class.java.name, R.xml.settings_core, R.string.settings_core),
        ScreenSpec(PresetSettingsFragment::class.java.name, R.xml.settings_presets, R.string.settings_presets),
        ScreenSpec(SubscriptionSettingsFragment::class.java.name, R.xml.settings_subscriptions, R.string.subscriptions),
        ScreenSpec(TestingSettingsFragment::class.java.name, R.xml.settings_testing, R.string.settings_testing),
        ScreenSpec(AppearanceSettingsFragment::class.java.name, R.xml.settings_appearance, R.string.settings_appearance),
        ScreenSpec(AppUpdateSettingsFragment::class.java.name, R.xml.settings_app_update, R.string.settings_app_update),
        ScreenSpec(PluginsBackupSettingsFragment::class.java.name, R.xml.settings_plugins_backup, R.string.settings_backup_reset),
        ScreenSpec(RootSettingsFragment::class.java.name, R.xml.settings_root, R.string.root_settings, requiresRootVisibility = true),
    )

    fun build(context: Context): List<SettingsSearchEntry> {
        val showRoot = RootClient.available || DataStore.rootMode || DataStore.showRootOptions ||
            DataStore.rootVpnRedirect || DataStore.tproxyInboundEnable || DataStore.redirectInboundEnable
        val results = ArrayList<SettingsSearchEntry>(160)
        val seenKeys = HashSet<String>(160)

        for (spec in SCREENS) {
            if (spec.requiresRootVisibility && !showRoot) continue
            val screenTitle = context.getString(spec.titleRes)
            parseXmlScreen(context, spec.xmlRes, spec.fragmentClass, screenTitle, showRoot, results, seenKeys)
        }

        // Direct root-level entries that open dedicated screens/actions rather than XML sub-screens.
        val rootTitle = context.getString(R.string.settings)
        results.add(
            SettingsSearchEntry(
                key = "settingsPlugins",
                title = context.getString(R.string.plugins_manager_title),
                summary = context.getString(R.string.plugins_summary_empty, 7),
                screenClass = "",
                screenTitle = rootTitle,
                categoryTitle = context.getString(R.string.ui_advanced),
                action = SettingsSearchAction.OPEN_PLUGINS,
            )
        )
        results.add(
            SettingsSearchEntry(
                key = "settingsBackup",
                title = context.getString(R.string.settings_backup_reset),
                summary = context.getString(R.string.settings_backup_reset_sum),
                screenClass = PluginsBackupSettingsFragment::class.java.name,
                screenTitle = context.getString(R.string.settings_backup_reset),
                categoryTitle = context.getString(R.string.ui_maintenance),
                action = SettingsSearchAction.OPEN_BACKUP,
            )
        )
        results.add(
            SettingsSearchEntry(
                key = "resetSettings",
                title = context.getString(R.string.reset_settings),
                summary = context.getString(R.string.reset_settings_message),
                screenClass = "",
                screenTitle = rootTitle,
                categoryTitle = context.getString(R.string.ui_maintenance),
                action = SettingsSearchAction.RESET_SETTINGS,
            )
        )

        return results
    }

    private fun parseXmlScreen(
        context: Context,
        @XmlRes xmlRes: Int,
        screenClass: String,
        screenTitle: String,
        showRoot: Boolean,
        out: MutableList<SettingsSearchEntry>,
        seen: MutableSet<String>,
    ) {
        val parser: XmlResourceParser = try {
            context.resources.getXml(xmlRes)
        } catch (_: Exception) {
            return
        }
        try {
            var currentCategory = ""
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val tag = parser.name.orEmpty()
                    if (tag.endsWith("PreferenceCategory")) {
                        currentCategory = readAttrText(context, parser, "title")
                    } else if (tag != "PreferenceScreen") {
                        val key = readAttrText(context, parser, "key")
                        val title = readAttrText(context, parser, "title")
                        val summary = readAttrText(context, parser, "summary")
                        val fragmentAttr = readAttrText(context, parser, "fragment")
                        // Skip hidden root navigation entry on non-root devices.
                        val hiddenRoot = !showRoot && (key == "rootSettings" || fragmentAttr.endsWith("RootSettingsFragment"))
                        if (!hiddenRoot && title.isNotEmpty() && key.isNotEmpty()) {
                            val dedupe = "$screenClass::$key"
                            if (seen.add(dedupe)) {
                                out.add(
                                    SettingsSearchEntry(
                                        key = key,
                                        title = title,
                                        summary = summary,
                                        screenClass = screenClass,
                                        screenTitle = screenTitle,
                                        categoryTitle = currentCategory,
                                    )
                                )
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name.orEmpty().endsWith("PreferenceCategory")) {
                    currentCategory = ""
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // Keep already parsed entries if a single XML fails.
        } finally {
            parser.close()
        }
    }

    private fun readAttrText(context: Context, parser: XmlResourceParser, name: String): String {
        val resId = parser.getAttributeResourceValue(NS_APP, name, 0)
            .takeIf { it != 0 }
            ?: parser.getAttributeResourceValue(NS_ANDROID, name, 0)
        if (resId != 0) {
            return runCatching { context.getString(resId) }.getOrDefault("").trim()
        }
        val raw = parser.getAttributeValue(NS_APP, name)
            ?: parser.getAttributeValue(NS_ANDROID, name)
            ?: return ""
        return if (raw.startsWith("@")) "" else raw.trim()
    }

    fun search(entries: List<SettingsSearchEntry>, rawQuery: String): List<SettingsSearchEntry> {
        val normalizedQuery = normalize(rawQuery)
        if (normalizedQuery.isEmpty()) return emptyList()
        val tokens = normalizedQuery.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<Int, SettingsSearchEntry>>()
        for (entry in entries) {
            val titleN = normalize(entry.title)
            val summaryN = normalize(entry.summary)
            val categoryN = normalize(entry.categoryTitle)
            val screenN = normalize(entry.screenTitle)
            val keyN = normalize(entry.key)
            val combined = "$titleN $summaryN $categoryN $screenN $keyN"
            if (tokens.any { it !in combined }) continue

            val score = when {
                titleN.startsWith(normalizedQuery) -> 0
                normalizedQuery in titleN -> 1
                tokens.all { it in titleN } -> 2
                normalizedQuery in screenN || normalizedQuery in categoryN -> 3
                normalizedQuery in summaryN -> 4
                else -> 5
            }
            scored.add(score to entry)
        }
        scored.sortWith(compareBy<Pair<Int, SettingsSearchEntry>>({ it.first }, { it.second.title.lowercase(Locale.getDefault()) }))
        return scored.map { it.second }
    }

    /** Turkish-friendly case & diacritic folding so "sifre", "şifre", "İ", "ı", "I", "i" all match reliably. */
    internal fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        var lastSpace = true
        for (ch in text) {
            val mapped = when (ch) {
                'İ', 'I', 'ı', 'Î', 'î' -> 'i'
                'Ş', 'ş' -> 's'
                'Ğ', 'ğ' -> 'g'
                'Ü', 'ü' -> 'u'
                'Ö', 'ö' -> 'o'
                'Ç', 'ç' -> 'c'
                else -> ch.lowercaseChar()
            }
            if (mapped.isWhitespace()) {
                if (!lastSpace) {
                    sb.append(' ')
                    lastSpace = true
                }
            } else {
                sb.append(mapped)
                lastSpace = false
            }
        }
        return sb.toString().trim()
    }
}
