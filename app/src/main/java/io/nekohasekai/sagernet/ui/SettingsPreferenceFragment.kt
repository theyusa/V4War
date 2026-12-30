package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import io.nekohasekai.sagernet.ui.settings.SettingsRowAdapter
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.triggerFullRestart
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.ui.settings.applyExpressiveSettingsStyle
import io.nekohasekai.sagernet.utils.HapticHelper

/**
 * The settings root: one entry per sub-screen (io.nekohasekai.sagernet.ui.settings, opened by [SettingsFragment]),
 * the Protocol Plugins hub, backup/diagnostics, and the reset action.
 */
class SettingsPreferenceFragment : PreferenceFragmentCompat() {

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): androidx.recyclerview.widget.RecyclerView.Adapter<*> =
        SettingsRowAdapter(preferenceScreen)

    private var pluginsPref: Preference? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        listView.itemAnimator = null
        applyExpressiveSettingsStyle()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.preferenceDataStore = DataStore.configurationStore
        addPreferencesFromResource(R.xml.global_preferences)

        pluginsPref = findPreference<Preference>(KEY_PLUGINS)?.apply {
            setOnPreferenceClickListener {
                HapticHelper.perform(context, view, HapticHelper.HapticKind.HEADER)
                startActivity(Intent(requireContext(), PluginManagerActivity::class.java))
                true
            }
        }
        findPreference<Preference>(KEY_BACKUP)?.setOnPreferenceClickListener {
            HapticHelper.perform(context, view, HapticHelper.HapticKind.HEADER)
            (activity as? MainActivity)?.displayTools(ToolsFragment.TAB_BACKUP)
            true
        }

        findPreference<Preference>(KEY_RESET_SETTINGS)?.setOnPreferenceClickListener {
            HapticHelper.perform(context, view, HapticHelper.HapticKind.HEADER)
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

    override fun onStart() {
        super.onStart()
        refreshPluginSummary()
    }

    private fun refreshPluginSummary() {
        val pref = pluginsPref ?: return
        if (!isAdded) return
        val plugins = runCatching { PluginManager.listInstalledPlugins(requireContext()) }
            .getOrDefault(emptyList())
        val total = PluginManager.SUPPORTED_CATALOG.size
        pref.summary = if (plugins.isEmpty()) {
            getString(R.string.plugins_summary_empty, total)
        } else {
            getString(R.string.plugins_summary_installed, plugins.size)
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        HapticHelper.perform(context, view, HapticHelper.HapticKind.HEADER)
        return super.onPreferenceTreeClick(preference)
    }

    private companion object {
        const val KEY_PLUGINS = "settingsPlugins"
        const val KEY_BACKUP = "settingsBackup"
        const val KEY_RESET_SETTINGS = "resetSettings"
    }
}
