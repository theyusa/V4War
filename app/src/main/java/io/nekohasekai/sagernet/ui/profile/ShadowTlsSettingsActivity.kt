package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.types.ShadowTls

class ShadowTlsSettingsActivity : BindingSettingsActivity<ShadowTls>() {

    override fun createEntity() = ShadowTls()
    override val preferencesResource = R.xml.shadowtls_preferences

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("password")
        TlsBlock.bind(pbm)
    }

    override fun ShadowTls.writeUnboundToCache() {
        DataStore.profileCacheStore.putString("version", version.coerceIn(1, 3).toString())
    }

    override fun ShadowTls.readUnboundFromCache() {
        version = DataStore.profileCacheStore.getString("version")?.trim()?.toIntOrNull()?.coerceIn(1, 3) ?: 3
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        passwordSummary("password")
        onMenu("version") { setVisible(it != "1", "password") }
        TlsBlock.setup(this, mustTls = true)
    }
}
