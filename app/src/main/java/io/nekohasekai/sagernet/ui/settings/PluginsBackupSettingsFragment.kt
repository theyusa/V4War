package io.nekohasekai.sagernet.ui.settings

import android.content.Intent
import androidx.preference.Preference
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.triggerFullRestart
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.ToolsFragment
import io.nekohasekai.sagernet.ui.WebDAVSettingsActivity

/**
 * Backup, Diagnostics & Reset settings screen (Backup/Restore, WebDAV Settings, Diagnostics, and Reset).
 */
class PluginsBackupSettingsFragment : SettingsScreenFragment(R.xml.settings_plugins_backup) {

    override fun bind() {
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

    private companion object {
        const val KEY_BACKUP = "settingsBackup"
        const val KEY_WEBDAV = "settingsWebdav"
        const val KEY_RESET_SETTINGS = "resetSettings"
    }
}
