package io.nekohasekai.sagernet.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {
    private val xml = listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.isDirectory }

    private fun keys(screen: String): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(xml, "$screen.xml"))
        val nodes = doc.getElementsByTagName("*")
        return (0 until nodes.length).mapNotNull { nodes.item(it).attributes.getNamedItem("app:key")?.nodeValue }
    }

    @Test
    fun applicationAndConnectionPagesAreDirectlyAccessible() {
        assertEquals(
            listOf("settingsGeneral", "settingsAppearance", "settingsVpn", "settingsProxy", "settingsDns", "settingsRouting"),
            keys("global_preferences").take(6),
        )
    }

    @Test
    fun eachMovedPreferenceHasOneOwner() {
        val pages = listOf("general", "appearance", "vpn", "proxy", "routing").associateWith { keys("settings_$it") }
        val all = pages.values.flatten()
        assertEquals(all.size, all.distinct().size)
        fun owns(page: String, vararg keys: String) {
            assertTrue(page, pages.getValue(page).containsAll(keys.toList()))
        }
        owns(
            "general",
            "appLanguage",
            "notificationActions",
            "notificationPermission",
            "batteryOptimization",
            "backgroundRestrictions",
            "skip_delete_confirmation",
            "networkActionsScreen",
            "networkChangeResetConnections",
            "wakeResetConnections",
        )
        owns("appearance", "appTheme", "haptic_enabled", "dockStyle")
        owns("vpn", "vpn_mtu", "vpn_tun_stack", "serviceMode", "alwaysOnVpn", "proxyApps", "kill_switch")
        owns("proxy", "inbound_socks_port", "inboundAllowLan", "inbound_auth", "httpProxyBypass")
    }
}
