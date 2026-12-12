package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Validation

class WireGuardSettingsActivity : BindingSettingsActivity<WireGuard>() {

    override fun createEntity() = WireGuard()
    override val preferencesResource = R.xml.wireguard_preferences

    private val amneziaKeys = arrayOf(
        "jc", "jmin", "jmax",
        "s1", "s2", "s3", "s4",
        "h1", "h2", "h3", "h4",
        "i1", "i2", "i3", "i4", "i5",
        "header_protection_key", "content_padding_addition",
        "rekey_after_time", "rekey_timeout", "reject_after_time",
        "keepalive_timeout", "max_handshake_attempts",
        "random_trailers", "disable_cookies",
    )

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("address")
        pbm.text("private_key")
        pbm.text("peer_public_key")
        pbm.text("pre_shared_key")
        pbm.int("mtu")
        pbm.text("reserved")
        pbm.text("persistent_keepalive_interval")
        pbm.int("workers")
        pbm.text("udp_timeout")
        pbm.bool("system")

        pbm.bool("enable_amnezia")
        pbm.int("jc")
        pbm.int("jmin")
        pbm.int("jmax")
        pbm.int("s1")
        pbm.int("s2")
        pbm.int("s3")
        pbm.int("s4")
        pbm.text("h1")
        pbm.text("h2")
        pbm.text("h3")
        pbm.text("h4")
        pbm.text("i1")
        pbm.text("i2")
        pbm.text("i3")
        pbm.text("i4")
        pbm.text("i5")
        pbm.text("header_protection_key")
        pbm.text("content_padding_addition")
        pbm.text("rekey_after_time")
        pbm.text("rekey_timeout")
        pbm.text("reject_after_time")
        pbm.text("keepalive_timeout")
        pbm.text("max_handshake_attempts")
        pbm.bool("random_trailers")
        pbm.bool("disable_cookies")
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("mtu", "workers", "jc", "jmin", "jmax", "s1", "s2", "s3", "s4")
        multilineInput("address")
        passwordSummary("private_key", "pre_shared_key", "header_protection_key")
        onSwitch("enable_amnezia") { enabled ->
            setVisible(enabled, *amneziaKeys)
        }
    }

    override fun ValidationForm.bindValidation() {
        bind("mtu", Validation.Rules.int(0, 65535))
        bind("workers", Validation.Rules.int(0, Int.MAX_VALUE.toLong()))
        bind("jc", Validation.Rules.int(0, 128))
        bind("jmin", Validation.Rules.int(0, 1280))
        bind("jmax", Validation.Rules.int(0, 1280))
    }
}
