package io.nekohasekai.sagernet.ui.settings

import android.text.InputType
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SpeedTestSettings
import io.nekohasekai.sagernet.bg.XrayGeoAssets
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.group.RemoteRouteUpdater
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.profile.keepUnlistedValue
import io.nekohasekai.sagernet.ui.route.RouteQuickSwitch
import io.nekohasekai.sagernet.ui.test.ServiceCheckSelector
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr
import io.nekohasekai.sagernet.widget.ExitIp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import moe.matsuri.nb4a.ui.UrlTestPreference
import kotlin.math.abs

/**
 * Routing & WARP settings (Route profiles, active route profile, domain strategies,
 * ruleset download, route auto-update, and WARP entry).
 */
class RoutingSettingsFragment : SettingsScreenFragment(R.xml.settings_routing) {

    override fun bind() {
        pref<Preference>(KEY_ROUTE_PROFILES).setOnPreferenceClickListener {
            (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_route)
            true
        }
        pref<Preference>(KEY_CURRENT_ROUTE).setOnPreferenceClickListener {
            RouteQuickSwitch.show(this) { showCurrentRoute() }
            true
        }

        reloadOn(
            SettingsRegistry.OUTBOUND_DOMAIN_STRATEGY.key,
            SettingsRegistry.DOMAIN_STRATEGY.key,
            SettingsRegistry.RULESET_DOWNLOAD_AFTER_VPN.key,
        )
        for ((key, note) in listOf(
            SettingsRegistry.OUTBOUND_DOMAIN_STRATEGY.key to R.string.outbound_domain_strategy_sum,
            SettingsRegistry.DOMAIN_STRATEGY.key to R.string.resolve_domain_strategy_sum,
        )) {
            pref<SimpleMenuPreference>(key).apply {
                summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> {
                    it.entry?.toString()?.takeIf(String::isNotBlank)
                        ?: getString(androidx.preference.R.string.not_set)
                }
                setExpressiveHelpText(getString(note))
            }
        }

        bindSignEncodedMinutes(
            enabledKey = KEY_ROUTE_AUTO_UPDATE,
            intervalKey = KEY_ROUTE_AUTO_UPDATE_INTERVAL,
            readMinutes = { DataStore.routeAutoUpdate },
            writeMinutes = { DataStore.routeAutoUpdate = it },
            defaultMinutes = -SettingsRegistry.ROUTE_AUTO_UPDATE.default,
            onChanged = { RemoteRouteUpdater.schedule() },
        )

        bindXrayGeoAssets()
    }

    private fun bindXrayGeoAssets() {
        val sourcePref = pref<Preference>(KEY_XRAY_GEO_SOURCE)
        val geoipPref = pref<EditTextPreference>(SettingsRegistry.XRAY_GEOIP_URL.key)
        val geositePref = pref<EditTextPreference>(SettingsRegistry.XRAY_GEOSITE_URL.key)

        fun updateSourceSummary() {
            val geoip = XrayGeoAssets.urlOf(XrayGeoAssets.GEOIP)
            val geosite = XrayGeoAssets.urlOf(XrayGeoAssets.GEOSITE)
            val matched = XrayGeoAssets.PROVIDERS.firstOrNull { it.geoip == geoip && it.geosite == geosite }
            sourcePref.summary = matched?.name ?: getString(R.string.xray_geo_source_custom)
        }

        fun bindGeoUrl(pref: EditTextPreference, defaultUrl: String) {
            pref.summaryProvider = DefaultSummaryProvider(defaultUrl)
            pref.setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                editText.setSingleLine()
            }
            pref.setOnPreferenceChangeListener { _, newValue ->
                val raw = newValue?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty() && !XrayGeoAssets.isValidUrl(raw)) {
                    toast(R.string.xray_geo_invalid_url, raw)
                    return@setOnPreferenceChangeListener false
                }
                if (pref.key == SettingsRegistry.XRAY_GEOIP_URL.key) DataStore.xrayGeoipUrl = raw
                else DataStore.xrayGeositeUrl = raw
                updateSourceSummary()
                true
            }
        }

        bindGeoUrl(geoipPref, SettingsRegistry.XRAY_GEOIP_URL.default)
        bindGeoUrl(geositePref, SettingsRegistry.XRAY_GEOSITE_URL.default)
        updateSourceSummary()

        sourcePref.setOnPreferenceClickListener {
            val providers = XrayGeoAssets.PROVIDERS
            val geoip = XrayGeoAssets.urlOf(XrayGeoAssets.GEOIP)
            val geosite = XrayGeoAssets.urlOf(XrayGeoAssets.GEOSITE)
            val checked = providers.indexOfFirst { it.geoip == geoip && it.geosite == geosite }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.xray_geo_source)
                .setSingleChoiceItems(providers.map { it.name }.toTypedArray(), checked) { dialog, which ->
                    val chosen = providers[which]
                    DataStore.xrayGeoipUrl = chosen.geoip
                    DataStore.xrayGeositeUrl = chosen.geosite
                    geoipPref.text = chosen.geoip
                    geositePref.text = chosen.geosite
                    updateSourceSummary()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .showExpressive()
            true
        }
    }

    private fun bindSignEncodedMinutes(
        enabledKey: String,
        intervalKey: String,
        readMinutes: () -> Int,
        writeMinutes: (Int) -> Unit,
        defaultMinutes: Int,
        onChanged: () -> Unit,
    ) {
        val enabled = pref<SwitchPreference>(enabledKey)
        val interval = pref<EditTextPreference>(intervalKey)
        fun minutes() = abs(readMinutes()).takeIf { it > 0 } ?: defaultMinutes

        enabled.isChecked = readMinutes() > 0
        interval.text = minutes().toString()
        interval.isEnabled = enabled.isChecked
        interval.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
            getString(R.string.auto_update_interval_sum, minutes())
        }
        interval.setOnBindEditTextListener(EditTextPreferenceModifiers.Number)

        enabled.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            writeMinutes(if (on) minutes() else -minutes())
            interval.isEnabled = on
            onChanged()
            true
        }
        interval.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue?.toString()?.trim()?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            writeMinutes(if (enabled.isChecked) value else -value)
            onChanged()
            true
        }
        validation.bind(interval.key, SettingChecks.autoUpdateMinutes).gate()
    }

    override fun onResume() {
        super.onResume()
        showCurrentRoute()
    }

    private fun showCurrentRoute() {
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { RouteManager.current().name }
            findPreference<Preference>(KEY_CURRENT_ROUTE)?.summary = name
        }
    }

    private companion object {
        const val KEY_ROUTE_AUTO_UPDATE = "routeAutoUpdateEnabled"
        const val KEY_ROUTE_AUTO_UPDATE_INTERVAL = "routeAutoUpdateInterval"
        const val KEY_ROUTE_PROFILES = "routeProfiles"
        const val KEY_CURRENT_ROUTE = "currentRouteProfile"
        const val KEY_XRAY_GEO_SOURCE = "xrayGeoSource"
    }
}

/**
 * Testing & Diagnostics settings (URL test, direct test URL, exit country lookup, speed test, and diagnostics).
 */
class TestingSettingsFragment : SettingsScreenFragment(R.xml.settings_testing) {

    override fun bind() {
        bindUrlTest()
        gateText(
            SettingsRegistry.DIRECT_TEST_URL.key,
            Validation.Rules.url(SettingChecks.HTTP),
            reload = false,
            invalid = R.string.speed_test_url_invalid,
        ) { it.isEmpty() || SpeedTestSettings.isValidHttpUrl(it) }
        pref<EditTextPreference>(SettingsRegistry.DIRECT_TEST_URL.key).summaryProvider =
            DefaultSummaryProvider(getString(R.string.direct_test_url_empty))

        val provider = pref<SimpleMenuPreference>(SettingsRegistry.EXIT_LOOKUP_PROVIDER.key)
        provider.keepUnlistedValue()
        val displayMode = pref<SimpleMenuPreference>(SettingsRegistry.EXIT_IP_DISPLAY_MODE.key)
        val initialMode = ExitIp.effectiveMode()
        displayMode.value = initialMode
        provider.isEnabled = initialMode != ExitIp.MODE_OFF
        displayMode.setOnPreferenceChangeListener { _, newValue ->
            val mode = newValue.toString()
            val enabled = mode != ExitIp.MODE_OFF
            DataStore.exitCountryLookup = enabled
            provider.isEnabled = enabled
            if (!enabled) {
                ExitIp.clear()
            } else {
                ExitIp.ensure()
                ExitIp.listener?.invoke()
            }
            true
        }

        gateInt(
            SettingsRegistry.SPEED_TEST_TIMEOUT_MS.key,
            { SettingChecks.millis(it, 5000, zeroIsDefault = false) },
            reload = false,
        )

        val simpleUrl = pref<EditTextPreference>(SettingsRegistry.SIMPLE_DL_URL.key)
        simpleUrl.setOnBindEditTextListener { editText ->
            editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            editText.setSingleLine()
        }
        gateText(
            simpleUrl.key,
            Validation.Rules.url(SettingChecks.HTTP, Empty.Required),
            reload = false,
            invalid = R.string.speed_test_url_invalid,
            valid = SpeedTestSettings::isValidHttpUrl,
        )
        simpleUrl.isEnabled = DataStore.speedTestMode == SpeedTestSettings.SIMPLE_DOWNLOAD
        pref<SimpleMenuPreference>(SettingsRegistry.SPEED_TEST_MODE.key).setOnPreferenceChangeListener { _, newValue ->
            simpleUrl.isEnabled = (newValue as String).toIntOrNull() == SpeedTestSettings.SIMPLE_DOWNLOAD
            true
        }
        ServiceCheckSelector.bind(pref(ServiceCheckSelector.PREFERENCE_KEY))
    }

    private fun bindUrlTest() {
        val urlTest = pref<UrlTestPreference>(SettingsRegistry.TEST_URL.key)
        validation.bind(urlTest.key, Validation.Rules.url(SettingChecks.HTTP, Empty.Required)).gate()
        fun problems(concurrency: String, timeout: String): List<String> = listOf(
            R.string.test_concurrency to Validation.int(concurrency, 1, 499, Empty.Required),
            R.string.connection_test_timeout to SettingChecks.millis(timeout, 3000, zeroIsDefault = true),
        ).filter { it.second.isNotEmpty() }.map { vtr(R.string.validation_form_issue, getString(it.first), it.second) }

        val save = urlTest.onPreferenceChangeListener
        urlTest.setOnPreferenceChangeListener { preference, newValue ->
            val problem = problems(
                urlTest.concurrent?.text?.toString() ?: DataStore.testConcurrent.toString(),
                urlTest.timeout?.text?.toString() ?: DataStore.urlTestTimeoutMs.toString(),
            ).firstOrNull()
            if (problem != null) {
                refuse(preference, problem)
                false
            } else {
                save?.onPreferenceChange(preference, newValue) ?: true
            }
        }
        validation.bind(urlTest.key) {
            problems(DataStore.testConcurrent.toString(), DataStore.urlTestTimeoutMs.toString()).joinToString("\n")
        }
    }
}
