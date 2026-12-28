package io.nekohasekai.sagernet.ui.profile

import io.nekohasekai.sagernet.ui.showUserMessage
import android.content.Intent
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.plugin.MieruOptions
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.plugin.PluginFieldSpec
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginOutbound
import io.nekohasekai.sagernet.plugin.PluginPreferences
import io.nekohasekai.sagernet.plugin.PluginProtocolSchema
import io.nekohasekai.sagernet.plugin.ProtocolPlugin
import io.nekohasekai.sagernet.ui.PluginManagerActivity
import io.nekohasekai.sagernet.ui.PluginProtocolDefaultsActivity
import io.nekohasekai.sagernet.ui.settings.applyExpressiveSettingsStyle
import moe.matsuri.nb4a.ui.SimpleMenuPreference

/** Profile editor for external protocol plugins ([PluginOutbound], e.g. Juicity, Mieru, DNSTT, MasterDNS, SlipNet, NaiveProxy, Tor). */
class PluginSettingsActivity : BindingSettingsActivity<PluginOutbound>() {

    companion object {
        const val EXTRA_PROTOCOL_TYPE = "protocol_type"
        const val EXTRA_PLUGIN_PACKAGE = "plugin_package"
        private const val KEY_PROTO_EXTRA_PREFIX = "protoExtra_"
    }

    override fun createEntity(): PluginOutbound = PluginOutbound().apply {
        val editingId = intent?.getLongExtra(EXTRA_PROFILE_ID, 0L) ?: 0L
        if (editingId == 0L) {
            val requestedProto = intent?.getStringExtra(EXTRA_PROTOCOL_TYPE)?.trim().orEmpty()
            if (requestedProto.isNotEmpty()) {
                protocolType = requestedProto
                val requestedPkg = intent?.getStringExtra(EXTRA_PLUGIN_PACKAGE)?.trim().orEmpty()
                if (requestedPkg.isNotEmpty()) {
                    pluginPackage = requestedPkg
                }
            }
        }
    }

    override val preferencesResource = R.xml.plugin_preferences

    private var prefFragment: PreferenceFragmentCompat? = null
    private var protocolPref: SimpleMenuPreference? = null
    private var statusPref: Preference? = null
    private var defaultsShortcutPref: Preference? = null
    private var linkUriPref: EditTextPreference? = null
    private var serverPref: EditTextPreference? = null
    private var serverPortPref: EditTextPreference? = null
    private var protocolSettingsCategory: PreferenceCategory? = null
    private var localPortPref: EditTextPreference? = null
    private var packagePref: EditTextPreference? = null
    private var installedByProto: Map<String, ProtocolPlugin> = emptyMap()
    private var activeProtocolType: String = ""
    private val explicitSwitchKeys = HashSet<String>()

    init {
        pbm.text("name")
        pbm.text("protocolType")
        pbm.text("pluginPackage")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("linkUri")
        pbm.int("localPort")
        jsonObjectText("extraConfig", { extraConfig }, { extraConfig = it })
    }

    override fun PluginOutbound.writeUnboundToCache() {
        explicitSwitchKeys.clear()
        val spec = PluginProtocolSchema.specFor(protocolType) ?: return
        val globalJson = JsonInput.parseObjectOrNull(
            PluginPreferences.defaultExtraConfig(spec.protocolType),
        ) ?: JsonObject()
        for (field in spec.fields) {
            val cacheKey = KEY_PROTO_EXTRA_PREFIX + field.key
            when (field) {
                is PluginFieldSpec.ChoiceField,
                is PluginFieldSpec.TextField, -> {
                    DataStore.profileCacheStore.putString(
                        cacheKey,
                        PluginProtocolSchema.readString(extraConfig, field),
                    )
                }
                is PluginFieldSpec.SwitchField -> {
                    val hasOverride = extraConfig.contains(field.key)
                    if (hasOverride) explicitSwitchKeys.add(field.key)
                    val initial = if (hasOverride) {
                        PluginProtocolSchema.readBool(extraConfig, field)
                    } else {
                        PluginProtocolSchema.readBool(globalJson, field)
                    }
                    DataStore.profileCacheStore.putBoolean(cacheKey, initial)
                }
            }
        }
    }

    override fun PluginOutbound.readUnboundFromCache() {
        val spec = PluginProtocolSchema.specFor(protocolType) ?: return
        for (field in spec.fields) {
            val cacheKey = KEY_PROTO_EXTRA_PREFIX + field.key
            when (field) {
                is PluginFieldSpec.ChoiceField,
                is PluginFieldSpec.TextField, -> {
                    val raw = DataStore.profileCacheStore.getString(cacheKey).orEmpty()
                    PluginProtocolSchema.writeValue(extraConfig, field, raw)
                }
                is PluginFieldSpec.SwitchField -> {
                    if (field.key in explicitSwitchKeys) {
                        val checked = DataStore.profileCacheStore.getBoolean(cacheKey, field.defaultValue)
                        PluginProtocolSchema.writeValue(extraConfig, field, checked)
                    }
                }
            }
        }
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        prefFragment = this
        portInput("serverPort")
        numberInput("localPort")

        val installed = runCatching {
            PluginManager.listInstalledPlugins(this@PluginSettingsActivity)
        }.getOrDefault(emptyList())
        installedByProto = installed.associateBy { it.protocolType.lowercase() }

        val entriesList = ArrayList<CharSequence>()
        val valuesList = ArrayList<CharSequence>()
        val seen = HashSet<String>()

        for (catalog in PluginManager.SUPPORTED_CATALOG) {
            val key = catalog.protocolType.lowercase()
            if (!seen.add(key)) continue
            val label = if (catalog.category.isNotEmpty()) {
                "${catalog.displayName} · ${catalog.category}"
            } else {
                catalog.displayName
            }
            entriesList.add(label)
            valuesList.add(catalog.protocolType)
        }
        for (plugin in installed) {
            val key = plugin.protocolType.lowercase()
            if (!seen.add(key)) continue
            val label = plugin.label.ifBlank { plugin.protocolType.uppercase() }
            entriesList.add("$label · ${getString(R.string.plugins_custom_category)}")
            valuesList.add(plugin.protocolType)
        }

        var currentProto = DataStore.profileCacheStore.getString("protocolType")?.trim().orEmpty()
        if (currentProto.isNotEmpty() && seen.add(currentProto.lowercase())) {
            entriesList.add(currentProto)
            valuesList.add(currentProto)
        }

        protocolPref = findPreference<SimpleMenuPreference>("protocolType")?.apply {
            entries = entriesList.toTypedArray()
            entryValues = valuesList.toTypedArray()
            if (currentProto.isEmpty() && valuesList.isNotEmpty()) {
                currentProto = valuesList.first().toString()
                DataStore.profileCacheStore.putString("protocolType", currentProto)
            }
            value = currentProto
            setOnPreferenceChangeListener { _, newValue ->
                refreshPluginUi(newValue?.toString().orEmpty(), restyleIcons = true)
                true
            }
        }

        statusPref = findPreference<Preference>("pluginStatus")?.apply {
            setOnPreferenceClickListener {
                startActivity(Intent(this@PluginSettingsActivity, PluginManagerActivity::class.java))
                true
            }
        }

        defaultsShortcutPref = findPreference<Preference>("openPluginDefaults")?.apply {
            setOnPreferenceClickListener {
                val proto = currentSelectedProto()
                if (installedByProto.containsKey(PluginProtocolSchema.canonicalProtocolType(proto))) {
                    startActivity(PluginProtocolDefaultsActivity.intent(this@PluginSettingsActivity, proto))
                } else {
                    startActivity(Intent(this@PluginSettingsActivity, PluginManagerActivity::class.java))
                }
                true
            }
        }

        linkUriPref = findPreference<EditTextPreference>("linkUri")?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                val text = pref.text?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    text
                } else {
                    val proto = currentSelectedProto()
                    val scheme = PluginManager.findCatalogEntry(proto)?.schemes?.firstOrNull()
                        ?: proto.ifEmpty { "plugin" }
                    getString(R.string.plugin_link_uri_empty, scheme)
                }
            }
        }

        serverPref = findPreference<EditTextPreference>("server")?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                val text = pref.text?.trim().orEmpty()
                if (text.isNotEmpty()) text else getString(R.string.plugin_server_optional_hint)
            }
        }
        serverPortPref = findPreference("serverPort")
        protocolSettingsCategory = findPreference("pluginProtocolSettings")

        localPortPref = findPreference<EditTextPreference>("localPort")?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                val raw = pref.text?.trim().orEmpty()
                val port = raw.toIntOrNull() ?: 0
                if (port in 1..65535) raw else getString(R.string.plugin_local_port_auto)
            }
        }

        packagePref = findPreference<EditTextPreference>("pluginPackage")?.apply {
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                val text = pref.text?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    text
                } else {
                    val installedPlugin = installedByProto[PluginProtocolSchema.canonicalProtocolType(currentSelectedProto())]
                    if (installedPlugin != null) {
                        getString(R.string.plugin_package_auto_detected, installedPlugin.packageName)
                    } else {
                        getString(R.string.plugin_package_auto)
                    }
                }
            }
        }

        refreshPluginUi(currentProto, restyleIcons = false)
    }

    override fun onResume() {
        super.onResume()
        if (prefFragment != null) {
            installedByProto = runCatching {
                PluginManager.listInstalledPlugins(this)
            }.getOrDefault(emptyList()).associateBy { it.protocolType.lowercase() }
            refreshPluginUi(currentSelectedProto(), restyleIcons = true)
        }
    }

    private fun currentSelectedProto(): String =
        activeProtocolType.trim().ifEmpty { null }
            ?: protocolPref?.value?.trim()?.ifEmpty { null }
            ?: DataStore.profileCacheStore.getString("protocolType")?.trim().orEmpty()

    private fun refreshPluginUi(selectedProto: String, restyleIcons: Boolean) {
        activeProtocolType = selectedProto.trim()
        val canonical = PluginProtocolSchema.canonicalProtocolType(activeProtocolType)
        val plugin = installedByProto[canonical] ?: installedByProto[activeProtocolType.lowercase()]
        val spec = PluginProtocolSchema.specFor(activeProtocolType)

        statusPref?.apply {
            if (plugin != null) {
                setIcon(R.drawable.ic_baseline_check_circle_24)
                val label = plugin.label.ifBlank { plugin.packageName }
                val version = plugin.versionName.trim()
                summary = if (version.isNotEmpty()) {
                    getString(R.string.plugin_status_ready_summary, label, version)
                } else {
                    getString(R.string.plugin_status_ready_no_ver_summary, label)
                }
            } else {
                setIcon(R.drawable.ic_baseline_info_24)
                summary = getString(R.string.plugin_status_missing_summary)
            }
        }

        defaultsShortcutPref?.isVisible = plugin != null

        val hideEndpoint = spec?.usesDynamicEndpoint == true
        serverPref?.isVisible = !hideEndpoint
        serverPortPref?.isVisible = !hideEndpoint

        rebuildProtocolSettingsCategory(spec)

        // Trigger summary refresh for dynamic fields tied to selectedProto.
        linkUriPref?.let { it.summaryProvider = it.summaryProvider }
        packagePref?.let { it.summaryProvider = it.summaryProvider }

        if (restyleIcons) {
            prefFragment?.takeIf { it.view != null }?.applyExpressiveSettingsStyle()
        }
    }

    private fun rebuildProtocolSettingsCategory(spec: io.nekohasekai.sagernet.plugin.PluginProtocolSpec?) {
        val category = protocolSettingsCategory ?: return
        category.removeAll()
        if (spec == null || spec.fields.isEmpty()) {
            category.isVisible = false
            return
        }
        category.isVisible = true
        val ctx = category.context
        val globalJson = JsonInput.parseObjectOrNull(
            PluginPreferences.defaultExtraConfig(spec.protocolType),
        ) ?: JsonObject()

        for (field in spec.fields) {
            val cacheKey = KEY_PROTO_EXTRA_PREFIX + field.key
            when (field) {
                is PluginFieldSpec.ChoiceField -> {
                    val globalVal = PluginProtocolSchema.readString(globalJson, field).ifBlank { field.defaultValue }
                    val globalDisplay = field.options.firstOrNull { it.first.equals(globalVal, true) }?.second ?: globalVal
                    val entriesList = ArrayList<CharSequence>(field.options.size + 1).apply {
                        add(getString(R.string.plugin_profile_use_default, globalDisplay))
                        field.options.forEach { add(it.second) }
                    }
                    val valuesList = ArrayList<CharSequence>(field.options.size + 1).apply {
                        add("")
                        field.options.forEach { add(it.first) }
                    }
                    category.addPreference(
                        SimpleMenuPreference(ctx).apply {
                            key = cacheKey
                            setIcon(field.iconRes)
                            setTitle(field.titleRes)
                            entries = entriesList.toTypedArray()
                            entryValues = valuesList.toTypedArray()
                            setDefaultValue("")
                            summaryProvider = Preference.SummaryProvider<SimpleMenuPreference> { pref ->
                                val raw = pref.value.orEmpty()
                                if (raw.isBlank()) {
                                    getString(R.string.plugin_profile_use_default, globalDisplay)
                                } else {
                                    field.options.firstOrNull { it.first.equals(raw, true) }?.second ?: raw
                                }
                            }
                        },
                    )
                }

                is PluginFieldSpec.TextField -> {
                    val globalVal = PluginProtocolSchema.readString(globalJson, field)
                    category.addPreference(
                        EditTextPreference(ctx).apply {
                            key = cacheKey
                            setIcon(field.iconRes)
                            setTitle(field.titleRes)
                            setDialogTitle(field.titleRes)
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
                                val raw = pref.text?.trim().orEmpty()
                                when {
                                    raw.isNotEmpty() -> raw
                                    globalVal.isNotEmpty() -> getString(R.string.plugin_profile_global_value, globalVal)
                                    field.defaultValue.isNotEmpty() ->
                                        getString(R.string.plugin_profile_default_value, field.defaultValue)
                                    else -> getString(R.string.plugin_profile_not_set)
                                }
                            }
                        },
                    )
                    if (spec.protocolType == "mieru" && field.key == "traffic_pattern") {
                        val editor = category.findPreference<EditTextPreference>(cacheKey) ?: continue
                        for ((title, preset) in listOf(
                            R.string.mieru_fragment_first to MieruOptions.MIERU_FIRST_PACKET_FRAGMENT_PATTERN,
                            R.string.mieru_fixed_nonce to MieruOptions.MIERU_HTTP_NONCE_PATTERN,
                        )) {
                            category.addPreference(Preference(ctx).apply {
                                setTitle(title)
                                setOnPreferenceClickListener {
                                    val current = editor.text.orEmpty().ifBlank { globalVal }.ifBlank {
                                        MieruOptions.linkPattern(linkUriPref?.text.orEmpty())
                                    }
                                    val merged = MieruOptions.merge(current, preset)
                                    if (merged == null) {
                                        showUserMessage(ctx, R.string.mieru_invalid_pattern, android.widget.Toast.LENGTH_LONG)
                                    } else if (merged != editor.text) {
                                        editor.text = merged
                                        DataStore.dirty = true
                                    }
                                    true
                                }
                            })
                        }
                    }
                }

                is PluginFieldSpec.SwitchField -> {
                    val globalVal = PluginProtocolSchema.readBool(globalJson, field)
                    if (field.key !in explicitSwitchKeys) {
                        DataStore.profileCacheStore.putBoolean(cacheKey, globalVal)
                    }
                    category.addPreference(
                        SwitchPreference(ctx).apply {
                            key = cacheKey
                            setIcon(field.iconRes)
                            setTitle(field.titleRes)
                            setWidgetLayoutResource(R.layout.preference_widget_expressive_switch)
                            if (field.key in explicitSwitchKeys) {
                                setSummary(R.string.plugin_profile_switch_override_sum)
                            } else {
                                val defLabel = if (globalVal) {
                                    ctx.getString(R.string.plugin_state_enabled)
                                } else {
                                    ctx.getString(R.string.plugin_state_disabled)
                                }
                                summary = getString(R.string.plugin_profile_global_value, defLabel)
                            }
                            setOnPreferenceChangeListener { pref, _ ->
                                explicitSwitchKeys.add(field.key)
                                pref.setSummary(R.string.plugin_profile_switch_override_sum)
                                DataStore.dirty = true
                                true
                            }
                        },
                    )
                }
            }
        }
    }
}
