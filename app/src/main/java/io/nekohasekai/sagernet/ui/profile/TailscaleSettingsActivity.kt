package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.types.Tailscale

/** Pure-Go Tailscale endpoint profile editor. */
class TailscaleSettingsActivity : BindingSettingsActivity<Tailscale>() {

    override fun createEntity() = Tailscale()
    override val preferencesResource = R.xml.tailscale_preferences

    init {
        pbm.text("name")
        pbm.text("auth_key")
        pbm.text("hostname")
        pbm.text("control_url")
        pbm.text("state_directory")
        pbm.bool("ephemeral")
        pbm.bool("accept_routes")
        pbm.text("exit_node")
        pbm.bool("exit_node_allow_lan_access")
        pbm.bool("advertise_exit_node")
        pbm.int("listen_port")
        pbm.text("udp_timeout")
        pbm.bool("disable_taildrop")
    }

    override fun Tailscale.writeUnboundToCache() {
        DataStore.profileCacheStore.putString("advertise_routes", advertise_routes.joinToString("\n"))
        DataStore.profileCacheStore.putString("advertise_tags", advertise_tags.joinToString("\n"))
    }

    override fun Tailscale.readUnboundFromCache() {
        advertise_routes = (DataStore.profileCacheStore.getString("advertise_routes") ?: "")
            .lines().map { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }
        advertise_tags = (DataStore.profileCacheStore.getString("advertise_tags") ?: "")
            .lines().map { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        passwordSummary("auth_key")
        numberInput("listen_port")
        multilineInput("advertise_routes", "advertise_tags")
    }
}
