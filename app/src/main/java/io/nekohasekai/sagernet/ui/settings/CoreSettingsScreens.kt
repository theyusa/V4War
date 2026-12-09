package io.nekohasekai.sagernet.ui.settings

import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.preference.PreferenceDataStore
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupSort
import io.nekohasekai.sagernet.database.GroupSortMethod
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.needRestart
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.outbound.common.TlsChecks
import io.nekohasekai.sagernet.ui.profile.keepUnlistedValue
import moe.matsuri.nb4a.ui.LongClickListPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference

/**
 * Screen 2: Core & Security (Default Core selector, unified Log Level, Global Allow Insecure,
 * uTLS fingerprint, simple TLS Fragment toggle, simple Mux toggle, and Traffic Stats).
 */
class CoreSettingsFragment : SettingsScreenFragment(R.xml.settings_core) {

    // After the write, so the sort reads the new value: Type/Security keys depend on skip_cert.
    private val skipCertListener = object : OnPreferenceDataStoreChangeListener {
        override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
            if (key != SettingsRegistry.SKIP_CERT.key) return
            runOnIoDispatcher {
                for (group in SagerDatabase.groupDao.allGroups()) {
                    val method = group.sort.method
                    if (method == GroupSortMethod.BY_TYPE || method == GroupSortMethod.BY_SECURITY) {
                        GroupSort.resortLater(group.id)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        DataStore.configurationStore.unregisterChangeListener(skipCertListener)
        super.onDestroy()
    }

    override fun bind() {
        DataStore.configurationStore.registerChangeListener(skipCertListener)

        reloadOn(
            KEY_DEFAULT_CORE,
            SettingsRegistry.SKIP_CERT.key,
            SettingsRegistry.FRAGMENT_DEFAULT_ON.key,
            SettingsRegistry.UTLS_FINGERPRINT.key,
            SettingsRegistry.ENABLE_STATS.key,
            SettingsRegistry.DISABLE_TRAFFIC_STATS.key,
        )

        val logLevel = pref<LongClickListPreference>(SettingsRegistry.LOG_LEVEL.key)
        logLevel.dialogLayoutResource = R.layout.layout_loglevel_help
        logLevel.setOnPreferenceChangeListener { _, newValue ->
            DataStore.xrayLogLevel = mapUnifiedLogLevelToXray(newValue?.toString().orEmpty())
            needRestart()
            true
        }
        logLevel.setOnLongClickListener {
            if (context == null) return@setOnLongClickListener true
            val view = EditText(context).apply {
                inputType = EditorInfo.TYPE_CLASS_NUMBER
                var size = DataStore.logBufSize
                if (size == 0) size = moe.matsuri.nb4a.utils.CoreLog.DEFAULT_SIZE_KB
                setText(size.toString())
            }
            val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.log_buffer_size)
                .setView(view)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    DataStore.logBufSize = view.text.toString().toIntOrNull()?.takeIf { it > 0 }
                        ?.coerceIn(moe.matsuri.nb4a.utils.CoreLog.MIN_SIZE_KB, moe.matsuri.nb4a.utils.CoreLog.MAX_SIZE_KB) ?: 50
                    needRestart()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            dialog.setOnShowListener {
                ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
            }
            dialog.show()
            true
        }

        // Preserve unlisted desktop uTLS values cleanly.
        pref<SimpleMenuPreference>(SettingsRegistry.UTLS_FINGERPRINT.key).keepUnlistedValue()
        validation.bind(SettingsRegistry.UTLS_FINGERPRINT.key, TlsChecks::singBoxFingerprint)

        // Unified Mux toggle controls both sing-box and Xray default mux flags.
        pref<SwitchPreference>(SettingsRegistry.MUX_DEFAULT_ON.key).setOnPreferenceChangeListener { _, newValue ->
            DataStore.xrayMuxDefaultOn = newValue as Boolean
            needReload()
            true
        }
    }

    private fun mapUnifiedLogLevelToXray(level: String): String = when (level) {
        "trace", "debug" -> "debug"
        "info" -> "info"
        "warn" -> "warning"
        "error" -> "error"
        "fatal", "panic" -> "none"
        else -> "warning"
    }

    private companion object {
        const val KEY_DEFAULT_CORE = "default_core"
    }
}
