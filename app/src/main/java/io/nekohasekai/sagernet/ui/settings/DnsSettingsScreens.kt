package io.nekohasekai.sagernet.ui.settings

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DnsServerHistory
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.validation.Rule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen 3: AdBlock & DNS (AdBlock entry card, Remote/Direct DNS, DNS routing, FakeDNS).
 */
class DnsSettingsFragment : SettingsScreenFragment(R.xml.settings_dns) {

    override fun bind() {
        pref<Preference>(KEY_OPEN_ADBLOCK).setOnPreferenceClickListener {
            startActivity(
                Intent().setClassName(
                    requireContext(),
                    "io.nekohasekai.sagernet.ui.adblock.AdBlockActivity",
                )
            )
            true
        }

        val server: Rule = { DnsServers.dnsAddressListProblem(it) }
        gateText(SettingsRegistry.REMOTE_DNS.key, server, invalid = R.string.invalid_dns_address) { it.isNotEmpty() }
        gateText(SettingsRegistry.DIRECT_DNS.key, server, invalid = R.string.invalid_dns_address) { it.isNotEmpty() }
        pref<DnsServerPreference>(SettingsRegistry.REMOTE_DNS.key).suggestions = DnsServerHistory::remoteSuggestions
        pref<DnsServerPreference>(SettingsRegistry.DIRECT_DNS.key).suggestions = DnsServerHistory::directSuggestions
        acceptServers(SettingsRegistry.REMOTE_DNS.key, DnsServerHistory::rememberRemote)
        acceptServers(SettingsRegistry.DIRECT_DNS.key, DnsServerHistory::rememberDirect)

        reloadOn(
            SettingsRegistry.REMOTE_DNS_DISABLE_IPV6.key,
            SettingsRegistry.DIRECT_DNS_DISABLE_IPV6.key,
            SettingsRegistry.DNS_FINAL_OUT.key,
            SettingsRegistry.ENABLE_DNS_ROUTING.key,
            SettingsRegistry.FAKEIP_DISABLE_IPV6.key,
            SettingsRegistry.DNS_USE_HOSTS.key,
        )

        val fakeIpv6 = pref<SwitchPreference>(SettingsRegistry.FAKEIP_DISABLE_IPV6.key)
        val fakedns = pref<SwitchPreference>(SettingsRegistry.FAKEDNS.key)
        fakeIpv6.isEnabled = fakedns.isChecked
        fakedns.setOnPreferenceChangeListener { _, newValue ->
            fakeIpv6.isEnabled = newValue as Boolean
            needReload()
            true
        }
    }

    private fun acceptServers(key: String, remember: (String) -> Unit) {
        val preference = pref<EditTextPreference>(key)
        val check = preference.onPreferenceChangeListener
        preference.setOnPreferenceChangeListener { p, newValue ->
            val before = preference.text.orEmpty()
            val raw = newValue?.toString().orEmpty()
            val value = DnsServers.normalizeDnsAddressList(raw)
            if (check?.onPreferenceChange(p, value) == false) return@setOnPreferenceChangeListener false
            if (value != before) remember(value)
            if (value == raw) return@setOnPreferenceChangeListener true
            preference.text = value
            false
        }
    }

    override fun onResume() {
        super.onResume()
        showRouteOverride()
    }

    private fun showRouteOverride() {
        val note = findPreference<Preference>(KEY_ROUTE_OVERRIDE) ?: return
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) {
                val id = RouteManager.activeRouteId()
                if (RouteManager.customDns(id) == null) null else SagerDatabase.routeDao.getProfile(id)?.name
            }
            note.summary = name?.let { getString(R.string.dns_route_override_note, it) }
            note.isVisible = name != null
        }
    }

    private companion object {
        const val KEY_OPEN_ADBLOCK = "openAdBlock"
        const val KEY_ROUTE_OVERRIDE = "dnsRouteOverride"
    }
}
