package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.common.Pem
import io.nekohasekai.sagernet.outbound.types.IkeV2
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Validation

/** Native L3 IKEv2 / IPsec client endpoint profile editor. */
class IkeV2SettingsActivity : BindingSettingsActivity<IkeV2>() {

    override fun createEntity() = IkeV2()
    override val preferencesResource = R.xml.ikev2_preferences

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("transport")
        pbm.int("nat_traversal_port")
        pbm.bool("tcp_fallback")
        pbm.int("tcp_fallback_port")
        pbm.text("local_id")
        pbm.text("remote_id")
        pbm.text("username")
        pbm.text("password")
        pbm.text("pre_shared_key")
        pbm.text("post_quantum")
        pbm.int("mtu")
        pbm.text("dpd_interval")
        pbm.text("ike_lifetime")
        pbm.text("child_lifetime")
        pbm.text("udp_timeout")
        pbm.bool("on_demand")
    }

    override fun IkeV2.writeUnboundToCache() {
        DataStore.profileCacheStore.putString("certificate", certificate.joinToString("\n"))
        DataStore.profileCacheStore.putString("client_certificate", client_certificate.joinToString("\n"))
        DataStore.profileCacheStore.putString("client_key", client_key.joinToString("\n"))
        DataStore.profileCacheStore.putString("ike_proposals", ike_proposals.joinToString("\n"))
        DataStore.profileCacheStore.putString("esp_proposals", esp_proposals.joinToString("\n"))
    }

    override fun IkeV2.readUnboundFromCache() {
        certificate = lines("certificate")
        client_certificate = lines("client_certificate")
        client_key = lines("client_key")
        ike_proposals = lines("ike_proposals")
        esp_proposals = lines("esp_proposals")
    }

    private fun lines(key: String): MutableList<String> =
        (DataStore.profileCacheStore.getString(key) ?: "")
            .lines().map { it.trim() }.filterTo(ArrayList()) { it.isNotEmpty() }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("nat_traversal_port", "tcp_fallback_port", "mtu")
        passwordSummary("password", "pre_shared_key", "client_key")
        multilineInput("ike_proposals", "esp_proposals")
        pemInput(Pem.Kind.Certificate, "certificate", "client_certificate")
        pemInput(Pem.Kind.PrivateKey, "client_key")
    }

    override fun ValidationForm.bindValidation() {
        bind("nat_traversal_port", Validation.Rules.int(0, 65535))
        bind("tcp_fallback_port", Validation.Rules.int(0, 65535))
        bind("mtu", Validation.Rules.int(0, 65535))
        bind("dpd_interval", Validation.Rules.duration())
        bind("ike_lifetime", Validation.Rules.duration())
        bind("child_lifetime", Validation.Rules.duration())
        bind("udp_timeout", Validation.Rules.duration())
    }
}
