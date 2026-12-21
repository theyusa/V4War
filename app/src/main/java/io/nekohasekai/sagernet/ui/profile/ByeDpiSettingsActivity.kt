package io.nekohasekai.sagernet.ui.profile

import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Validation

/** Native ByeDPI DPI-desynchronization profile editor with sing-box connection/dial options. */
class ByeDpiSettingsActivity : BindingSettingsActivity<ByeDpi>() {
    private val tools = io.nekohasekai.sagernet.byedpi.StrategyTools(this)

    override fun createEntity() = ByeDpi()
    override val preferencesResource = R.xml.byedpi_preferences

    init {
        pbm.text("name")
        pbm.text("args")
        DialBlock.bind(pbm)
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        multilineInput("args")
        tools.attach(this)
    }

    internal fun validatedDraft(): ByeDpi? =
        if (form?.validateAll() == true) validationOutbound() else null

    override fun ValidationForm.bindValidation() {
        bind("args", ByeDpi::validateArgsSyntax)
        bind("dial.connect_timeout", Validation.Rules.duration())
        bind("dial.tcp_keep_alive", Validation.Rules.duration())
        bind("dial.tcp_keep_alive_interval", Validation.Rules.duration())
    }
}
