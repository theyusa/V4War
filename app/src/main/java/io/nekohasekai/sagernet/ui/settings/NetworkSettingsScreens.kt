package io.nekohasekai.sagernet.ui.settings

import android.text.InputType
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SpeedTestSettings
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.group.RemoteRouteUpdater
import io.nekohasekai.sagernet.group.SubscriptionScheduler
import io.nekohasekai.sagernet.ktx.USER_AGENT
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.profile.keepUnlistedValue
import io.nekohasekai.sagernet.ui.route.RouteQuickSwitch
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
 * Screen 4: Routing & Subscriptions (Route profiles, active route profile, domain strategies,
 * WARP Settings entry, subscription auto-update, User-Agent, update via proxy, URL test & speed test mode).
 */
class RoutingSettingsFragment : SettingsScreenFragment(R.xml.settings_routing) {

    override fun bind() {
        bindRouting()
        bindSubscriptions()
        bindTesting()
    }

    private fun bindRouting() {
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
            pref<SimpleMenuPreference>(key).summaryProvider =
                Preference.SummaryProvider<SimpleMenuPreference> { "${it.entry}\n${getString(note)}" }
        }

        bindSignEncodedMinutes(
            enabledKey = KEY_ROUTE_AUTO_UPDATE,
            intervalKey = KEY_ROUTE_AUTO_UPDATE_INTERVAL,
            readMinutes = { DataStore.routeAutoUpdate },
            writeMinutes = { DataStore.routeAutoUpdate = it },
            defaultMinutes = -SettingsRegistry.ROUTE_AUTO_UPDATE.default,
            onChanged = { RemoteRouteUpdater.schedule() },
        )
    }

    private fun bindSubscriptions() {
        val userAgent = pref<EditTextPreference>(SettingsRegistry.USER_AGENT2.key)
        userAgent.summaryProvider = DefaultSummaryProvider(USER_AGENT)
        userAgent.setOnBindEditTextListener {
            it.setSingleLine()
            it.hint = USER_AGENT
        }
        gateText(userAgent.key, SettingChecks::headerValue, reload = false)

        bindSignEncodedMinutes(
            enabledKey = KEY_SUB_AUTO_UPDATE,
            intervalKey = KEY_SUB_AUTO_UPDATE_INTERVAL,
            readMinutes = { DataStore.subAutoUpdate },
            writeMinutes = { DataStore.subAutoUpdate = it },
            defaultMinutes = -SettingsRegistry.SUB_AUTO_UPDATE.default,
            onChanged = { SubscriptionScheduler.schedule() },
        )

        pref<SwitchPreference>(SettingsRegistry.SUB_RESPECT_SERVER_INTERVAL.key).setOnPreferenceChangeListener { _, newValue ->
            DataStore.subRespectServerInterval = newValue as Boolean
            SubscriptionScheduler.schedule()
            true
        }
    }

    private fun bindTesting() {
        bindUrlTest()

        pref<SwitchPreference>(SettingsRegistry.EXIT_COUNTRY_LOOKUP.key).setOnPreferenceChangeListener { _, newValue ->
            if (newValue == false) ExitIp.clear()
            true
        }
        pref<SimpleMenuPreference>(SettingsRegistry.EXIT_LOOKUP_PROVIDER.key).keepUnlistedValue()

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
        const val KEY_SUB_AUTO_UPDATE = "subAutoUpdateEnabled"
        const val KEY_SUB_AUTO_UPDATE_INTERVAL = "subAutoUpdateInterval"
        const val KEY_ROUTE_PROFILES = "routeProfiles"
        const val KEY_CURRENT_ROUTE = "currentRouteProfile"
    }
}
