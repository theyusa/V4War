package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.plugin.PluginDownloadManager
import io.nekohasekai.sagernet.plugin.PluginFieldSpec
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginPreferences
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.plugin.PluginProtocolSchema
import io.nekohasekai.sagernet.plugin.PluginUpdateChecker
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.applyExpressiveSettingsStyle
import io.nekohasekai.sagernet.widget.applyListInsets
import moe.matsuri.nb4a.ui.SimpleMenuPreference

/**
 * Full-screen Material 3 Expressive settings and diagnostics screen for one external protocol plugin.
 * Displays plugin status, engine metadata, protocol defaults backed by [PluginPreferences], and runtime options.
 */
class PluginProtocolDefaultsActivity : ThemedActivity() {

    companion object {
        const val EXTRA_PROTOCOL_TYPE = "protocol_type"
        const val EXTRA_LATEST_VERSION = "latest_version"
        const val EXTRA_DOWNLOAD_URL = "download_url"

        fun intent(
            context: Context,
            protocolType: String,
            latestVersion: String? = null,
            downloadUrl: String? = null,
        ): Intent = Intent(context, PluginProtocolDefaultsActivity::class.java).apply {
            putExtra(EXTRA_PROTOCOL_TYPE, protocolType)
            if (!latestVersion.isNullOrBlank()) putExtra(EXTRA_LATEST_VERSION, latestVersion)
            if (!downloadUrl.isNullOrBlank()) putExtra(EXTRA_DOWNLOAD_URL, downloadUrl)
        }
    }

    private lateinit var installCoordinator: PluginInstallCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.layout_webdav_settings)

        installCoordinator = PluginInstallCoordinator(this) {
            val fragment = supportFragmentManager.findFragmentById(R.id.settings) as? DefaultsFragment
            fragment?.reloadAfterInstall()
        }

        val proto = intent?.getStringExtra(EXTRA_PROTOCOL_TYPE)?.trim().orEmpty()
        val catalog = PluginManager.findCatalogEntry(proto)
        val installed = PluginManager.findByProtocol(this, proto)
        val displayName = catalog?.displayName ?: installed?.label?.ifBlank { null } ?: proto.uppercase()

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            findViewById(android.R.id.content),
            getString(R.string.plugins_settings_title, displayName),
        )

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.settings,
                    DefaultsFragment().apply {
                        arguments = Bundle().apply {
                            putString(EXTRA_PROTOCOL_TYPE, proto)
                            putString(EXTRA_LATEST_VERSION, intent?.getStringExtra(EXTRA_LATEST_VERSION))
                            putString(EXTRA_DOWNLOAD_URL, intent?.getStringExtra(EXTRA_DOWNLOAD_URL))
                        }
                    },
                )
                .commit()
        }
    }

    fun triggerPluginInstall(request: PluginDownloadManager.InstallRequest) {
        installCoordinator.startInstallOrOpenBrowser(request)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    class DefaultsFragment : PreferenceFragmentCompat() {

        private lateinit var protocolType: String
        private var displayName: String = ""
        private var latestVersion: String? = null
        private var downloadUrl: String? = null

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            listView.layoutManager = FixedLinearLayoutManager(listView)
            listView.applyListInsets()
            applyExpressiveSettingsStyle()
        }

        override fun onResume() {
            super.onResume()
            reloadAfterInstall()
        }

        fun reloadAfterInstall() {
            if (!isAdded) return
            buildScreen()
            view?.let { applyExpressiveSettingsStyle() }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            protocolType = arguments?.getString(EXTRA_PROTOCOL_TYPE)?.trim().orEmpty()
            latestVersion = arguments?.getString(EXTRA_LATEST_VERSION)?.trim()?.ifEmpty { null }
            downloadUrl = arguments?.getString(EXTRA_DOWNLOAD_URL)?.trim()?.ifEmpty { null }
            buildScreen()
        }

        private fun buildScreen() {
            val ctx = requireContext()
            val catalog = PluginManager.findCatalogEntry(protocolType)
            val installed = PluginManager.findByProtocol(ctx, protocolType)
            val spec = PluginProtocolSchema.specFor(protocolType)
            displayName = catalog?.displayName ?: installed?.label?.ifBlank { null } ?: protocolType.uppercase()

            val screen = preferenceManager.createPreferenceScreen(ctx)
            preferenceScreen = screen

            // ----------------------------------------------------------------- 1. Plugin Information & Status
            val infoCategory = PreferenceCategory(ctx).apply {
                setTitle(R.string.plugin_info_category)
            }
            screen.addPreference(infoCategory)

            val hasUpdate = installed != null &&
                !latestVersion.isNullOrBlank() &&
                PluginUpdateChecker.isNewerVersion(
                    latestVersion!!,
                    installed.versionName.trim().ifEmpty { "0.0.0" },
                )

            infoCategory.addPreference(
                Preference(ctx).apply {
                    setIcon(
                        if (installed != null) R.drawable.ic_baseline_check_circle_24
                        else R.drawable.ic_baseline_info_24,
                    )
                    setTitle(R.string.plugin_info_status)
                    summary = when {
                        installed == null -> getString(R.string.plugin_info_status_not_installed)
                        hasUpdate -> getString(
                            R.string.plugin_info_status_update,
                            installed.versionName.ifBlank { "1.0" },
                            latestVersion,
                        )
                        else -> getString(
                            R.string.plugin_info_status_installed,
                            installed.versionName.ifBlank { "1.0" },
                        )
                    }
                    isPersistent = false
                    if (installed == null || hasUpdate) {
                        setOnPreferenceClickListener {
                            val remote = PluginUpdateChecker.cachedRelease(protocolType)
                            val targetUrl = remote?.downloadUrl?.takeIf { it.isNotBlank() }
                                ?: downloadUrl
                                ?: PluginManager.PLUGIN_RELEASES_URL
                            val targetPkg = installed?.packageName?.ifBlank { null }
                                ?: remote?.packageName?.ifBlank { null }
                                ?: ""
                            val req = PluginDownloadManager.InstallRequest(
                                protocolType = protocolType,
                                displayName = displayName,
                                version = remote?.latestVersion?.ifBlank { null } ?: latestVersion.orEmpty(),
                                downloadUrl = targetUrl,
                                expectedPackageName = targetPkg,
                                expectedSize = remote?.size ?: 0L,
                                expectedSha256 = remote?.sha256.orEmpty(),
                            )
                            val host = activity as? PluginProtocolDefaultsActivity
                            if (host != null) {
                                host.triggerPluginInstall(req)
                            } else {
                                openUrl(targetUrl)
                            }
                            true
                        }
                    }
                },
            )

            val engineLabel = spec?.engineName ?: installed?.label ?: displayName
            val categoryLabel = catalog?.category?.ifEmpty { null } ?: getString(R.string.plugins_custom_category)
            infoCategory.addPreference(
                Preference(ctx).apply {
                    setIcon(R.drawable.ic_baseline_extension_24)
                    setTitle(R.string.plugin_info_engine)
                    summary = getString(R.string.plugin_info_engine_format, engineLabel, categoryLabel)
                    isPersistent = false
                    isSelectable = false
                },
            )

            if (installed != null) {
                infoCategory.addPreference(
                    Preference(ctx).apply {
                        setIcon(R.drawable.ic_baseline_layers_24)
                        setTitle(R.string.plugin_info_package)
                        summary = installed.packageName
                        isPersistent = false
                        isSelectable = false
                    },
                )

                val binary = PluginProcessGuard.binaryFileOrNull(installed)
                infoCategory.addPreference(
                    Preference(ctx).apply {
                        setIcon(
                            if (binary != null) R.drawable.ic_baseline_check_circle_24
                            else R.drawable.ic_baseline_info_24,
                        )
                        setTitle(R.string.plugin_info_binary)
                        summary = if (binary != null) {
                            getString(R.string.plugin_info_binary_ready_path, installed.binaryName, binary.parent ?: "")
                        } else {
                            getString(R.string.plugins_settings_binary_missing, installed.binaryName)
                        }
                        isPersistent = false
                        isSelectable = false
                    },
                )
            }

            val schemes = (installed?.schemes?.ifEmpty { null } ?: catalog?.schemes).orEmpty()
            if (schemes.isNotEmpty()) {
                infoCategory.addPreference(
                    Preference(ctx).apply {
                        setIcon(R.drawable.ic_baseline_link_24)
                        setTitle(R.string.plugin_info_schemes)
                        summary = schemes.joinToString(", ") { "$it://" }
                        isPersistent = false
                        isSelectable = false
                    },
                )
            }

            if (installed != null) {
                infoCategory.addPreference(
                    Preference(ctx).apply {
                        setIcon(R.drawable.ic_baseline_info_24)
                        setTitle(R.string.plugins_action_app_info)
                        summary = installed.packageName
                        isPersistent = false
                        setOnPreferenceClickListener {
                            openAppInfo(installed.packageName)
                            true
                        }
                    },
                )

                val pluginSettingsActivity = installed.settingsActivity
                if (!pluginSettingsActivity.isNullOrBlank()) {
                    infoCategory.addPreference(
                        Preference(ctx).apply {
                            setIcon(R.drawable.ic_action_settings)
                            setTitle(R.string.plugins_settings_open_plugin_app)
                            summary = pluginSettingsActivity
                            isPersistent = false
                            setOnPreferenceClickListener {
                                val intent = Intent(PluginManager.ACTION_V4WAR_PLUGIN_SETTINGS)
                                    .setClassName(installed.packageName, pluginSettingsActivity)
                                runCatching { startActivity(intent) }.onFailure {
                                    openAppInfo(installed.packageName)
                                }
                                true
                            }
                        },
                    )
                }
            }

            // ----------------------------------------------------------------- 2. Protocol Default Settings
            val defaultsCategory = PreferenceCategory(ctx).apply {
                setTitle(R.string.plugin_defaults_category)
            }
            screen.addPreference(defaultsCategory)

            val extraStore = object : PreferenceDataStore() {
                private fun loadJson(): JsonObject =
                    JsonInput.parseObjectOrNull(PluginPreferences.defaultExtraConfig(protocolType)) ?: JsonObject()

                private fun saveJson(obj: JsonObject) {
                    PluginPreferences.setDefaultExtraConfig(
                        protocolType,
                        if (obj.isEmpty()) "" else obj.toCompact(),
                    )
                    needReload()
                    Toast.makeText(ctx, getString(R.string.plugins_settings_saved, displayName), Toast.LENGTH_SHORT).show()
                }

                override fun getString(key: String, defValue: String?): String? {
                    val field = spec?.fields?.firstOrNull { it.key == key } ?: return defValue
                    val json = loadJson()
                    val v = PluginProtocolSchema.readString(json, field)
                    if (v.isNotEmpty()) return v
                    return when (field) {
                        is PluginFieldSpec.ChoiceField -> field.defaultValue
                        is PluginFieldSpec.TextField -> field.defaultValue
                        is PluginFieldSpec.SwitchField -> defValue
                    }
                }

                override fun putString(key: String, value: String?) {
                    val field = spec?.fields?.firstOrNull { it.key == key } ?: return
                    val obj = loadJson()
                    PluginProtocolSchema.writeValue(obj, field, value)
                    saveJson(obj)
                }

                override fun getBoolean(key: String, defValue: Boolean): Boolean {
                    val field = spec?.fields?.firstOrNull { it.key == key } as? PluginFieldSpec.SwitchField ?: return defValue
                    val json = loadJson()
                    return PluginProtocolSchema.readBool(json, field)
                }

                override fun putBoolean(key: String, value: Boolean) {
                    val field = spec?.fields?.firstOrNull { it.key == key } as? PluginFieldSpec.SwitchField ?: return
                    val obj = loadJson()
                    PluginProtocolSchema.writeValue(obj, field, value)
                    saveJson(obj)
                }
            }

            if (spec != null) {
                for (field in spec.fields) {
                    when (field) {
                        is PluginFieldSpec.ChoiceField -> {
                            defaultsCategory.addPreference(
                                SimpleMenuPreference(ctx).apply {
                                    key = field.key
                                    setIcon(field.iconRes)
                                    setTitle(field.titleRes)
                                    preferenceDataStore = extraStore
                                    entries = field.options.map { it.second }.toTypedArray()
                                    entryValues = field.options.map { it.first }.toTypedArray()
                                    setDefaultValue(field.defaultValue)
                                    summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> { pref ->
                                        val currentVal = pref.value ?: field.defaultValue
                                        field.options.firstOrNull { it.first.equals(currentVal, true) }?.second
                                            ?: currentVal
                                    }
                                },
                            )
                        }
                        is PluginFieldSpec.TextField -> {
                            defaultsCategory.addPreference(
                                EditTextPreference(ctx).apply {
                                    key = field.key
                                    setIcon(field.iconRes)
                                    setTitle(field.titleRes)
                                    setDialogTitle(field.titleRes)
                                    preferenceDataStore = extraStore
                                    setOnBindEditTextListener(
                                        when {
                                            field.isNumber -> EditTextPreferenceModifiers.Number
                                            field.multiline -> EditTextPreference.OnBindEditTextListener { editText ->
                                                editText.isSingleLine = false
                                                editText.minLines = 3
                                                editText.gravity = android.view.Gravity.TOP or android.view.Gravity.START
                                            }
                                            else -> EditTextPreferenceModifiers.Hosts
                                        },
                                    )
                                    summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                                        val v = pref.text?.trim().orEmpty()
                                        when {
                                            v.isNotEmpty() -> v
                                            field.defaultValue.isNotEmpty() ->
                                                getString(R.string.plugin_profile_default_value, field.defaultValue)
                                            else -> getString(R.string.plugin_profile_not_set)
                                        }
                                    }
                                },
                            )
                        }
                        is PluginFieldSpec.SwitchField -> {
                            defaultsCategory.addPreference(
                                SwitchPreference(ctx).apply {
                                    key = field.key
                                    setIcon(field.iconRes)
                                    setTitle(field.titleRes)
                                    setWidgetLayoutResource(R.layout.preference_widget_expressive_switch)
                                    preferenceDataStore = extraStore
                                    setDefaultValue(field.defaultValue)
                                },
                            )
                        }
                    }
                }
            } else {
                defaultsCategory.addPreference(
                    EditTextPreference(ctx).apply {
                        key = "raw_default_extra_json"
                        setIcon(R.drawable.ic_baseline_code_24)
                        setTitle(R.string.plugin_defaults_raw_json_title)
                        setDialogTitle(R.string.plugin_defaults_raw_json_title)
                        isPersistent = false
                        text = PluginPreferences.defaultExtraConfig(protocolType)
                        setOnBindEditTextListener { editText ->
                            editText.isSingleLine = false
                            editText.minLines = 3
                            editText.gravity = android.view.Gravity.TOP or android.view.Gravity.START
                        }
                        summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                            pref.text?.trim()?.ifEmpty { null }
                                ?: getString(R.string.plugin_info_custom_defaults_sum)
                        }
                        setOnPreferenceChangeListener { pref, newValue ->
                            val raw = newValue?.toString()?.trim().orEmpty()
                            if (raw.isNotEmpty() && JsonInput.parseObjectOrNull(raw) == null) {
                                Toast.makeText(ctx, R.string.plugins_settings_invalid_json, Toast.LENGTH_SHORT).show()
                                return@setOnPreferenceChangeListener false
                            }
                            PluginPreferences.setDefaultExtraConfig(protocolType, raw)
                            (pref as? EditTextPreference)?.text = raw
                            needReload()
                            false
                        }
                    },
                )
            }

            // ----------------------------------------------------------------- 3. Runtime & Reset
            val runtimeCategory = PreferenceCategory(ctx).apply {
                setTitle(R.string.plugin_runtime_category)
            }
            screen.addPreference(runtimeCategory)

            runtimeCategory.addPreference(
                EditTextPreference(ctx).apply {
                    key = "default_local_port"
                    setIcon(R.drawable.ic_baseline_compare_arrows_24)
                    setTitle(R.string.plugins_settings_port_hint)
                    setDialogTitle(R.string.plugins_settings_port_hint)
                    isPersistent = false
                    val port = PluginPreferences.defaultLocalPort(protocolType)
                    text = if (port > 0) port.toString() else ""
                    setOnBindEditTextListener(EditTextPreferenceModifiers.Port)
                    summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                        val p = pref.text?.trim()?.toIntOrNull() ?: 0
                        if (p in 1..65535) p.toString() else getString(R.string.plugin_local_port_auto)
                    }
                    setOnPreferenceChangeListener { pref, newValue ->
                        val raw = newValue?.toString()?.trim().orEmpty()
                        val parsed = if (raw.isEmpty()) 0 else raw.toIntOrNull()
                        if (parsed == null || (parsed != 0 && parsed !in 1..65535)) {
                            Toast.makeText(ctx, R.string.plugins_settings_invalid_port, Toast.LENGTH_SHORT).show()
                            return@setOnPreferenceChangeListener false
                        }
                        PluginPreferences.setDefaultLocalPort(protocolType, parsed)
                        (pref as? EditTextPreference)?.text = if (parsed > 0) parsed.toString() else ""
                        needReload()
                        false
                    }
                },
            )

            runtimeCategory.addPreference(
                EditTextPreference(ctx).apply {
                    key = "startup_timeout_ms"
                    setIcon(R.drawable.ic_baseline_timelapse_24)
                    setTitle(R.string.plugins_settings_timeout_hint)
                    setDialogTitle(R.string.plugins_settings_timeout_hint)
                    isPersistent = false
                    text = PluginPreferences.startupTimeoutMs(protocolType).toString()
                    setOnBindEditTextListener(EditTextPreferenceModifiers.Number)
                    summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                        val ms = pref.text?.trim()?.toLongOrNull()
                            ?: PluginPreferences.DEFAULT_STARTUP_TIMEOUT_MS
                        "$ms ms"
                    }
                    setOnPreferenceChangeListener { pref, newValue ->
                        val raw = newValue?.toString()?.trim().orEmpty()
                        val parsed = raw.toLongOrNull()
                        if (parsed == null ||
                            parsed !in PluginPreferences.MIN_STARTUP_TIMEOUT_MS..PluginPreferences.MAX_STARTUP_TIMEOUT_MS
                        ) {
                            Toast.makeText(ctx, R.string.plugin_defaults_timeout_invalid, Toast.LENGTH_SHORT).show()
                            return@setOnPreferenceChangeListener false
                        }
                        PluginPreferences.setStartupTimeoutMs(protocolType, parsed)
                        (pref as? EditTextPreference)?.text =
                            PluginPreferences.startupTimeoutMs(protocolType).toString()
                        needReload()
                        false
                    }
                },
            )

            runtimeCategory.addPreference(
                Preference(ctx).apply {
                    key = "reset_plugin_defaults"
                    setIcon(R.drawable.ic_notification_reset)
                    setTitle(R.string.plugin_defaults_reset_title)
                    summary = getString(R.string.plugin_defaults_reset_sum, displayName)
                    isPersistent = false
                    setOnPreferenceClickListener {
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.plugin_defaults_reset_title)
                            .setMessage(getString(R.string.plugin_defaults_reset_confirm, displayName))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.confirm_restore) { _, _ ->
                                PluginPreferences.resetProtocol(protocolType)
                                needReload()
                                buildScreen()
                                view?.let { applyExpressiveSettingsStyle() }
                                Toast.makeText(
                                    ctx,
                                    getString(R.string.plugin_defaults_reset_done, displayName),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            .showExpressive()
                        true
                    }
                },
            )
        }

        private fun openAppInfo(packageName: String) {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
            runCatching { startActivity(intent) }
        }

        private fun openUrl(url: String) {
            if (!PluginUpdateChecker.isSafeHttpsUrl(url)) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.plugins_open_link_failed, url),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            runCatching { startActivity(intent) }.onFailure {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.plugins_open_link_failed, url),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}
