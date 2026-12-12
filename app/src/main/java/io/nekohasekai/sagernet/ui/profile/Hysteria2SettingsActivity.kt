package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.types.Hysteria2
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Validation

class Hysteria2SettingsActivity : BindingSettingsActivity<Hysteria2>() {

    override fun createEntity() = Hysteria2()
    override val preferencesResource = R.xml.hysteria2_preferences

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("server_ports")
        pbm.text("hop_interval")
        pbm.text("hop_interval_max")
        pbm.text("password")
        pbm.text("obfs_type")
        pbm.text("obfs_password")
        pbm.int("min_packet_size")
        pbm.int("max_packet_size")
        pbm.int("up_mbps")
        pbm.int("down_mbps")
        pbm.text("bbr_profile")
        pbm.bool("disable_chrome_parrot")
        TlsBlock.bind(pbm)
        QuicBlock.bind(pbm)
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("up_mbps", "down_mbps", "min_packet_size", "max_packet_size")
        multilineInput("server_ports")
        passwordSummary("password", "obfs_password")
        onMenu("obfs_type") { type ->
            setVisible(type.isNotEmpty(), "obfs_password")
            setVisible(type == "gecko", "min_packet_size", "max_packet_size")
        }
        TlsBlock.setup(this, mustTls = true)
        QuicBlock.setup(this)
    }

    override fun ValidationForm.bindValidation() {
        bind("up_mbps", Validation.Rules.int(0, Int.MAX_VALUE.toLong()))
        bind("down_mbps", Validation.Rules.int(0, Int.MAX_VALUE.toLong()))
        bind("min_packet_size", Validation.Rules.int(0, 2048))
        bind("max_packet_size", Validation.Rules.int(0, 2048))
    }
}
