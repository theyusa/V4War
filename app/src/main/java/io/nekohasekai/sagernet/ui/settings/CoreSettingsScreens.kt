package io.nekohasekai.sagernet.ui.settings

import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupSort
import io.nekohasekai.sagernet.database.GroupSortMethod
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SettingValidators
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.needRestart
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.outbound.OutboundChecks
import io.nekohasekai.sagernet.outbound.common.TlsChecks
import io.nekohasekai.sagernet.ui.GroupSettingsActivity
import io.nekohasekai.sagernet.ui.profile.keepUnlistedValue
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Validation
import moe.matsuri.nb4a.ui.LongClickListPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import kotlin.math.abs

/**
 * Core & Security (Default Core, Log Level, TLS/Certificates, Fragment, Multiplex, Statistics,
 * Clash API, and NTP).
 */
class CoreSettingsFragment : SettingsScreenFragment(R.xml.settings_core) {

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
            SettingsRegistry.USE_MOZILLA_CERTS.key,
            SettingsRegistry.XRAY_USE_SYSTEM_CA.key,
            SettingsRegistry.FRAGMENT_DEFAULT_ON.key,
            SettingsRegistry.UTLS_FINGERPRINT.key,
            SettingsRegistry.MUX_PROTOCOL.key,
            SettingsRegistry.MUX_PADDING.key,
            SettingsRegistry.ENABLE_STATS.key,
            SettingsRegistry.DISABLE_TRAFFIC_STATS.key,
            SettingsRegistry.NTP_OUTBOUND.key,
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

        pref<SimpleMenuPreference>(SettingsRegistry.UTLS_FINGERPRINT.key).keepUnlistedValue()
        validation.bind(SettingsRegistry.UTLS_FINGERPRINT.key, TlsChecks::singBoxFingerprint)

        gateText(
            SettingsRegistry.FRAGMENT_SIZE.key,
            OutboundChecks::tlsFragmentSize,
            invalid = R.string.invalid_fragment_range,
            valid = SettingValidators::isRangeOrEmpty,
        )
        gateText(
            SettingsRegistry.FRAGMENT_SLEEP.key,
            OutboundChecks::tlsFragmentSleep,
            invalid = R.string.invalid_fragment_range,
            valid = SettingValidators::isRangeOrEmpty,
        )

        gateInt(SettingsRegistry.MUX_CONCURRENCY.key, Validation.Rules.int(0, Int.MAX_VALUE.toLong(), Empty.Required))
        pref<SwitchPreference>(SettingsRegistry.MUX_DEFAULT_ON.key).setOnPreferenceChangeListener { _, newValue ->
            DataStore.xrayMuxDefaultOn = newValue as Boolean
            needReload()
            true
        }

        val dnsInPort = pref<EditTextPreference>(SettingsRegistry.CORE_DNS_IN_PORT.key)
        dnsInPort.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
        gateText(
            dnsInPort.key,
            SettingChecks.listenPort(SettingChecks.Listener.DNS),
            invalid = R.string.invalid_port,
            valid = SettingValidators::isPort,
        )

        bindClashApi()
        bindDiagnostics()
        bindNtp()
    }

    private fun bindDiagnostics() {
        val forward = pref<SwitchPreference>(SettingsRegistry.FORWARD_CORE_LOGS.key)
        val verbose = pref<SwitchPreference>(SettingsRegistry.CORE_LOGS_VERBOSE.key)
        val debugEnabled = pref<SwitchPreference>(SettingsRegistry.DEBUG_API_ENABLED.key)
        val debugPort = pref<EditTextPreference>(SettingsRegistry.DEBUG_API_PORT.key)
        val debugTokenPref = pref<Preference>(KEY_DEBUG_API_TOKEN_ACTION)

        verbose.isEnabled = forward.isChecked
        forward.setOnPreferenceChangeListener { _, newValue ->
            verbose.isEnabled = newValue as Boolean
            true
        }

        fun refreshTokenSummary() {
            val token = DataStore.debugApiToken
            val port = DataStore.debugApiPort
            val masked = if (token.length > 8) "${token.take(4)}…${token.takeLast(4)}" else token
            debugTokenPref.summary = "127.0.0.1:$port · Bearer $masked"
        }
        refreshTokenSummary()

        debugPort.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
        debugPort.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim()?.toIntOrNull()
            if (value == null || !SettingValidators.isPort(value)) {
                toast(R.string.invalid_port, newValue?.toString().orEmpty())
                return@setOnPreferenceChangeListener false
            }
            DataStore.debugApiPort = value
            runOnIoDispatcher { moe.matsuri.nb4a.utils.DebugApiServer.syncFromSettings() }
            refreshTokenSummary()
            true
        }

        debugEnabled.setOnPreferenceChangeListener { _, newValue ->
            DataStore.debugApiEnabled = newValue as Boolean
            runOnIoDispatcher { moe.matsuri.nb4a.utils.DebugApiServer.syncFromSettings() }
            true
        }

        debugTokenPref.setOnPreferenceClickListener {
            val ctx = context ?: return@setOnPreferenceClickListener true
            val token = DataStore.debugApiToken
            val port = DataStore.debugApiPort
            val curlCmd = "adb forward tcp:$port tcp:$port && curl -H \"Authorization: Bearer $token\" http://127.0.0.1:$port/logs"
            val dialog = MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.debug_api_token)
                .setMessage("Bearer $token\n\n$curlCmd")
                .setPositiveButton(R.string.action_copy) { _, _ ->
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Debug API Token", token))
                    toast(R.string.grp_copied)
                }
                .setNeutralButton(R.string.debug_api_token_regenerate) { _, _ ->
                    DataStore.debugApiToken = java.util.UUID.randomUUID().toString().replace("-", "")
                    runOnIoDispatcher { moe.matsuri.nb4a.utils.DebugApiServer.syncFromSettings() }
                    refreshTokenSummary()
                    toast(R.string.debug_api_token_regenerated)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            dialog.setOnShowListener {
                ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
            }
            dialog.show()
            true
        }
    }

    private fun bindClashApi() {
        val enabled = pref<SwitchPreference>(KEY_CLASH_ENABLED)
        val port = pref<EditTextPreference>(KEY_CLASH_PORT)
        val listen = pref<EditTextPreference>(SettingsRegistry.CORE_BOX_CLASH_LISTEN_ADDR.key)
        val secret = pref<EditTextPreference>(SettingsRegistry.CORE_BOX_CLASH_API_SECRET.key)
        fun portValue() = abs(DataStore.coreBoxClashApi).takeIf { it > 0 } ?: -SettingsRegistry.CORE_BOX_CLASH_API.default
        fun sync(on: Boolean) {
            port.isEnabled = on
            listen.isEnabled = on
            secret.isEnabled = on
        }

        enabled.isChecked = DataStore.clashApiEnabled
        port.text = portValue().toString()
        port.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        port.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
        secret.summaryProvider = GroupSettingsActivity.PasswordSummaryProvider
        sync(enabled.isChecked)

        enabled.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            DataStore.coreBoxClashApi = if (on) portValue() else -portValue()
            sync(on)
            needReload()
            true
        }
        port.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim()?.toIntOrNull()
            if (value == null || !SettingValidators.isPort(value)) {
                toast(R.string.invalid_port, newValue?.toString().orEmpty())
                return@setOnPreferenceChangeListener false
            }
            DataStore.coreBoxClashApi = if (enabled.isChecked) value else -value
            needReload()
            true
        }
        validation.bind(port.key, SettingChecks.listenPort(SettingChecks.Listener.CLASH_API)).gate()
        gateText(listen.key, Validation.Rules.host(Empty.Allowed))
        listen.summaryProvider = DefaultSummaryProvider(SettingsRegistry.LOOPBACK_ADDRESS)
        checkText(secret.key, R.string.invalid_value) { true }
    }

    private fun bindNtp() {
        val enable = pref<SwitchPreference>(SettingsRegistry.ENABLE_NTP.key)
        val fields = listOf(
            SettingsRegistry.NTP_SERVER_ADDRESS.key,
            SettingsRegistry.NTP_SERVER_PORT.key,
            SettingsRegistry.NTP_INTERVAL.key,
            SettingsRegistry.NTP_OUTBOUND.key,
        ).map { pref<Preference>(it) }
        fun sync(on: Boolean) = fields.forEach { it.isEnabled = on }
        sync(enable.isChecked)
        enable.setOnPreferenceChangeListener { _, newValue ->
            sync(newValue as Boolean)
            needReload()
            true
        }
        gateText(SettingsRegistry.NTP_SERVER_ADDRESS.key, Validation.Rules.host(Empty.Allowed))
        gateInt(
            SettingsRegistry.NTP_SERVER_PORT.key,
            { if (Validation.toInt(it) == 0L) "" else Validation.port(it, Empty.Allowed) },
            blankAs = 0,
        )
        gateText(
            SettingsRegistry.NTP_INTERVAL.key,
            Validation.Rules.duration(),
            invalid = R.string.invalid_duration,
            valid = SettingValidators::isDurationOrEmpty,
        )
        pref<EditTextPreference>(SettingsRegistry.NTP_SERVER_PORT.key).summaryProvider =
            Preference.SummaryProvider<EditTextPreference> { preference ->
                val text = preference.text.orEmpty()
                if (text.isEmpty() || text == "0") getString(R.string.setting_default) else text
            }
        pref<EditTextPreference>(SettingsRegistry.NTP_SERVER_ADDRESS.key).summaryProvider =
            DefaultSummaryProvider("time.apple.com")
        pref<EditTextPreference>(SettingsRegistry.NTP_INTERVAL.key).summaryProvider =
            DefaultSummaryProvider("30m")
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
        const val KEY_CLASH_ENABLED = "coreClashApiEnabled"
        const val KEY_CLASH_PORT = "coreClashApiPort"
        const val KEY_DEBUG_API_TOKEN_ACTION = "debug_api_token_action"
    }
}
