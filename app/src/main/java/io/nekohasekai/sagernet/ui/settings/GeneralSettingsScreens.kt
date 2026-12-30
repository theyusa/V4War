package io.nekohasekai.sagernet.ui.settings

import io.nekohasekai.sagernet.ui.showUserMessage
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.preference.EditTextPreference
import androidx.lifecycle.lifecycleScope
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.SwitchPreference
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ServiceNotification
import io.nekohasekai.sagernet.bg.root.RootClient
import io.nekohasekai.sagernet.bg.root.RootExtras
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SettingValidators
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.remove
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.ui.AppManagerActivity
import io.nekohasekai.sagernet.ui.GroupSettingsActivity
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.utils.AlwaysOnVpn
import io.nekohasekai.sagernet.utils.AppLocale
import io.nekohasekai.sagernet.utils.BatteryOptimizations
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.LanSharingLogics
import io.nekohasekai.sagernet.utils.OemBackground
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Family
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.matsuri.nb4a.ui.ColorPickerPreference
import moe.matsuri.nb4a.ui.EditConfigPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference

class GeneralSettingsFragment : SettingsScreenFragment(R.xml.settings_general) {
    private lateinit var battery: Preference
    private lateinit var notificationPermission: Preference

    // After the write, so the service reads the new value.
    private val notificationListener = object : OnPreferenceDataStoreChangeListener {
        override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
            if (key in NOTIFICATION_KEYS && DataStore.serviceState.started) SagerNet.refreshNotification()
        }
    }

    override fun beforeInflate() = DataStore.initGlobal()

    override fun bind() {
        pref<SwitchPreference>(Key.HIDE_FROM_RECENT_APPS).setOnPreferenceChangeListener { _, newValue ->
            (activity as? MainActivity)?.applyHideFromRecentApps(newValue as Boolean)
            true
        }
        val language = pref<SimpleMenuPreference>(Key.APP_LANGUAGE)
        if (Build.VERSION.SDK_INT >= 33) {
            // Android also lets users change the app language outside this screen.
            val current = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales()[0]
            val tags = language.entryValues.map { it.toString() }
            language.value = tags.firstOrNull { it.equals(current?.toLanguageTag(), ignoreCase = true) }
                ?: tags.firstOrNull { it == current?.language }
                ?: ""
        }
        language.setOnPreferenceChangeListener { _, newValue ->
            val tag = newValue as String
            DataStore.appLanguage = tag
            val host = activity
            view?.postDelayed({
                if (!AppLocale.willChange(tag)) return@postDelayed
                if (host != null && !host.isFinishing && !host.isDestroyed) {
                    AppLocale.captureTransitionSnapshot(host)
                }
                AppLocale.apply(tag)
            }, 220L)
            true
        }

        DataStore.configurationStore.registerChangeListener(notificationListener)
        pref<MultiSelectListPreference>(Key.NOTIFICATION_ACTIONS).summaryProvider =
            Preference.SummaryProvider<MultiSelectListPreference> { p ->
                val chosen = p.values
                p.entryValues.indices.filter { p.entryValues[it].toString() in chosen }
                    .joinToString(", ") { p.entries[it] }
                    .ifEmpty { getString(androidx.preference.R.string.not_set) }
            }
        notificationPermission = pref(KEY_NOTIFICATION_PERMISSION)
        notificationPermission.setOnPreferenceClickListener {
            openNotificationSettings()
            true
        }

        battery = pref(KEY_BATTERY_OPTIMIZATION)
        battery.setOnPreferenceClickListener {
            val context = requireContext()
            if (!BatteryOptimizations.launch(context, BatteryOptimizations.actionIntent(context))) {
                toast(R.string.battery_settings_missing)
            }
            true
        }
        pref<Preference>(KEY_BACKGROUND_RESTRICTIONS).setOnPreferenceClickListener {
            OemBackground.open(requireContext())
            true
        }
    }

    override fun onDestroy() {
        DataStore.configurationStore.unregisterChangeListener(notificationListener)
        super.onDestroy()
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference.key == Key.NOTIFICATION_ACTIONS) {
            pickNotificationActions(preference as MultiSelectListPreference)
        } else {
            super.onDisplayPreferenceDialog(preference)
        }
    }

    /** The template shows three buttons: once three are ticked the others are greyed out. */
    private fun pickNotificationActions(preference: MultiSelectListPreference) {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val view = LayoutInflater.from(builder.context).inflate(R.layout.layout_notification_actions, null)
        val list = view.findViewById<LinearLayout>(R.id.actions)
        val values = preference.entryValues.map { it.toString() }
        val boxes = preference.entries.mapIndexed { i, entry ->
            MaterialCheckBox(list.context).apply {
                text = entry
                isChecked = values[i] in preference.values
                list.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        fun sync() {
            val full = boxes.count { it.isChecked } >= ServiceNotification.MAX_ACTIONS
            for (box in boxes) box.isEnabled = box.isChecked || !full
        }
        for (box in boxes) {
            box.setOnCheckedChangeListener { _, _ ->
                HapticHelper.perform(requireContext(), box, HapticHelper.HapticKind.TOGGLE)
                sync()
            }
        }
        sync()
        val dialog = builder.setTitle(preference.title)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val chosen = values.filterIndexedTo(HashSet()) { i, _ -> boxes[i].isChecked }
                if (preference.callChangeListener(chosen)) preference.values = chosen
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        }
        dialog.show()
    }

    override fun refreshScreenState() {
        val context = requireContext()
        if (::battery.isInitialized) {
            when (BatteryOptimizations.state(context)) {
                BatteryOptimizations.State.UNRESTRICTED -> battery.setBadgeStatus(R.string.battery_state_unrestricted)
                BatteryOptimizations.State.OPTIMIZED -> battery.setBadgeStatus(
                    R.string.settings_badge_optimized, R.string.battery_state_optimized,
                )
                BatteryOptimizations.State.RESTRICTED -> battery.setBadgeStatus(
                    R.string.settings_badge_restricted, R.string.battery_state_restricted,
                )
            }
        }
        if (::notificationPermission.isInitialized) {
            if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                notificationPermission.setBadgeStatus(R.string.notification_permission_allowed)
            } else {
                notificationPermission.setBadgeStatus(
                    R.string.settings_badge_blocked, R.string.notification_permission_blocked,
                )
            }
        }
    }

    private fun openNotificationSettings() {
        val context = requireContext()
        val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            app
        }
        for (candidate in listOf(intent, app)) {
            try {
                startActivity(candidate)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }

    private companion object {
        const val KEY_BATTERY_OPTIMIZATION = "batteryOptimization"
        const val KEY_BACKGROUND_RESTRICTIONS = "backgroundRestrictions"
        const val KEY_NOTIFICATION_PERMISSION = "notificationPermission"
        val NOTIFICATION_KEYS = setOf(Key.NOTIFICATION_ACTIONS, Key.SHOW_DIRECT_SPEED, Key.SHOW_GROUP_IN_NOTIFICATION)
    }
}

class VpnSettingsFragment : SettingsScreenFragment(R.xml.settings_vpn) {

    private lateinit var autoConnect: SwitchPreference
    private lateinit var alwaysOn: Preference
    private lateinit var proxyApps: SwitchPreference
    private var appsBefore: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.containsKey(STATE_APPS_BEFORE) == true) {
            appsBefore = savedInstanceState.getInt(STATE_APPS_BEFORE)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        appsBefore?.let { outState.putInt(STATE_APPS_BEFORE, it) }
    }

    override fun beforeInflate() {
        DataStore.initGlobal()
    }

    private lateinit var rootSettings: Preference
    private lateinit var showRootOptions: SwitchPreference

    override fun bind() {
        val serviceMode = pref<SimpleMenuPreference>(Key.SERVICE_MODE)
        rootSettings = pref(KEY_ROOT_SETTINGS)
        showRootOptions = pref(SettingsRegistry.SHOW_ROOT_OPTIONS.key)
        showRootOptions.setOnPreferenceChangeListener { _, newValue ->
            showRootSettings(forceShow = newValue == true)
            true
        }
        serviceMode.setOnPreferenceChangeListener { _, newValue ->
            val mode = newValue.toString()
            when {
                mode == Key.MODE_ROOT && !DataStore.rootMode -> {
                    enterRootMode(serviceMode)
                    false
                }

                mode != Key.MODE_ROOT && DataStore.rootMode -> {
                    leaveRootMode(serviceMode, mode)
                    false
                }

                else -> {
                    if (DataStore.serviceState.started) SagerNet.stopService()
                    RootExtras.syncVpnServiceComponent(requireContext(), mode)
                    showRootSettings(mode)
                    true
                }
            }
        }
        // The boot receiver follows the switch at once, not only at the next service start.
        autoConnect = pref(SettingsRegistry.REMEMBER_ENABLE.key)
        autoConnect.setOnPreferenceChangeListener { _, newValue ->
            BootReceiver.enabled = newValue as Boolean
            true
        }
        alwaysOn = pref(KEY_ALWAYS_ON_VPN)
        alwaysOn.setOnPreferenceClickListener {
            if (!AlwaysOnVpn.openSettings(requireContext())) toast(R.string.vpn_settings_missing)
            true
        }
        pref<SwitchPreference>(SettingsRegistry.KILL_SWITCH.key).setOnPreferenceChangeListener { _, newValue ->
            if (newValue == false) {
                SagerNet.killSwitchOff()
                // Kept root rules outlive a killed service, which would have taken the broadcast.
                val state = DataStore.serviceState
                if (DataStore.rootMode && (state == BaseService.State.Stopped || state == BaseService.State.Idle)) {
                    cleanUpRoot()
                }
            }
            // It keeps the direct IPs of enable_tun_routing in the tun.
            if (DataStore.enableTunRouting) needReload()
            true
        }

        bindTunnel()
        if (Build.VERSION.SDK_INT < 28) pref<Preference>(Key.METERED_NETWORK).remove()
        reloadOn(Key.METERED_NETWORK, Key.ALLOW_BYPASS)
    }

    private fun bindTunnel() {
        val autoMtu = pref<SwitchPreference>(SettingsRegistry.VPN_AUTO_MTU.key)
        val mtu = pref<EditTextPreference>(SettingsRegistry.VPN_MTU.key)
        val vpnIpv6 = pref<SwitchPreference>(SettingsRegistry.VPN_IPV6.key)
        mtu.setOnBindEditTextListener(EditTextPreferenceModifiers.Number)
        checkInt(mtu.key, R.string.invalid_number) { it in MIN_MTU..MAX_MTU }
        validation.bind(mtu.key, Validation.Rules.int(MIN_MTU.toLong(), MAX_MTU.toLong(), Empty.Required)).gate()
        validation.addRule(listOf(mtu.key, vpnIpv6.key), Severity.Warning, mtu.title?.toString()) {
            val value = Validation.toInt(mtu.text.orEmpty())
            if (autoMtu.isChecked || !vpnIpv6.isChecked || value == null || value >= MIN_IPV6_MTU || value < MIN_MTU) ""
            else vtr(R.string.validation_mtu_ipv6, MIN_IPV6_MTU.toString())
        }
        fun syncAutoMtuUi(enabled: Boolean, ipv6: Boolean) {
            mtu.isEnabled = !enabled
            if (enabled) {
                val resolved = io.nekohasekai.sagernet.bg.AutoMtuResolver.resolveCurrent(ipv6Enabled = ipv6)
                val netLabel = getString(
                    when (resolved.networkKind) {
                        io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.WIFI -> R.string.vpn_auto_mtu_net_wifi
                        io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.CELLULAR -> R.string.vpn_auto_mtu_net_cellular
                        io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.ETHERNET -> R.string.vpn_auto_mtu_net_ethernet
                        io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.OTHER -> R.string.vpn_auto_mtu_net_other
                    }
                )
                mtu.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                    getString(R.string.vpn_auto_mtu_active_summary, resolved.mtu, netLabel)
                }
            } else {
                mtu.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }
        }
        syncAutoMtuUi(autoMtu.isChecked, vpnIpv6.isChecked)
        autoMtu.setOnPreferenceChangeListener { _, newValue ->
            syncAutoMtuUi(newValue as Boolean, vpnIpv6.isChecked)
            needReload()
            true
        }
        pref<Preference>("vpn_mtu_optimizer").setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), io.nekohasekai.sagernet.ui.MtuOptimizerActivity::class.java))
            true
        }

        proxyApps = pref(Key.PROXY_APPS)
        proxyApps.setOnPreferenceClickListener {
            openAppList()
            true
        }
        // Without a list the mode changes nothing, so switching it on opens the list.
        proxyApps.setOnPreferenceChangeListener { _, newValue ->
            when {
                GeneratorSettings.splitLines(DataStore.individual).isNotEmpty() -> needReload()
                newValue as Boolean -> openAppList()
            }
            true
        }

        val ranges = pref<StringListPreference>(SettingsRegistry.VPN_PRIVATE_RANGES.key)
        val bypassPrivate = pref<SwitchPreference>(KEY_BYPASS_PRIVATE_RANGES)
        bypassPrivate.isChecked = !DataStore.disablePrivateRangeBypass
        ranges.isEnabled = bypassPrivate.isChecked
        bypassPrivate.setOnPreferenceChangeListener { _, newValue ->
            val on = newValue as Boolean
            DataStore.disablePrivateRangeBypass = !on
            ranges.isEnabled = on
            needReload()
            true
        }
        val savedRanges = DataStore.vpnPrivateRanges
        val widenedRanges = savedRanges.map(SettingChecks::withPrefixLength)
        if (widenedRanges != savedRanges) ranges.showUnsaved(widenedRanges.joinToString("\n"))
        validation.bindLines(ranges.key, SettingChecks::privateRange).gate()
        pref<Preference>(KEY_RESTORE_RANGES).setOnPreferenceClickListener {
            ranges.text = SettingsRegistry.DEFAULT_PRIVATE_RANGES.joinToString("\n")
            needReload()
            true
        }

        val ipv4 = pref<EditTextPreference>(SettingsRegistry.VPN_TUN_IPV4_CIDR.key)
        val ipv6 = pref<EditTextPreference>(SettingsRegistry.VPN_TUN_IPV6_CIDR.key)
        gateText(ipv4.key, Validation.Rules.cidr(Family.V4), invalid = R.string.invalid_cidr) {
            SettingValidators.isCidr(it, ipv6 = false)
        }
        gateText(ipv6.key, Validation.Rules.cidr(Family.V6), invalid = R.string.invalid_cidr) {
            SettingValidators.isCidr(it, ipv6 = true)
        }
        pref<Preference>(KEY_RESTORE_ADDRESSES).setOnPreferenceClickListener {
            ipv4.text = SettingsRegistry.DEFAULT_TUN_IPV4_CIDR
            ipv6.text = SettingsRegistry.DEFAULT_TUN_IPV6_CIDR
            needReload()
            true
        }

        reloadOn(
            SettingsRegistry.VPN_MTU.key,
            SettingsRegistry.VPN_TUN_STACK.key,
            SettingsRegistry.VPN_IPV6.key,
            SettingsRegistry.ENABLE_TUN_ROUTING.key,
            ranges.key,
        )
    }

    /** The root manager asks first; without root the mode stays. */
    private fun enterRootMode(serviceMode: SimpleMenuPreference) = changeModeLater(serviceMode) {
        if (!withContext(Dispatchers.IO) { runCatching { RootClient.requestRoot() }.getOrDefault(false) }) {
            toast(R.string.root_no_access)
            return@changeModeLater
        }
        if (DataStore.serviceState.started) SagerNet.stopService()
        serviceMode.value = Key.MODE_ROOT
        RootExtras.syncVpnServiceComponent(requireContext())
        rootSettings.isVisible = true
    }

    /**
     * The root service stops before the mode changes and the root rules go after it: rules a kill switch kept at that
     * stop would block the apps they captured in the new mode.
     */
    private fun leaveRootMode(serviceMode: SimpleMenuPreference, mode: String) = changeModeLater(serviceMode) {
        fun running() = DataStore.serviceState.canStop || DataStore.serviceState == BaseService.State.Stopping
        if (running()) {
            SagerNet.stopService()
            withTimeoutOrNull(ROOT_STOP_TIMEOUT_MS) {
                while (running()) delay(100L)
            }
        }
        // The main activity binds the new mode's service as soon as the mode is written.
        RootExtras.syncVpnServiceComponent(requireContext(), mode)
        serviceMode.value = mode
        showRootSettings(mode)
        cleanUpRoot()
    }

    /** VPN mode keeps the entry for VPN + root. */
    private fun showRootSettings(
        mode: String = DataStore.serviceMode,
        forceShow: Boolean = DataStore.showRootOptions,
    ) {
        val detected = RootClient.available || DataStore.rootMode
        val available = detected || forceShow
        if (::showRootOptions.isInitialized) {
            showRootOptions.isVisible = !RootClient.available || forceShow
        }
        val manualTransparent = DataStore.tproxyInboundEnable || DataStore.redirectInboundEnable
        rootSettings.isVisible = available || DataStore.rootVpnRedirect || manualTransparent
        val menu = pref<SimpleMenuPreference>(Key.SERVICE_MODE)
        val entries = resources.getStringArray(R.array.service_modes)
        val values = resources.getStringArray(R.array.service_mode_values)
        menu.entries = if (available) entries + getString(R.string.service_mode_root) else entries
        menu.entryValues = if (available) values + Key.MODE_ROOT else values
    }

    /**
     * The menu is off while [change] runs. Turning it back on rebinds it, which also drops the refused pick from its
     * spinner: picking the same entry again would not reach the listener otherwise.
     */
    private fun changeModeLater(serviceMode: SimpleMenuPreference, change: suspend () -> Unit) {
        serviceMode.isEnabled = false
        lifecycleScope.launch {
            try {
                change()
            } finally {
                serviceMode.isEnabled = true
            }
        }
    }

    private fun cleanUpRoot() {
        // granted is false in a fresh UI process; the bridge asks :bg, which has its own grant.
        if (RootClient.notDenied) runOnDefaultDispatcher { runCatching { RootClient.cleanup() }.onFailure { Logs.w(it) } }
    }

    private fun openAppList() {
        appsBefore = appsState()
        startActivity(Intent(requireContext(), AppManagerActivity::class.java))
    }

    /** What that screen changes in a running service; a per-app mode without apps does nothing. */
    private fun appsState(): Int {
        val packages = if (DataStore.proxyApps) GeneratorSettings.splitLines(DataStore.individual).toSet() else emptySet()
        val mode = if (packages.isEmpty()) null else listOf(DataStore.bypass, packages, DataStore.blockExcludedApps)
        return listOf(mode, DataStore.inboundAuth).hashCode()
    }

    override fun onResume() {
        super.onResume()
        val before = appsBefore
        if (before != null) {
            appsBefore = null
            if (before != appsState()) needReload()
        }
    }

    override fun refreshScreenState() {
        if (::proxyApps.isInitialized) proxyApps.isChecked = DataStore.proxyApps
        findPreference<SwitchPreference>(SettingsRegistry.VPN_AUTO_MTU.key)?.let { autoPref ->
            val auto = DataStore.vpnAutoMtu
            autoPref.isChecked = auto
            findPreference<EditTextPreference>(SettingsRegistry.VPN_MTU.key)?.let { mtuPref ->
                mtuPref.text = DataStore.vpnMtu.toString()
                mtuPref.isEnabled = !auto
                if (auto) {
                    val resolved = io.nekohasekai.sagernet.bg.AutoMtuResolver.resolveCurrent(ipv6Enabled = DataStore.vpnIpv6)
                    val netLabel = getString(
                        when (resolved.networkKind) {
                            io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.WIFI -> R.string.vpn_auto_mtu_net_wifi
                            io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.CELLULAR -> R.string.vpn_auto_mtu_net_cellular
                            io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.ETHERNET -> R.string.vpn_auto_mtu_net_ethernet
                            io.nekohasekai.sagernet.bg.AutoMtuResolver.NetworkKind.OTHER -> R.string.vpn_auto_mtu_net_other
                        }
                    )
                    mtuPref.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                        getString(R.string.vpn_auto_mtu_active_summary, resolved.mtu, netLabel)
                    }
                } else {
                    mtuPref.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
                }
            }
        }
        if (!::alwaysOn.isInitialized) return
        showRootSettings()
        val alwaysOnState = AlwaysOnVpn.state()
        when (alwaysOnState) {
            AlwaysOnVpn.State.OFF -> alwaysOn.setBadgeStatus(R.string.off, R.string.always_on_vpn_off)
            AlwaysOnVpn.State.ON -> alwaysOn.setBadgeStatus(R.string.on, R.string.always_on_vpn_on)
            AlwaysOnVpn.State.LOCKDOWN -> alwaysOn.setBadgeStatus(
                R.string.settings_badge_lockdown, R.string.always_on_vpn_lockdown,
            )
            AlwaysOnVpn.State.UNKNOWN -> alwaysOn.setBadgeStatus(
                R.string.service_status_unknown, R.string.always_on_vpn_unknown,
            )
        }
        val superseded = alwaysOnState == AlwaysOnVpn.State.ON || alwaysOnState == AlwaysOnVpn.State.LOCKDOWN
        autoConnect.setSummary(if (superseded) R.string.auto_connect_superseded else R.string.auto_connect_summary)
    }

    private companion object {
        const val STATE_APPS_BEFORE = "apps_before"
        const val MIN_MTU = 1000
        const val MAX_MTU = 10000
        const val MIN_IPV6_MTU = 1280
        const val KEY_ALWAYS_ON_VPN = "alwaysOnVpn"
        const val KEY_BYPASS_PRIVATE_RANGES = "tunBypassPrivateRanges"
        const val KEY_RESTORE_RANGES = "tunRestoreRanges"
        const val KEY_RESTORE_ADDRESSES = "tunRestoreAddresses"
        const val KEY_ROOT_SETTINGS = "rootSettings"
        const val ROOT_STOP_TIMEOUT_MS = 5000L
    }
}

class ProxySettingsFragment : SettingsScreenFragment(R.xml.settings_proxy) {
    override fun beforeInflate() = DataStore.initGlobal()

    override fun bind() {
        val port = pref<EditTextPreference>(SettingsRegistry.INBOUND_SOCKS_PORT.key)
        gateText(
            port.key,
            SettingChecks.listenPort(SettingChecks.Listener.MIXED),
            invalid = R.string.invalid_port,
            valid = SettingValidators::isPort,
        )
        port.setOnBindEditTextListener(EditTextPreferenceModifiers.Port)

        val randomPort = pref<SwitchPreference>(SettingsRegistry.RANDOM_INBOUND_PORT.key)
        val allowLan = pref<SwitchPreference>(KEY_ALLOW_LAN)
        validation.bind(KEY_ALLOW_LAN) {
            val address = DataStore.inboundAddress
            Validation.ip(address).ifEmpty { null }?.let { vtr(R.string.validation_form_issue, address, it) }.orEmpty()
        }
        allowLan.isChecked = DataStore.allowLanAccess
        allowLan.setOnPreferenceChangeListener { _, newValue ->
            val enableLan = newValue as Boolean
            DataStore.inboundAddress = if (enableLan) SettingsRegistry.LAN_ADDRESS else SettingsRegistry.LOOPBACK_ADDRESS
            if (enableLan) {
                if (LanSharingLogics.clashApiSecretShouldBeGenerated(DataStore.coreBoxClashApiSecret)) {
                    DataStore.coreBoxClashApiSecret = LanSharingLogics.generateClashApiSecret()
                }
                val clashDecision = LanSharingLogics.ensureClashApiEnabledPort(DataStore.coreBoxClashApi)
                if (clashDecision.changed) {
                    DataStore.coreBoxClashApi = clashDecision.newRawPort
                }
            }
            needReload()
            true
        }

        val appendHttpProxy = pref<SwitchPreference>(Key.APPEND_HTTP_PROXY)
        val httpProxyBypass = pref<EditTextPreference>(Key.HTTP_PROXY_BYPASS)
        httpProxyBypass.setOnBindEditTextListener(EditTextPreferenceModifiers.Hosts)
        httpProxyBypass.summaryProvider = LinesSummaryProvider(maxLines = 1)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            appendHttpProxy.isVisible = false
            httpProxyBypass.isVisible = false
        }

        val inboundAuth = pref<SwitchPreference>(SettingsRegistry.INBOUND_AUTH.key)
        val inboundUser = pref<EditTextPreference>(SettingsRegistry.INBOUND_USER.key)
        val inboundPass = pref<EditTextPreference>(SettingsRegistry.INBOUND_PASS.key)
        inboundPass.summaryProvider = GroupSettingsActivity.PasswordSummaryProvider
        pref<EditConfigPreference>(SettingsRegistry.CUSTOM_INBOUND.key).useConfigStore(SettingsRegistry.CUSTOM_INBOUND.key)

        var mixedDisabled = DataStore.disableMixedInbound
        fun updateHttpProxyState(
            authOn: Boolean = inboundAuth.isChecked,
            append: Boolean = appendHttpProxy.isChecked,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            appendHttpProxy.isEnabled = !mixedDisabled && !authOn
            appendHttpProxy.summary = getString(
                when {
                    mixedDisabled -> R.string.append_http_proxy_mixed_disabled
                    authOn -> R.string.append_http_proxy_auth_on
                    else -> R.string.append_http_proxy_sum
                }
            )
            httpProxyBypass.isEnabled = appendHttpProxy.isEnabled && append
        }

        fun updateMixedState(disabled: Boolean) {
            mixedDisabled = disabled
            for (p in listOf(randomPort, allowLan, inboundAuth)) p.isEnabled = !disabled
            port.isEnabled = !disabled && !randomPort.isChecked
            if (disabled) {
                port.summaryProvider = null
                port.summary = getString(R.string.mixed_inbound_disabled)
            } else {
                port.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }
            inboundUser.isEnabled = !disabled && inboundAuth.isChecked
            inboundPass.isEnabled = !disabled && inboundAuth.isChecked
            updateHttpProxyState()
        }
        updateMixedState(mixedDisabled)

        pref<SwitchPreference>(SettingsRegistry.DISABLE_MIXED_INBOUND.key).setOnPreferenceChangeListener { _, newValue ->
            val disabled = newValue as Boolean
            if (disabled && DataStore.serviceMode != Key.MODE_VPN) {
                showUserMessage(
                    requireContext(),
                    getString(R.string.disable_mixed_inbound_proxy_toast, DataStore.inboundSocksPort),
                    Toast.LENGTH_LONG
                )
            }
            updateMixedState(disabled)
            needReload()
            true
        }

        inboundAuth.setOnPreferenceChangeListener { _, newValue ->
            val authOn = newValue as Boolean
            inboundUser.isEnabled = !mixedDisabled && authOn
            inboundPass.isEnabled = !mixedDisabled && authOn
            updateHttpProxyState(authOn = authOn)
            needReload()
            true
        }

        appendHttpProxy.setOnPreferenceChangeListener { _, newValue ->
            updateHttpProxyState(append = newValue as Boolean)
            needReload()
            true
        }

        randomPort.setOnPreferenceChangeListener { _, newValue ->
            port.isEnabled = !mixedDisabled && !(newValue as Boolean)
            needReload()
            true
        }

        reloadOn(
            SettingsRegistry.INBOUND_USER.key,
            SettingsRegistry.INBOUND_PASS.key,
            Key.HTTP_PROXY_BYPASS,
        )
    }

    private companion object {
        const val KEY_ALLOW_LAN = "inboundAllowLan"
    }
}

/**
 * Appearance & Personalization (Theme Studio, colors, AMOLED/White, haptics,
 * and profile/group list appearance).
 */
class AppearanceSettingsFragment : SettingsScreenFragment(R.xml.settings_appearance) {

    override fun bind() {
        // Migrate legacy Dark + Amoled toggle to Normal AMOLED surface mode
        if (DataStore.nightTheme == Theme.NIGHT_DARK && DataStore.amoledTheme) {
            DataStore.nightTheme = Theme.NIGHT_AMOLED
        }

        findPreference<Preference>("themeStudio")?.setOnPreferenceChangeListener { _, _ ->
            applyPreferenceIconTint()
            true
        }

        val appTheme = pref<ColorPickerPreference>(Key.APP_THEME)
        appTheme.setOnPreferenceChangeListener { _, _ ->
            applyPreferenceIconTint()
            true
        }
        pref<Preference>(Key.DOCK_STYLE).setOnPreferenceClickListener {
            startActivity(android.content.Intent(requireContext(), DockStyleActivity::class.java))
            true
        }
        findPreference<Preference>(Key.UI_DISPLAY_SCALE)?.setOnPreferenceClickListener {
            showUiScaleDialog(
                titleRes = R.string.ui_display_scale,
                descRes = R.string.ui_display_scale_desc,
                iconRes = R.drawable.ic_baseline_grid_view_24,
                minPercent = io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MIN,
                maxPercent = io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MAX,
                currentPercent = io.nekohasekai.sagernet.ui.ThemedActivity.parseUiScalePercent(
                    DataStore.uiDisplayScale,
                    io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MIN,
                    io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MAX,
                ),
            ) { selected ->
                val next = selected.toString()
                if (DataStore.uiDisplayScale != next) {
                    DataStore.uiDisplayScale = next
                    updateScaleSummaries()
                    activity?.recreate()
                }
            }
            true
        }
        findPreference<Preference>(Key.UI_FONT_SCALE)?.setOnPreferenceClickListener {
            showUiScaleDialog(
                titleRes = R.string.log_font_size,
                descRes = R.string.ui_font_scale_desc,
                iconRes = R.drawable.baseline_wrap_text_24,
                minPercent = io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MIN,
                maxPercent = io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MAX,
                currentPercent = io.nekohasekai.sagernet.ui.ThemedActivity.parseUiScalePercent(
                    DataStore.uiFontScale,
                    io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MIN,
                    io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MAX,
                ),
            ) { selected ->
                val next = selected.toString()
                if (DataStore.uiFontScale != next) {
                    DataStore.uiFontScale = next
                    updateScaleSummaries()
                    activity?.recreate()
                }
            }
            true
        }
        findPreference<Preference>(Key.LIVE_BACKGROUND)?.apply {
            setOnPreferenceClickListener {
                startActivity(android.content.Intent(requireContext(), BackgroundAnimationActivity::class.java))
                true
            }
        }
        bindProfileShowItems()
        pref<SwitchPreference>(Key.TINT_PREFERENCE_ICONS).setOnPreferenceChangeListener { _, newValue ->
            DataStore.tintPreferenceIcons = newValue as Boolean
            listView?.post {
                if (!isAdded) return@post
                applyPreferenceIconTint()
                listView?.adapter?.notifyDataSetChanged()
                (activity as? MainActivity)?.let { host ->
                    ExpressiveSettingsHelper.applyDrawerMaskedIcons(host.binding.navView, host)
                }
            }
            true
        }
        pref<SwitchPreference>("haptic_enabled").setOnPreferenceChangeListener { _, newValue ->
            val enabled = newValue as Boolean
            DataStore.hapticEnabled = enabled
            if (enabled) {
                HapticHelper.perform(
                    requireContext(),
                    listView,
                    HapticHelper.HapticKind.TOGGLE,
                    forceStrength = DataStore.hapticStrength,
                )
            }
            true
        }
        pref<SimpleMenuPreference>("haptic_strength").setOnPreferenceChangeListener { _, newValue ->
            val strength = (newValue as? String)?.toIntOrNull() ?: HapticHelper.STRENGTH_MEDIUM
            DataStore.hapticStrength = strength
            if (DataStore.hapticEnabled) {
                HapticHelper.perform(
                    requireContext(),
                    listView,
                    HapticHelper.HapticKind.TOGGLE,
                    forceStrength = strength,
                )
            }
            true
        }
    }

    override fun refreshScreenState() {
        updateScaleSummaries()
        findPreference<Preference>(Key.DOCK_STYLE)?.summary =
            getString(io.nekohasekai.sagernet.widget.DockStyle.saved().title)
        findPreference<Preference>(Key.LIVE_BACKGROUND)?.summary =
            getString(io.nekohasekai.sagernet.widget.LiveBackgroundView.nameResFor(DataStore.liveBackground))
        refreshProfileShowItems()
    }

    private fun bindProfileShowItems() {
        val outIpPref = findPreference<SwitchPreference>("show_profile_out_ip")
        val speedPref = findPreference<SwitchPreference>("show_profile_speed")
        fun applyToAllGroups(outIp: Boolean, speed: Boolean) {
            val value = when {
                outIp && speed -> io.nekohasekai.sagernet.database.TestShowItems.ALL
                outIp -> io.nekohasekai.sagernet.database.TestShowItems.IP_ONLY
                speed -> io.nekohasekai.sagernet.database.TestShowItems.SPEED_ONLY
                else -> io.nekohasekai.sagernet.database.TestShowItems.NONE
            }.value
            runOnDefaultDispatcher {
                for (group in io.nekohasekai.sagernet.database.GroupRepo.all()) {
                    io.nekohasekai.sagernet.ui.profiles.GroupFields.update(group.id) {
                        it.testItemsToShow = value
                    }?.let { io.nekohasekai.sagernet.database.GroupRepo.postUpdate(it) }
                }
            }
        }
        outIpPref?.setOnPreferenceChangeListener { _, newValue ->
            applyToAllGroups(newValue as Boolean, speedPref?.isChecked == true)
            true
        }
        speedPref?.setOnPreferenceChangeListener { _, newValue ->
            applyToAllGroups(outIpPref?.isChecked == true, newValue as Boolean)
            true
        }
        refreshProfileShowItems()
    }

    private fun refreshProfileShowItems() {
        val outIpPref = findPreference<SwitchPreference>("show_profile_out_ip") ?: return
        val speedPref = findPreference<SwitchPreference>("show_profile_speed") ?: return
        runOnDefaultDispatcher {
            val current = io.nekohasekai.sagernet.database.GroupRepo.current()
            val shown = io.nekohasekai.sagernet.database.TestShowItems.of(current.testItemsToShow)
            io.nekohasekai.sagernet.ktx.onMainDispatcher {
                if (!isAdded) return@onMainDispatcher
                outIpPref.isChecked = shown.showIp
                speedPref.isChecked = shown.showSpeed
            }
        }
    }

    private fun updateScaleSummaries() {
        val display = io.nekohasekai.sagernet.ui.ThemedActivity.parseUiScalePercent(
            DataStore.uiDisplayScale,
            io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MIN,
            io.nekohasekai.sagernet.ui.ThemedActivity.DISPLAY_SCALE_MAX,
        )
        val font = io.nekohasekai.sagernet.ui.ThemedActivity.parseUiScalePercent(
            DataStore.uiFontScale,
            io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MIN,
            io.nekohasekai.sagernet.ui.ThemedActivity.FONT_SCALE_MAX,
        )
        findPreference<Preference>(Key.UI_DISPLAY_SCALE)?.summary =
            if (display == 100) getString(R.string.ui_scale_summary_default) else "$display%"
        findPreference<Preference>(Key.UI_FONT_SCALE)?.summary =
            if (font == 100) getString(R.string.ui_scale_summary_default) else "$font%"
    }

    private fun showUiScaleDialog(
        titleRes: Int,
        descRes: Int,
        iconRes: Int,
        minPercent: Int,
        maxPercent: Int,
        currentPercent: Int,
        onApply: (Int) -> Unit,
    ) {
        val ctx = requireContext()
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val step = 5
        val snapped = (((currentPercent - minPercent + step / 2) / step) * step + minPercent).coerceIn(minPercent, maxPercent)
        var selected = snapped

        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }

        val valueText = android.widget.TextView(ctx).apply {
            text = "$selected%"
            textSize = 28f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
            setTextColor(
                com.google.android.material.color.MaterialColors.getColor(
                    ctx,
                    androidx.appcompat.R.attr.colorPrimary,
                    android.graphics.Color.WHITE,
                ),
            )
            setPadding(0, dp(4), 0, dp(12))
        }
        container.addView(valueText)

        val slider = com.google.android.material.slider.Slider(ctx).apply {
            valueFrom = minPercent.toFloat()
            valueTo = maxPercent.toFloat()
            stepSize = step.toFloat()
            value = selected.toFloat()
            setLabelFormatter { "${it.toInt()}%" }
            addOnChangeListener { view, value, fromUser ->
                val pct = value.toInt()
                if (pct != selected) {
                    selected = pct
                    valueText.text = "$pct%"
                    if (fromUser) HapticHelper.perform(ctx, view, HapticHelper.HapticKind.SELECTION)
                }
            }
        }
        container.addView(slider)

        val rangeRow = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(2), dp(4), dp(12))
        }
        val mutedColor = com.google.android.material.color.MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            android.graphics.Color.GRAY,
        )
        rangeRow.addView(
            android.widget.TextView(ctx).apply {
                text = "$minPercent%"
                textSize = 12f
                setTextColor(mutedColor)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        rangeRow.addView(
            android.widget.TextView(ctx).apply {
                text = "$maxPercent%"
                textSize = 12f
                setTextColor(mutedColor)
                gravity = android.view.Gravity.END
            },
        )
        container.addView(rangeRow)

        val descText = android.widget.TextView(ctx).apply {
            text = getString(descRes)
            textSize = 13f
            setTextColor(mutedColor)
        }
        container.addView(descText)

        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setIcon(iconRes)
            .setTitle(titleRes)
            .setView(container)
            .setNeutralButton("100%") { _, _ -> onApply(100) }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.apply) { _, _ -> onApply(selected) }
            .showExpressive()
    }
}
