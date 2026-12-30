package io.nekohasekai.sagernet.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBadgeTest {
    @Test fun statusPreservesWarningsAndAvoidsDuplicatingTheLabel() {
        assertEquals(SettingBadge("Kısıtsız"), SettingBadge.status("Kısıtsız", "Kısıtsız"))
        assertEquals(SettingBadge("Engellendi", "Bildirim gizli."), SettingBadge.status("Engellendi", "Engellendi: bildirim gizli."))
        assertEquals(SettingBadge("Kapalı", "Sistem ayarları"), SettingBadge.status("Kapalı", "Kapalı. Sistem ayarları"))
        assertEquals(SettingBadge("Kilitli", "VPN required"), SettingBadge.status("Kilitli", "VPN required"))
    }

    @Test fun onlyExplanatoryParenthesesAreSeparated() {
        assertEquals(SettingBadge("Otomatik", "Eklentilerde gVisor"), SettingBadge.choice("vpn_tun_stack", "Otomatik (Eklentilerde gVisor)"))
        assertEquals(SettingBadge("MASQUE", "HTTP/2/3 · TCP"), SettingBadge.choice("warp_mode", "MASQUE (HTTP/2/3 · TCP)"))
        assertEquals(SettingBadge("Português (Brasil)"), SettingBadge.choice("appLanguage", "Português (Brasil)"))
    }

    @Test fun countsRetainTheirDescription() {
        assertEquals(SettingBadge("2 kurulu", "Yönet"), SettingBadge.count("2 kurulu · Yönet"))
        assertEquals(SettingBadge("2 kurulu"), SettingBadge.count("2 kurulu"))
    }

    @Test fun numericEditorsAreExplicitlySeparatedFromCredentialsAndEndpoints() {
        for (key in listOf("vpn_mtu", "core_dns_in_port", "dns_query_timeout", "speed_test_timeout_ms", "subAutoUpdateInterval")) {
            assertTrue(key, key in scalarSettingKeys)
        }
        for (key in listOf("inbound_pass", "core_box_api_secret", "warp_private_key", "remote_dns", "user_agent2", "vpn_tun_ipv4_cidr")) {
            assertFalse(key, key in scalarSettingKeys)
        }
    }
}
