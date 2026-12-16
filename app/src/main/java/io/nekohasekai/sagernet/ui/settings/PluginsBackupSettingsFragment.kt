package io.nekohasekai.sagernet.ui.settings

import android.content.Intent
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.triggerFullRestart
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.ToolsFragment
import io.nekohasekai.sagernet.ui.WebDAVSettingsActivity

/**
 * Screen 6: Plugins, Backup & Reset (Installed Protocol Plugins list via [PluginManager],
 * Backup/Restore, WebDAV Settings, Diagnostics, and Reset Settings).
 */
class PluginsBackupSettingsFragment : SettingsScreenFragment(R.xml.settings_plugins_backup) {

    private lateinit var pluginsPref: Preference

    override fun bind() {
        pluginsPref = pref(KEY_INSTALLED_PLUGINS)
        pluginsPref.setOnPreferenceClickListener {
            showInstalledPluginsDialog()
            true
        }

        pref<Preference>(KEY_BACKUP).setOnPreferenceClickListener {
            (activity as? MainActivity)?.displayTools(ToolsFragment.TAB_BACKUP)
            true
        }

        pref<Preference>(KEY_WEBDAV).setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), WebDAVSettingsActivity::class.java))
            true
        }

        pref<Preference>(KEY_RESET_SETTINGS).setOnPreferenceClickListener {
            requireContext().confirmAction(
                getString(R.string.confirm_reset_settings),
                getString(R.string.reset_settings_message),
                R.string.confirm_restore,
            ) {
                DataStore.configurationStore.reset()
                triggerFullRestart(requireContext())
            }
            true
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPluginSummary()
    }

    private fun refreshPluginSummary() {
        if (!::pluginsPref.isInitialized || !isAdded) return
        val plugins = runCatching { PluginManager.listInstalledPlugins(requireContext()) }.getOrDefault(emptyList())
        pluginsPref.summary = if (plugins.isEmpty()) {
            getString(R.string.plugins_none_installed)
        } else {
            getString(R.string.plugins_installed_count, plugins.size)
        }
    }

    private fun showInstalledPluginsDialog() {
        val context = requireContext()
        val plugins = runCatching { PluginManager.listInstalledPlugins(context) }.getOrDefault(emptyList())
        val byProto = plugins.associateBy { it.protocolType.lowercase() }
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.plugins_installed_title)
            .setPositiveButton(android.R.string.ok, null)

        val items = ArrayList<String>()
        for (plugin in plugins) {
            val schemes = plugin.schemes.joinToString(", ").ifEmpty { "-" }
            val version = plugin.versionName.ifEmpty { "-" }
            items.add(
                getString(
                    R.string.plugins_item_format,
                    plugin.label.ifEmpty { plugin.packageName },
                    plugin.protocolType,
                    schemes,
                    plugin.packageName,
                    version,
                ),
            )
        }
        for (catalog in PluginManager.SUPPORTED_CATALOG) {
            if (byProto.containsKey(catalog.protocolType.lowercase())) continue
            items.add(
                getString(
                    R.string.plugins_catalog_missing_format,
                    catalog.displayName,
                    catalog.schemes.joinToString(", "),
                    getString(R.string.plugin_status_not_installed),
                ),
            )
        }
        builder.setItems(items.toTypedArray(), null)

        val dialog = builder.create()
        dialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        }
        dialog.show()
    }

    private companion object {
        const val KEY_INSTALLED_PLUGINS = "installedPlugins"
        const val KEY_BACKUP = "settingsBackup"
        const val KEY_WEBDAV = "settingsWebdav"
        const val KEY_RESET_SETTINGS = "resetSettings"
    }
}
