package io.nekohasekai.sagernet.ui.settings

import android.content.Context
import android.util.AttributeSet
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceDataStore
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SettingValidators
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import io.nekohasekai.sagernet.ui.warp.WarpClient
import io.nekohasekai.sagernet.ui.warp.WarpGenerate
import io.nekohasekai.sagernet.validation.Validation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.matsuri.nb4a.ui.SimpleMenuPreference

/**
 * Routing Settings › WARP: the desktop Warp tab (dialog_manage_routes.cpp:433-503, 570-590), saved as it is edited.
 * The WARP fields only shape the generated config while WARP is enabled.
 */
class WarpSettingsFragment : SettingsScreenFragment(R.xml.settings_warp) {

    private var amneziaPending = false
    private var amneziaError = ""

    override fun bind() {
        val enable = pref<SwitchPreference>(SettingsRegistry.ENABLE_WARP.key)
        val wireGuard = pref<PreferenceCategory>(KEY_WIREGUARD)
        val masque = pref<PreferenceCategory>(KEY_MASQUE)
        val wireGuardAdv = pref<PreferenceCategory>(KEY_WIREGUARD_ADVANCED)
        val masqueAdv = pref<PreferenceCategory>(KEY_MASQUE_ADVANCED)
        val mode = pref<SimpleMenuPreference>(SettingsRegistry.WARP_MODE.key)
        val httpMode = pref<SimpleMenuPreference>(SettingsRegistry.WARP_MASQUE_HTTP_MODE.key)
        val generateBtn = pref<Preference>(KEY_GENERATE)
        val testBtn = pref<Preference>(KEY_TEST)

        fun showMode(value: String?) {
            val isMasque = value == WarpClient.MODE_MASQUE
            masque.isVisible = isMasque
            masqueAdv.isVisible = isMasque
            wireGuard.isVisible = !isMasque
            wireGuardAdv.isVisible = !isMasque
            if (value == WarpClient.MODE_AMNEZIA && DataStore.warpAmneziaPackets.isEmpty()) generateAmneziaPackets()
        }

        fun applyEnableWarp() {
            val wasTorEnabled = DataStore.enableTor
            DataStore.enableWarp = true
            // WarpService::Apply: Tor outranks WARP on the desktop, so a backup taken here must not bring it back.
            if (wasTorEnabled) {
                DataStore.enableTor = false
                toast(R.string.warp_tor_disabled)
            }
            enable.isChecked = true
            if (DataStore.serviceState.started) SagerNet.reloadService()
        }

        fun startGenerateFlow(activateOnSuccess: Boolean) {
            val currentMode = mode.value ?: WarpClient.TUNNEL_WIREGUARD
            val isMasque = currentMode == WarpClient.MODE_MASQUE
            val tunnelType = if (isMasque) WarpClient.TUNNEL_MASQUE else WarpClient.TUNNEL_WIREGUARD
            val onPackets = if (currentMode == WarpClient.MODE_AMNEZIA) ::packetsGenerated else null
            WarpGenerate.generate(
                this,
                requireContext(),
                generateBtn,
                tunnelType,
                R.string.warp_generate_failed,
                onPackets,
                onErrorAction = { e, dialog ->
                    val lower = e.readableMessage.lowercase()
                    when {
                        "429" in lower || "rate limit" in lower -> {
                            dialog.setNeutralButton(R.string.warp_err_btn_retry) { _, _ ->
                                startGenerateFlow(activateOnSuccess)
                            }
                        }
                        "timeout" in lower || "deadline" in lower || "tls" in lower || "eof" in lower || "reset" in lower -> {
                            if (!DataStore.warpApiTlsFragment) {
                                dialog.setNeutralButton(R.string.warp_err_btn_enable_fragment) { _, _ ->
                                    DataStore.warpApiTlsFragment = true
                                    findPreference<SwitchPreference>(SettingsRegistry.WARP_API_TLS_FRAGMENT.key)?.isChecked = true
                                    findPreference<EditTextPreference>(SettingsRegistry.WARP_API_TLS_FRAGMENT_FALLBACK_DELAY.key)?.isEnabled = true
                                    startGenerateFlow(activateOnSuccess)
                                }
                            } else {
                                dialog.setNeutralButton(R.string.warp_err_btn_open_reg_settings) { _, _ ->
                                    scrollToPreference(SettingsRegistry.WARP_API_HOSTS.key)
                                }
                            }
                        }
                        "udp" in lower || "closed network connection" in lower -> {
                            dialog.setNeutralButton(R.string.warp_compat_switch_masque) { _, _ ->
                                mode.value = WarpClient.MODE_MASQUE
                                DataStore.warpMasqueHttpMode = 2
                                httpMode.value = "2"
                                showMode(WarpClient.MODE_MASQUE)
                                startGenerateFlow(activateOnSuccess)
                            }
                        }
                        else -> {
                            dialog.setNeutralButton(R.string.warp_err_btn_open_reg_settings) { _, _ ->
                                scrollToPreference(SettingsRegistry.WARP_API_HOSTS.key)
                            }
                        }
                    }
                },
            ) { identity ->
                fill(identity, masque = isMasque)
                if (activateOnSuccess && WarpClient.isModeGenerated(currentMode)) {
                    applyEnableWarp()
                }
            }
        }

        fun proceedEnablingWarp() {
            val currentMode = mode.value ?: WarpClient.TUNNEL_WIREGUARD
            if (WarpClient.isModeGenerated(currentMode)) {
                applyEnableWarp()
            } else {
                startGenerateFlow(activateOnSuccess = true)
            }
        }

        fun checkCompatThenEnable() {
            val currentMode = mode.value ?: WarpClient.TUNNEL_WIREGUARD
            if (currentMode == WarpClient.MODE_MASQUE) {
                proceedEnablingWarp()
                return
            }
            lifecycleScope.launch {
                val (udpOk, profileName) = WarpClient.checkProfileUdpCompatibility()
                if (udpOk) {
                    proceedEnablingWarp()
                } else {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.warp_compat_warning_title)
                        .setMessage(getString(R.string.warp_compat_warning_message, profileName, WarpClient.modeName(currentMode)))
                        .setPositiveButton(R.string.warp_compat_switch_masque) { _, _ ->
                            mode.value = WarpClient.MODE_MASQUE
                            DataStore.warpMasqueHttpMode = 2
                            httpMode.value = "2"
                            showMode(WarpClient.MODE_MASQUE)
                            proceedEnablingWarp()
                        }
                        .setNegativeButton(R.string.warp_compat_keep) { _, _ ->
                            proceedEnablingWarp()
                        }
                        .showExpressive()
                }
            }
        }

        enable.setOnPreferenceChangeListener { _, newValue ->
            val enabled = newValue as Boolean
            if (!enabled) {
                DataStore.enableWarp = false
                if (DataStore.serviceState.started) SagerNet.reloadService()
                return@setOnPreferenceChangeListener true
            }
            checkCompatThenEnable()
            false
        }

        mode.apply {
            summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> {
                it.entry?.toString()?.takeIf(String::isNotBlank)
                    ?: getString(androidx.preference.R.string.not_set)
            }
            setExpressiveHelpText(getString(R.string.warp_mode_sum, "").substringAfter('\n'))
        }
        showMode(mode.value)
        mode.setOnPreferenceChangeListener { _, newValue ->
            val nextMode = newValue as String
            showMode(nextMode)
            reloadIfEnabled()
            if (enable.isChecked && nextMode != WarpClient.MODE_MASQUE) {
                lifecycleScope.launch {
                    val (udpOk, profileName) = WarpClient.checkProfileUdpCompatibility()
                    if (!udpOk && isAdded) {
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.warp_compat_warning_title)
                            .setMessage(getString(R.string.warp_compat_warning_message, profileName, WarpClient.modeName(nextMode)))
                            .setPositiveButton(R.string.warp_compat_switch_masque) { _, _ ->
                                mode.value = WarpClient.MODE_MASQUE
                                DataStore.warpMasqueHttpMode = 2
                                httpMode.value = "2"
                                showMode(WarpClient.MODE_MASQUE)
                                reloadIfEnabled()
                            }
                            .setNegativeButton(R.string.warp_compat_keep, null)
                            .showExpressive()
                    }
                }
            }
            true
        }
        validation.addRule(listOf(enable.key, mode.key), label = mode.title?.toString()) {
            when {
                !enable.isChecked || mode.value != WarpClient.MODE_AMNEZIA -> ""
                DataStore.warpAmneziaPackets.isNotEmpty() -> ""
                amneziaPending -> getString(R.string.warp_amnezia_generating)
                else -> amneziaError.ifEmpty { getString(R.string.warp_amnezia_missing) }
            }
        }

        for (setting in listOf(
            SettingsRegistry.WARP_EP, SettingsRegistry.WARP_PRIVATE_KEY, SettingsRegistry.WARP_PUBLIC_KEY,
            SettingsRegistry.WARP_MASQUE_EP, SettingsRegistry.WARP_MASQUE_PRIVATE_KEY,
            SettingsRegistry.WARP_MASQUE_PEER_PUBLIC_KEY, SettingsRegistry.WARP_MASQUE_SNI,
        )) trimmedText(setting.key)
        for (setting in listOf(SettingsRegistry.WARP_PRIVATE_KEY, SettingsRegistry.WARP_MASQUE_PRIVATE_KEY)) {
            pref<EditTextPreference>(setting.key).summaryProvider = ProfileSettingsActivity.PasswordSummaryProvider
        }
        for (setting in listOf(
            SettingsRegistry.WARP_IFC_ADDRS, SettingsRegistry.WARP_RESERVED, SettingsRegistry.WARP_MASQUE_IFC_ADDRS,
        )) itemList(setting.key)

        httpMode.apply {
            summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> {
                it.entry?.toString()?.takeIf(String::isNotBlank)
                    ?: getString(androidx.preference.R.string.not_set)
            }
            setExpressiveHelpText(getString(R.string.warp_http_version_sum, "").substringAfter('\n'))
        }
        httpMode.setOnPreferenceChangeListener { _, _ ->
            reloadIfEnabled()
            true
        }

        generateBtn.setOnPreferenceClickListener {
            startGenerateFlow(activateOnSuccess = false)
            true
        }
        pref<Preference>(KEY_FIND_ENDPOINT).setOnPreferenceClickListener {
            startActivity(android.content.Intent(requireContext(), io.nekohasekai.sagernet.ui.WarpEndpointFinderActivity::class.java))
            true
        }
        testBtn.setOnPreferenceClickListener { button ->
            val idleSummary = button.summary
            button.isEnabled = false
            button.summary = getString(R.string.warp_test_running)
            lifecycleScope.launch {
                val res = WarpClient.testTrace()
                if (!isAdded) return@launch
                button.isEnabled = true
                val message = when {
                    res.ok -> getString(R.string.warp_test_ok, res.warpState, res.colo.ifEmpty { "-" }, res.ip.ifEmpty { "-" })
                    res.error.isEmpty() -> getString(R.string.warp_test_not_active, res.warpState)
                    DataStore.warpMode != WarpClient.MODE_MASQUE -> getString(R.string.warp_test_failed_udp, res.error)
                    else -> getString(R.string.warp_test_failed, res.error)
                }
                button.summary = message
                val dialog = MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.warp_test)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                if (!res.ok && res.error.isNotEmpty() && DataStore.warpMode != WarpClient.MODE_MASQUE) {
                    dialog.setNeutralButton(R.string.warp_compat_switch_masque) { _, _ ->
                        mode.value = WarpClient.MODE_MASQUE
                        DataStore.warpMasqueHttpMode = 2
                        httpMode.value = "2"
                        showMode(WarpClient.MODE_MASQUE)
                        if (!WarpClient.isModeGenerated(WarpClient.MODE_MASQUE)) {
                            startGenerateFlow(activateOnSuccess = enable.isChecked)
                        } else {
                            reloadIfEnabled()
                        }
                    }
                }
                dialog.showExpressive()
                delay(8000)
                if (isAdded && button.summary == message) button.summary = idleSummary
            }
            true
        }

        // editWarpApiHosts (dialog_manage_routes.cpp:51-81): shows the default hosts while empty, saves normalised.
        val hosts = pref<StringListPreference>(SettingsRegistry.WARP_API_HOSTS.key)
        hosts.dialogMessage = getString(R.string.warp_api_hosts_message, WarpClient.DEFAULT_API_HOSTS_DISPLAY)
        hosts.summaryProvider = Preference.SummaryProvider<StringListPreference> {
            if (it.text.isNullOrBlank()) {
                getString(R.string.setting_default_value, WarpClient.DEFAULT_API_HOSTS_DISPLAY)
            } else {
                LinesSummaryProvider(maxLines = 3).provideSummary(it)
            }
        }
        hosts.setOnBindEditTextListener { editText ->
            if (editText.text.isNullOrBlank()) editText.setText(WarpClient.DEFAULT_API_HOST)
            editText.setHorizontallyScrolling(true)
            editText.setSelection(editText.text.length)
        }
        hosts.setOnPreferenceChangeListener { _, newValue ->
            hosts.text = WarpClient.normalizeApiHosts(newValue as String?).joinToString("\n")
            false
        }

        // editWarpAdvanced (dialog_manage_routes.cpp): the fallback delay only matters while the ClientHello is split.
        val fragment = pref<SwitchPreference>(SettingsRegistry.WARP_API_TLS_FRAGMENT.key)
        val fallbackDelay = pref<EditTextPreference>(SettingsRegistry.WARP_API_TLS_FRAGMENT_FALLBACK_DELAY.key)
        fallbackDelay.isEnabled = fragment.isChecked
        fragment.setOnPreferenceChangeListener { _, newValue ->
            fallbackDelay.isEnabled = newValue as Boolean
            validation.refresh()
            true
        }
        gateText(
            fallbackDelay.key, Validation.Rules.duration(), reload = false,
            invalid = R.string.invalid_duration, valid = SettingValidators::isDurationOrEmpty,
        )
        fallbackDelay.summaryProvider = DefaultSummaryProvider("500ms")
    }

    override fun onResume() {
        super.onResume()
        val wgEp = findPreference<EditTextPreference>(SettingsRegistry.WARP_EP.key)
        val storedWgEp = DataStore.warpEp
        if (wgEp != null && wgEp.text != storedWgEp) {
            wgEp.text = storedWgEp
        }
        val masqueEp = findPreference<EditTextPreference>(SettingsRegistry.WARP_MASQUE_EP.key)
        val storedMasqueEp = DataStore.warpMasqueEp
        if (masqueEp != null && masqueEp.text != storedMasqueEp) {
            masqueEp.text = storedMasqueEp
        }
    }

    /** The fields of the generated mode (dialog_manage_routes.cpp:480-495), saved at once. */
    private fun fill(identity: WarpClient.Identity, masque: Boolean) {
        val addresses = identity.addresses.joinToString("\n")
        if (masque) {
            setText(SettingsRegistry.WARP_MASQUE_PRIVATE_KEY, identity.privateKey)
            setText(SettingsRegistry.WARP_MASQUE_PEER_PUBLIC_KEY, identity.peerPublicKey)
            setText(SettingsRegistry.WARP_MASQUE_EP, identity.endpoint)
            setText(SettingsRegistry.WARP_MASQUE_IFC_ADDRS, addresses)
        } else {
            setText(SettingsRegistry.WARP_PRIVATE_KEY, identity.privateKey)
            setText(SettingsRegistry.WARP_PUBLIC_KEY, identity.peerPublicKey)
            setText(SettingsRegistry.WARP_EP, identity.endpoint)
            setText(SettingsRegistry.WARP_IFC_ADDRS, addresses)
            setText(SettingsRegistry.WARP_RESERVED, identity.reserved.joinToString("\n"))
        }
        reloadIfEnabled()
    }

    /** generate_amnezia_packets (dialog_manage_routes.cpp): picking the amnezia mode without packets makes them. */
    private fun generateAmneziaPackets() {
        if (amneziaPending) return
        amneziaPending = true
        validation.refresh()
        lifecycleScope.launch {
            val result = WarpClient.generateCamouflage()
            amneziaPending = false
            packetsGenerated(result)
            if (result.isSuccess && DataStore.warpMode == WarpClient.MODE_AMNEZIA) reloadIfEnabled()
        }
    }

    /** New packets are saved at once; a failure keeps the old ones and is shown on the mode row. */
    private fun packetsGenerated(result: Result<List<String>>) {
        result.onSuccess { DataStore.warpAmneziaPackets = it }
        amneziaError = result.exceptionOrNull()?.readableMessage.orEmpty()
        validation.refresh()
    }

    private fun setText(setting: SettingsRegistry.Setting<*>, value: String) {
        pref<EditTextPreference>(setting.key).text = value
    }

    private fun reloadIfEnabled() {
        if (DataStore.enableWarp) needReload()
    }

    private fun trimmedText(key: String) {
        val preference = pref<EditTextPreference>(key)
        preference.setOnPreferenceChangeListener { _, newValue ->
            val raw = newValue?.toString().orEmpty()
            val value = raw.trim()
            if (value != preference.text) reloadIfEnabled()
            if (value != raw) {
                preference.text = value
                return@setOnPreferenceChangeListener false
            }
            true
        }
    }

    /** One item per line; commas separate items too, as in the desktop's single-line fields. */
    private fun itemList(key: String) {
        val preference = pref<StringListPreference>(key)
        preference.setOnPreferenceChangeListener { _, newValue ->
            val text = newValue?.toString().orEmpty().split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString("\n")
            if (text != preference.text) {
                preference.text = text
                reloadIfEnabled()
            }
            false
        }
    }

    private companion object {
        const val KEY_WIREGUARD = "warpWireGuard"
        const val KEY_WIREGUARD_ADVANCED = "warpWireGuardAdvanced"
        const val KEY_MASQUE = "warpMasque"
        const val KEY_MASQUE_ADVANCED = "warpMasqueAdvanced"
        const val KEY_GENERATE = "warpGenerate"
        const val KEY_FIND_ENDPOINT = "warpFindEndpoint"
        const val KEY_TEST = "warpTest"
    }
}

/**
 * The Settings › Routing row of the WARP screen, summarised as "On · WireGuard" or "Off"; the summary follows
 * changes made elsewhere on the screen (the route quick switch toggles WARP).
 */
class WarpEntryPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : Preference(context, attrs), OnPreferenceDataStoreChangeListener {

    override fun getSummary(): CharSequence = if (DataStore.enableWarp) {
        context.getString(R.string.warp_state_on, WarpClient.modeName(DataStore.warpMode))
    } else {
        context.getString(R.string.warp_state_off)
    }

    override fun onAttached() {
        super.onAttached()
        DataStore.configurationStore.registerChangeListener(this)
    }

    override fun onDetached() {
        DataStore.configurationStore.unregisterChangeListener(this)
        super.onDetached()
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key == SettingsRegistry.ENABLE_WARP.key || key == SettingsRegistry.WARP_MODE.key) {
            runOnMainDispatcher { notifyChanged() }
        }
    }
}
