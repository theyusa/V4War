package io.nekohasekai.sagernet.ui.settings

import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.group.DeviceDetails
import io.nekohasekai.sagernet.group.RequestIdentity
import io.nekohasekai.sagernet.group.SubscriptionScheduler
import io.nekohasekai.sagernet.ktx.USER_AGENT
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import kotlin.math.abs

/**
 * Subscriptions & App Requests settings.
 */
class SubscriptionSettingsFragment : SettingsScreenFragment(R.xml.settings_subscriptions) {

    override fun bind() {
        val userAgent = pref<EditTextPreference>(SettingsRegistry.USER_AGENT2.key)
        userAgent.summaryProvider = DefaultSummaryProvider(USER_AGENT)
        userAgent.setOnBindEditTextListener {
            it.setSingleLine()
            it.hint = USER_AGENT
        }
        gateText(userAgent.key, SettingChecks::headerValue, reload = false)
        userAgent.setOnPreferenceClickListener {
            showUserAgentPresets(userAgent)
            true
        }

        bindAutoUpdate()

        for ((key, tip) in listOf(
            SettingsRegistry.SUB_TLS_VERSION.key to R.string.sub_tls_version_tip,
            SettingsRegistry.SUB_HTTP_VERSION.key to R.string.sub_http_version_tip,
        )) {
            pref<SimpleMenuPreference>(key).apply {
                summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> {
                    it.entry?.toString()?.takeIf(String::isNotBlank)
                        ?: getString(androidx.preference.R.string.not_set)
                }
                setExpressiveHelpText(getString(tip))
            }
        }
        pref<SwitchPreference>(SettingsRegistry.SUB_RESPECT_SERVER_INTERVAL.key).setOnPreferenceChangeListener { _, newValue ->
            DataStore.subRespectServerInterval = newValue as Boolean
            SubscriptionScheduler.schedule()
            true
        }

        val sendHwid = pref<SwitchPreference>(SettingsRegistry.SUB_SEND_HWID.key)
        sendHwid.summary = hwidSummary(DataStore.subCustomHwidParams)
        val params = pref<EditTextPreference>(SettingsRegistry.SUB_CUSTOM_HWID_PARAMS.key)
        params.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        params.setOnBindEditTextListener {
            it.setSingleLine()
            it.hint = getString(R.string.grp_sub_custom_hwid_params_hint)
        }
        params.setOnPreferenceChangeListener { _, newValue ->
            val raw = newValue?.toString().orEmpty()
            val value = raw.trim()
            sendHwid.summary = hwidSummary(value)
            if (value != raw) {
                params.text = value
                return@setOnPreferenceChangeListener false
            }
            true
        }
        validation.bind(params.key, SettingChecks::hwidParams).gate()
    }

    private fun bindAutoUpdate() {
        val enabled = pref<SwitchPreference>(KEY_AUTO_UPDATE)
        val interval = pref<EditTextPreference>(KEY_AUTO_UPDATE_INTERVAL)
        fun minutes() = abs(DataStore.subAutoUpdate).takeIf { it > 0 } ?: -SettingsRegistry.SUB_AUTO_UPDATE.default

        enabled.isChecked = DataStore.subAutoUpdate > 0
        interval.text = minutes().toString()
        interval.isEnabled = enabled.isChecked
        interval.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
            getString(R.string.auto_update_interval_sum, minutes())
        }
        interval.setOnBindEditTextListener(EditTextPreferenceModifiers.Number)

        enabled.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            DataStore.subAutoUpdate = if (on) minutes() else -minutes()
            interval.isEnabled = on
            SubscriptionScheduler.schedule()
            true
        }
        interval.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim()?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            DataStore.subAutoUpdate = if (enabled.isChecked) value else -value
            SubscriptionScheduler.schedule()
            true
        }
        validation.bind(interval.key, SettingChecks.autoUpdateMinutes).gate()
    }

    private fun hwidSummary(customParams: String): String {
        val device = RequestIdentity.applyCustomHwidParams(DeviceDetails.get(), customParams)
        fun shown(value: String) = value.ifEmpty { getString(R.string.grp_not_available) }
        return getString(
            R.string.grp_sub_send_hwid_values,
            shown(device.hwid), shown(device.os), shown(device.osVersion), shown(device.model),
        )
    }

    private fun showUserAgentPresets(pref: EditTextPreference) {
        val presets = listOf(
            "" to getString(R.string.user_agent_preset_default, USER_AGENT),
            "ClashMetaForAndroid/2.11.5.Meta" to "ClashMetaForAndroid/2.11.5.Meta",
            "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)" to "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
            "clash-meta" to "clash-meta",
            "v2rayNG/1.9.39" to "v2rayNG/1.9.39",
            "v2rayN/7.8.2" to "v2rayN/7.8.2",
            "sing-box/1.15.0" to "sing-box/1.15.0",
            "Throne/1.0.0" to "Throne/1.0.0",
        )
        val labels = presets.map { it.second }.toTypedArray() + getString(R.string.user_agent_preset_custom)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.user_agent_preset_title)
            .setItems(labels) { _, which ->
                if (which < presets.size) {
                    val value = presets[which].first
                    DataStore.userAgent2 = value
                    pref.text = value
                } else {
                    onDisplayPreferenceDialog(pref)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        const val KEY_AUTO_UPDATE = "subAutoUpdateEnabled"
        const val KEY_AUTO_UPDATE_INTERVAL = "subAutoUpdateInterval"
    }
}
