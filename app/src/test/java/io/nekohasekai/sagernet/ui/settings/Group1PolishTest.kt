package io.nekohasekai.sagernet.ui.settings

import io.nekohasekai.sagernet.outbound.BuildContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Group1PolishTest {

    @Test
    fun settingsSearchNormalizesTurkishAndRanksTitleFirst() {
        val entries = listOf(
            SettingsSearchEntry(
                key = "inbound_auth",
                title = "Yetkilendirmeyi etkinleştir",
                summary = "İstemciler kullanıcı adı ve parolayı göndermelidir",
                screenClass = GeneralSettingsFragment::class.java.name,
                screenTitle = "Genel ve Bağlantı",
                categoryTitle = "Karışık gelen (SOCKS + HTTP)",
            ),
            SettingsSearchEntry(
                key = "inbound_pass",
                title = "Parola",
                summary = "",
                screenClass = GeneralSettingsFragment::class.java.name,
                screenTitle = "Genel ve Bağlantı",
                categoryTitle = "Karışık gelen (SOCKS + HTTP)",
            ),
            SettingsSearchEntry(
                key = "mtu",
                title = "MTU",
                summary = "TUN arayüzü paket boyutu",
                screenClass = GeneralSettingsFragment::class.java.name,
                screenTitle = "Genel ve Bağlantı",
                categoryTitle = "VPN",
            ),
        )

        val parolaHits = SettingsSearchIndex.search(entries, "parola")
        assertEquals(2, parolaHits.size)
        assertEquals("inbound_pass", parolaHits[0].key)
        assertEquals("inbound_auth", parolaHits[1].key)

        // Turkish dotted/dotless I and cedilla folding
        val foldedHits = SettingsSearchIndex.search(entries, "karisik istemci")
        assertEquals(1, foldedHits.size)
        assertEquals("inbound_auth", foldedHits[0].key)

        val upperTurkish = SettingsSearchIndex.search(entries, "YETKİLENDİRME")
        assertTrue(upperTurkish.any { it.key == "inbound_auth" })
    }

    @Test
    fun urlTestConfigDowngradesIpv4OnlyToPreferIpv4ForIpv6OnlyServers() {
        val normalDirectDisabled = BuildContext(
            buildingTestConfig = false,
            directDnsDisableIpv6 = true,
            defaultDomainStrategy = "",
        )
        assertEquals("ipv4_only", normalDirectDisabled.directDomainStrategy())

        val testDirectDisabled = normalDirectDisabled.copy(buildingTestConfig = true)
        assertEquals("prefer_ipv4", testDirectDisabled.directDomainStrategy())

        val normalExplicitIpv4Only = BuildContext(
            buildingTestConfig = false,
            defaultDomainStrategy = "ipv4_only",
        )
        assertEquals("ipv4_only", normalExplicitIpv4Only.directDomainStrategy())

        val testExplicitIpv4Only = normalExplicitIpv4Only.copy(buildingTestConfig = true)
        assertEquals("prefer_ipv4", testExplicitIpv4Only.directDomainStrategy())
    }
}
