package io.nekohasekai.sagernet.ui.profiles

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.view.Menu
import android.view.MenuItem
import android.view.SubMenu
import androidx.core.view.MenuItemCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.ProtocolPlugin
import io.nekohasekai.sagernet.ui.HomeFragment
import io.nekohasekai.sagernet.ui.profile.PluginSettingsActivity
import com.google.android.material.color.MaterialColors

/**
 * Populates the "Manual settings" add-profile submenu dynamically so installed external protocol
 * plugins appear right alongside native protocols, while uninstalled plugins stay hidden.
 */
object ManualProfileMenu {

    private const val DYNAMIC_PLUGIN_ID_BASE = 0x70000

    fun populate(context: Context, manualSub: SubMenu): Map<Int, ProtocolPlugin> {
        val allOptions = HomeFragment.MANUAL_PROFILE_OPTIONS
        val splitIndex = allOptions.indexOfFirst { it.itemId == R.id.action_new_direct }
            .let { if (it >= 0) it else allOptions.size }

        var order = 0
        for (i in 0 until splitIndex) {
            val opt = allOptions[i]
            addIconItem(context, manualSub, opt.itemId, order++, context.getText(opt.titleRes), opt.iconRes)
        }

        val dynamicMap = LinkedHashMap<Int, ProtocolPlugin>()
        val installed = runCatching { PluginManager.listInstalledPlugins(context) }
            .getOrDefault(emptyList())
            .distinctBy { it.protocolType.lowercase() }
            .sortedBy { displayLabel(it).lowercase() }

        installed.forEachIndexed { idx, plugin ->
            val itemId = DYNAMIC_PLUGIN_ID_BASE + idx
            addIconItem(context, manualSub, itemId, order++, displayLabel(plugin), PluginManager.iconResFor(plugin.protocolType))
            dynamicMap[itemId] = plugin
        }

        for (i in splitIndex until allOptions.size) {
            val opt = allOptions[i]
            addIconItem(context, manualSub, opt.itemId, order++, context.getText(opt.titleRes), opt.iconRes)
        }
        return dynamicMap
    }

    fun launchForPlugin(context: Context, plugin: ProtocolPlugin) {
        val intent = Intent(context, PluginSettingsActivity::class.java).apply {
            putExtra(PluginSettingsActivity.EXTRA_PROTOCOL_TYPE, plugin.protocolType)
            putExtra(PluginSettingsActivity.EXTRA_PLUGIN_PACKAGE, plugin.packageName)
        }
        context.startActivity(intent)
    }

    private fun displayLabel(plugin: ProtocolPlugin): String =
        PluginManager.findCatalogEntry(plugin.protocolType)?.displayName
            ?: plugin.label.ifBlank { plugin.protocolType.uppercase() }

    private fun addIconItem(
        context: Context,
        menu: Menu,
        itemId: Int,
        order: Int,
        title: CharSequence,
        iconRes: Int,
    ): MenuItem {
        val item = menu.add(Menu.NONE, itemId, order, title).setIcon(iconRes)
        MenuItemCompat.setIconTintList(
            item,
            ColorStateList.valueOf(
                MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.WHITE),
            ),
        )
        return item
    }
}
