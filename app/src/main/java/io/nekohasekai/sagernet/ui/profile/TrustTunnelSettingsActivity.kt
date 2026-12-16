package io.nekohasekai.sagernet.ui.profile

import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.types.TrustTunnel
import io.nekohasekai.sagernet.outbound.types.trustTunnelCongestionControls
import io.nekohasekai.sagernet.ui.json.ProfileJson

class TrustTunnelSettingsActivity : BindingSettingsActivity<TrustTunnel>() {

    override fun createEntity() = TrustTunnel()
    override val preferencesResource = R.xml.trusttunnel_preferences

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("username")
        pbm.text("password")
        pbm.text("network")
        pbm.bool("quic")
        pbm.text("congestion_control")
        pbm.bool("health_check")
        pbm.text("idle_timeout")
        TlsBlock.bind(pbm)
    }

    override fun TrustTunnel.init() {
        pbm.writeToCacheAll(this)
        DataStore.profileCacheStore.putString(KEY_RAW_JSON, ProfileJson.text(this))
        val congestion = congestion_control.trim().replace(' ', '_')
        DataStore.profileCacheStore.putString(
            "congestion_control",
            trustTunnelCongestionControls.firstOrNull { it.isNotEmpty() && it.equals(congestion, ignoreCase = true) } ?: "bbr",
        )
    }

    override fun issueKey(field: String): String? = when (field) {
        "username" -> if (DataStore.profileCacheStore.getString("username").isNullOrBlank()) null else "password"
        else -> null
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        passwordSummary("password")
        TlsBlock.setup(this, mustTls = true)
        onSwitch("quic") { quic ->
            setVisible(quic, "congestion_control")
            for (key in arrayOf("tls.utls.fingerPrint", "tls.cipher_suites")) {
                findPreference<Preference>(key)?.isEnabled = !quic
            }
        }
    }
}
