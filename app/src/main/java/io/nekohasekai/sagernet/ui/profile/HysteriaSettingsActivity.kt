package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.types.Hysteria
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Validation

class HysteriaSettingsActivity : BindingSettingsActivity<Hysteria>() {

    override fun createEntity() = Hysteria()
    override val preferencesResource = R.xml.hysteria_preferences

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("server_ports")
        pbm.text("hop_interval")
        pbm.text("auth_type")
        pbm.text("auth")
        pbm.text("obfs")
        pbm.int("up_mbps")
        pbm.int("down_mbps")
        TlsBlock.bind(pbm)
        QuicBlock.bind(pbm)
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("up_mbps", "down_mbps")
        multilineInput("server_ports")
        passwordSummary("auth", "obfs")
        onMenu("auth_type") { setVisible(it.isNotEmpty(), "auth") }
        TlsBlock.setup(this, mustTls = true)
        QuicBlock.setup(this)
    }

    override fun ValidationForm.bindValidation() {
        bind("up_mbps", Validation.Rules.int(0, Int.MAX_VALUE.toLong()))
        bind("down_mbps", Validation.Rules.int(0, Int.MAX_VALUE.toLong()))
    }
}
