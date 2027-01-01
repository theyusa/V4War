package io.nekohasekai.sagernet.ui.settings

import android.text.format.Formatter
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.proto.PcapStorage
import io.nekohasekai.sagernet.ui.PcapDialog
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
import io.nekohasekai.sagernet.outbound.common.QuicChecks
import io.nekohasekai.sagernet.outbound.common.TlsChecks
import io.nekohasekai.sagernet.ui.GroupSettingsActivity
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.profile.MuxBlock
import io.nekohasekai.sagernet.ui.profile.XrayMuxBlock
import io.nekohasekai.sagernet.ui.profile.keepUnlistedValue
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Validation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.matsuri.nb4a.ui.EditConfigPreference
import moe.matsuri.nb4a.ui.LongClickListPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import kotlin.math.abs

/**
 * Preset Settings: the globals a profile inherits unless it sets its own (multiplex, TLS fragment, TLS tricks, uTLS,
 * HTTP/2 and QUIC).
 */
class PresetSettingsFragment : SettingsScreenFragment(R.xml.settings_presets) {

    override fun bind() {
        reloadOn(
            SettingsRegistry.MUX_DEFAULT_ON.key, SettingsRegistry.MUX_PROTOCOL.key, SettingsRegistry.MUX_PADDING.key,
            SettingsRegistry.XRAY_MUX_DEFAULT_ON.key, SettingsRegistry.XRAY_MUX_XUDP_PROXY_UDP443.key,
            SettingsRegistry.FRAGMENT_DEFAULT_ON.key, SettingsRegistry.TLS_TRICKS_DEFAULT_ON.key,
            SettingsRegistry.UTLS_FINGERPRINT.key, SettingsRegistry.QUIC_DISABLE_PATH_MTU_DISCOVERY.key,
        )
        bindSingBoxMux()
        bindXrayMux()

        val implementation = pref<SimpleMenuPreference>(SettingsRegistry.FRAGMENT_IMPLEMENTATION.key)
        implementation.apply {
            summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> {
                it.entry?.toString()?.takeIf(String::isNotBlank)
                    ?: getString(androidx.preference.R.string.not_set)
            }
            setExpressiveHelpText(getString(R.string.preset_fragment_implementation_sum, "").substringAfter('\n'))
        }
        val size = pref<EditTextPreference>(SettingsRegistry.FRAGMENT_SIZE.key)
        val sleep = pref<EditTextPreference>(SettingsRegistry.FRAGMENT_SLEEP.key)
        gateText(
            size.key,
            OutboundChecks::tlsFragmentSize,
            invalid = R.string.invalid_fragment_range,
            valid = SettingValidators::isRangeOrEmpty,
        )
        validation.bind(size.key, OutboundChecks::tlsFragmentSizeLarge).warning()
        gateText(
            sleep.key,
            OutboundChecks::tlsFragmentSleep,
            invalid = R.string.invalid_fragment_range,
            valid = SettingValidators::isRangeOrEmpty,
        )
        fragmentRangeSummary(size, SettingsRegistry.FRAGMENT_SIZE.default)
        fragmentRangeSummary(sleep, SettingsRegistry.FRAGMENT_SLEEP.default)
        fun syncFragment(value: String) {
            val custom = value == "custom"
            size.isEnabled = custom
            sleep.isEnabled = custom
        }
        syncFragment(DataStore.fragmentImplementation)
        implementation.setOnPreferenceChangeListener { _, newValue ->
            syncFragment(newValue as String)
            needReload()
            true
        }

        pref<SimpleMenuPreference>(SettingsRegistry.UTLS_FINGERPRINT.key).keepUnlistedValue()
        validation.bind(SettingsRegistry.UTLS_FINGERPRINT.key, TlsChecks::singBoxFingerprint)

        for (key in listOf(SettingsRegistry.H2_IDLE_TIMEOUT.key, SettingsRegistry.H2_KEEP_ALIVE_PERIOD.key)) {
            gateText(
                key,
                Validation.Rules.duration(),
                invalid = R.string.invalid_duration,
                valid = SettingValidators::isDurationOrEmpty,
            )
        }
        gateText(SettingsRegistry.H2_STREAM_RECEIVE_WINDOW.key, Validation.Rules.memoryBytes(true))
        gateText(SettingsRegistry.H2_CONNECTION_RECEIVE_WINDOW.key, Validation.Rules.memoryBytes(true))
        checkInt(SettingsRegistry.H2_MAX_CONCURRENT_STREAMS.key, R.string.invalid_number, blankAs = 0) { it >= 0 }
        gateInt(SettingsRegistry.QUIC_INITIAL_PACKET_SIZE.key, QuicChecks::quicInitialPacketSize, blankAs = 0)
        placeholder(SettingsRegistry.H2_IDLE_TIMEOUT.key, "30s")
        placeholder(SettingsRegistry.H2_KEEP_ALIVE_PERIOD.key, "15s")
        placeholder(SettingsRegistry.H2_STREAM_RECEIVE_WINDOW.key, "8 MB")
        placeholder(SettingsRegistry.H2_CONNECTION_RECEIVE_WINDOW.key, "64 MB")
        zeroAsDefault(SettingsRegistry.H2_MAX_CONCURRENT_STREAMS.key)
        zeroAsDefault(SettingsRegistry.QUIC_INITIAL_PACKET_SIZE.key)
    }

    private fun bindSingBoxMux() {
        val count = Validation.Rules.int(1, Int.MAX_VALUE.toLong(), Empty.Required)
        for (setting in listOf(SettingsRegistry.MUX_CONCURRENCY, SettingsRegistry.MUX_MAX_CONNECTIONS)) {
            gateInt(setting.key, count)
        }
        gateInt(SettingsRegistry.MUX_MIN_STREAMS.key, Validation.Rules.int(0, Int.MAX_VALUE.toLong()), blankAs = 0)
        val brutal = pref<SwitchPreference>(SettingsRegistry.MUX_BRUTAL.key)
        var brutalOn = brutal.isChecked
        for (setting in listOf(SettingsRegistry.MUX_BRUTAL_UP_MBPS, SettingsRegistry.MUX_BRUTAL_DOWN_MBPS)) {
            gateInt(setting.key, count).onlyIf { brutalOn }
        }

        val keys = mapOf(
            "mode" to SettingsRegistry.MUX_MODE.key,
            "max_streams" to SettingsRegistry.MUX_CONCURRENCY.key,
            "max_connections" to SettingsRegistry.MUX_MAX_CONNECTIONS.key,
            "min_streams" to SettingsRegistry.MUX_MIN_STREAMS.key,
            "brutal.up_mbps" to SettingsRegistry.MUX_BRUTAL_UP_MBPS.key,
            "brutal.down_mbps" to SettingsRegistry.MUX_BRUTAL_DOWN_MBPS.key,
        )
        val mode = pref<SimpleMenuPreference>(SettingsRegistry.MUX_MODE.key)
        fun sync(modeValue: String = mode.value.orEmpty()) =
            MuxBlock.poolVisibility(this, modeValue, brutalOn, speedsAlways = true) { keys.getValue(it) }
        sync()
        mode.setOnPreferenceChangeListener { _, newValue ->
            sync(modeValue = newValue as String)
            needReload()
            true
        }
        brutal.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            if (on && (DataStore.muxBrutalUpMbps <= 0 || DataStore.muxBrutalDownMbps <= 0)) {
                refuse(brutal, getString(R.string.validation_mux_brutal_both_speeds))
                return@setOnPreferenceChangeListener false
            }
            brutalOn = on
            sync()
            validation.refresh()
            needReload()
            true
        }
        MuxBlock.modeSummary(this, mode.key)
    }

    private fun bindXrayMux() {
        gateInt(SettingsRegistry.XRAY_MUX_CONCURRENCY.key, XrayMuxBlock.COUNT_RULE)
        gateInt(SettingsRegistry.XRAY_MUX_MAX_CONNECTIONS.key, XrayMuxBlock.MAX_CONNECTIONS_RULE, blankAs = 0)
        gateInt(SettingsRegistry.XRAY_MUX_XUDP_CONCURRENCY.key, XrayMuxBlock.COUNT_RULE)
        val keys = mapOf(
            "concurrency" to SettingsRegistry.XRAY_MUX_CONCURRENCY.key,
            "maxConnections" to SettingsRegistry.XRAY_MUX_MAX_CONNECTIONS.key,
            "xudpConcurrency" to SettingsRegistry.XRAY_MUX_XUDP_CONCURRENCY.key,
            "xudpProxyUDP443" to SettingsRegistry.XRAY_MUX_XUDP_PROXY_UDP443.key,
        )
        XrayMuxBlock.inputs(this) { keys.getValue(it) }
    }

    private fun placeholder(key: String, defaultText: String) {
        pref<EditTextPreference>(key).summaryProvider = DefaultSummaryProvider(defaultText)
    }

    private fun fragmentRangeSummary(preference: EditTextPreference, default: String) {
        preference.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
            when {
                !it.isEnabled -> getString(R.string.preset_custom_implementation_only)
                it.text.isNullOrEmpty() -> getString(R.string.setting_default_value, default)
                else -> it.text
            }
        }
    }

    private fun zeroAsDefault(key: String) {
        pref<EditTextPreference>(key).summaryProvider = Preference.SummaryProvider<EditTextPreference> { preference ->
            val text = preference.text.orEmpty()
            if (text.isEmpty() || text == "0") getString(R.string.setting_default) else text
        }
    }
}

/**
 * Core & Security (Default Core, Log Level, TLS/Certificates, Statistics,
 * sing-box API / Dashboard, Clash API, Diagnostics, and NTP).
 */
class CoreSettingsFragment : SettingsScreenFragment(R.xml.settings_core) {

    private var pcapStorageJob: Job? = null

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
            SettingsRegistry.XRAY_LOG_LEVEL.key,
            SettingsRegistry.SKIP_CERT.key,
            SettingsRegistry.USE_MOZILLA_CERTS.key,
            SettingsRegistry.XRAY_USE_SYSTEM_CA.key,
            SettingsRegistry.ENABLE_STATS.key,
            SettingsRegistry.ENABLE_PCAP.key,
            SettingsRegistry.DISABLE_TRAFFIC_STATS.key,
            SettingsRegistry.NTP_OUTBOUND.key,
        )

        val logLevel = pref<LongClickListPreference>(SettingsRegistry.LOG_LEVEL.key)
        logLevel.dialogLayoutResource = R.layout.layout_loglevel_help
        logLevel.setOnPreferenceChangeListener { _, _ ->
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

        val dnsInPort = pref<EditTextPreference>(SettingsRegistry.CORE_DNS_IN_PORT.key)
        dnsInPort.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
        gateText(
            dnsInPort.key,
            SettingChecks.listenPort(SettingChecks.Listener.DNS),
            invalid = R.string.invalid_port,
            valid = SettingValidators::isPort,
        )

        bindClashApi()
        bindApiDashboard()
        bindDiagnostics()
        bindPcapStorage()
        bindNtp()
        bindLxEngine()
    }

    private fun bindPcapStorage() {
        pref<Preference>("manage_pcap").setOnPreferenceClickListener {
            PcapDialog().show(childFragmentManager, "pcap")
            true
        }
        childFragmentManager.setFragmentResultListener(PcapDialog.RESULT, this) { _, _ ->
            refreshScreenState()
        }
        pref<Preference>(KEY_CLEAR_PCAP).apply {
            summary = getString(R.string.pcap_storage_summary, getString(R.string.service_status_unknown))
            setOnPreferenceClickListener {
                updatePcapStorage(clear = true)
                true
            }
        }
    }

    override fun refreshScreenState() {
        val limits = DataStore.pcapLimits
        pref<SwitchPreference>(SettingsRegistry.ENABLE_PCAP.key).apply {
            isChecked = DataStore.enablePcap
            summary = getString(R.string.enable_pcap_sum, limits.fileMiB, limits.totalMiB)
        }
        pref<Preference>("manage_pcap").summary = getString(R.string.pcap_limits) +
            " · ${limits.fileMiB} / ${limits.totalMiB} MiB"
        updatePcapStorage(clear = false)
    }

    private fun updatePcapStorage(clear: Boolean) {
        if (pcapStorageJob?.isActive == true) return
        val context = requireContext().applicationContext
        val preference = pref<Preference>(KEY_CLEAR_PCAP)
        preference.isEnabled = false
        pcapStorageJob = viewLifecycleOwner.lifecycleScope.launch {
            val (success, bytes) = withContext(Dispatchers.IO) {
                val success = !clear || runCatching { PcapStorage.clearClosed(context) }.getOrDefault(false)
                success to runCatching { PcapStorage.totalBytes(context) }.getOrNull()
            }
            val size = bytes?.let { Formatter.formatFileSize(context, it) } ?: getString(R.string.service_status_unknown)
            preference.summary = getString(R.string.pcap_storage_summary, size)
            preference.isEnabled = true
            if (clear) toast(if (success) R.string.pcap_clear_success else R.string.pcap_clear_failed)
        }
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

    private fun bindApiDashboard() {
        val enabled = pref<SwitchPreference>(KEY_API_ENABLED)
        val port = pref<EditTextPreference>(KEY_API_PORT)
        val secret = pref<EditTextPreference>(SettingsRegistry.CORE_BOX_API_SECRET.key)
        fun portValue() = abs(DataStore.coreBoxApiPort).takeIf { it > 0 } ?: abs(SettingsRegistry.CORE_BOX_API_PORT.default)
        fun sync(on: Boolean) {
            port.isEnabled = on
            secret.isEnabled = on
        }

        enabled.isChecked = DataStore.apiDashboardEnabled
        port.text = portValue().toString()
        port.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        port.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
        secret.text = DataStore.coreBoxApiSecret
        secret.summaryProvider = GroupSettingsActivity.PasswordSummaryProvider
        sync(enabled.isChecked)

        enabled.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            DataStore.coreBoxApiPort = if (on) portValue() else -portValue()
            sync(on)
            (activity as? MainActivity)?.refreshNavMenu(on)
            needReload()
            true
        }
        port.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim()?.toIntOrNull()
            if (value == null || !SettingValidators.isPort(value)) {
                toast(R.string.invalid_port, newValue?.toString().orEmpty())
                return@setOnPreferenceChangeListener false
            }
            DataStore.coreBoxApiPort = if (enabled.isChecked) value else -value
            needReload()
            true
        }
        validation.bind(port.key, SettingChecks.listenPort(SettingChecks.Listener.BOX_API)).gate()
        secret.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim().orEmpty()
            // Reading an empty secret back generates and saves a new one.
            if (value.isEmpty()) DataStore.coreBoxApiSecret = ""
            secret.text = value.ifEmpty { DataStore.coreBoxApiSecret }
            needReload()
            false
        }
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

    private fun bindLxEngine() {
        for (key in listOf(
            SettingsRegistry.LX_WG_IDLE_SUSPEND.key,
            SettingsRegistry.LX_WG_IDLE_TEARDOWN.key,
            SettingsRegistry.LX_MASQUE_IDLE_TIMEOUT.key,
            SettingsRegistry.LX_TRUSTTUNNEL_IDLE_TIMEOUT.key,
        )) {
            gateText(
                key,
                Validation.Rules.duration(),
                invalid = R.string.invalid_duration,
                valid = SettingValidators::isDurationOrEmpty,
            )
        }
        pref<EditConfigPreference>(SettingsRegistry.LX_CUSTOM_JSON.key).useConfigStore(SettingsRegistry.LX_CUSTOM_JSON.key)
        reloadOn(
            SettingsRegistry.LX_WG_LAZY_BUILD.key,
            SettingsRegistry.LX_WG_CONNECTED_SOCKET.key,
            SettingsRegistry.LX_SNIFF_GUARD_TLS_METHOD.key,
            SettingsRegistry.LX_FAST_FAIL.key,
            SettingsRegistry.LX_CUSTOM_JSON.key,
        )
    }

    private companion object {
        const val KEY_DEFAULT_CORE = "default_core"
        const val KEY_CLASH_ENABLED = "coreClashApiEnabled"
        const val KEY_CLASH_PORT = "coreClashApiPort"
        const val KEY_API_ENABLED = "coreApiDashboardEnabled"
        const val KEY_API_PORT = "coreApiDashboardPort"
        const val KEY_DEBUG_API_TOKEN_ACTION = "debug_api_token_action"
        const val KEY_CLEAR_PCAP = "clear_pcap"
    }
}
