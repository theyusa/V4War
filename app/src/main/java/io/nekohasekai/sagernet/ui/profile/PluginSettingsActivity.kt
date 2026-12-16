package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginOutbound
import moe.matsuri.nb4a.ui.SimpleMenuPreference

/** Profile editor for external protocol plugins ([PluginOutbound], e.g. Juicity, Mieru, DNSTT, MasterDNS, SlipNet, NaiveProxy, Tor). */
class PluginSettingsActivity : BindingSettingsActivity<PluginOutbound>() {

    override fun createEntity() = PluginOutbound()
    override val preferencesResource = R.xml.plugin_preferences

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

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("localPort")

        val installed = runCatching {
            PluginManager.listInstalledPlugins(this@PluginSettingsActivity)
        }.getOrDefault(emptyList())
        val installedByProto = installed.associateBy { it.protocolType.lowercase() }

        val entriesList = ArrayList<CharSequence>()
        val valuesList = ArrayList<CharSequence>()
        val seen = HashSet<String>()

        for (catalog in PluginManager.SUPPORTED_CATALOG) {
            val key = catalog.protocolType.lowercase()
            if (!seen.add(key)) continue
            val isInstalled = installedByProto.containsKey(key)
            val status = if (isInstalled) getString(R.string.plugin_status_installed) else getString(R.string.plugin_status_not_installed)
            entriesList.add("${catalog.displayName} (${catalog.schemes.joinToString(", ")}) · $status")
            valuesList.add(catalog.protocolType)
        }
        for (plugin in installed) {
            val key = plugin.protocolType.lowercase()
            if (!seen.add(key)) continue
            entriesList.add("${plugin.label} (${plugin.protocolType}) · ${getString(R.string.plugin_status_installed)}")
            valuesList.add(plugin.protocolType)
        }

        val currentProto = DataStore.profileCacheStore.getString("protocolType")?.trim().orEmpty()
        if (currentProto.isNotEmpty() && seen.add(currentProto.lowercase())) {
            entriesList.add(currentProto)
            valuesList.add(currentProto)
        }

        findPreference<SimpleMenuPreference>("protocolType")?.let { menu ->
            menu.entries = entriesList.toTypedArray()
            menu.entryValues = valuesList.toTypedArray()
            if (currentProto.isEmpty() && valuesList.isNotEmpty()) {
                val defaultValue = valuesList.first().toString()
                DataStore.profileCacheStore.putString("protocolType", defaultValue)
                menu.value = defaultValue
            } else {
                menu.value = currentProto
            }
        }
    }
}
