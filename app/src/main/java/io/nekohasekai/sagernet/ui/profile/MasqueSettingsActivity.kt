package io.nekohasekai.sagernet.ui.profile

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.types.Masque
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.ui.WarpEndpointFinderActivity
import io.nekohasekai.sagernet.ui.warp.WarpClient
import io.nekohasekai.sagernet.ui.warp.WarpGenerate
import io.nekohasekai.sagernet.ui.warp.setFieldText
import io.nekohasekai.sagernet.validation.Validation
import moe.matsuri.nb4a.ui.SimpleMenuPreference

class MasqueSettingsActivity : BindingSettingsActivity<Masque>() {

    override fun createEntity() = Masque()
    override val preferencesResource = R.xml.masque_preferences

    private val pickEndpoint = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val ip = data.getStringExtra(WarpEndpointFinderActivity.EXTRA_RESULT_IP).orEmpty().trim()
        val port = data.getIntExtra(WarpEndpointFinderActivity.EXTRA_RESULT_PORT, 0)
        val screen = supportFragmentManager.findFragmentById(R.id.settings) as? PreferenceFragmentCompat ?: return@registerForActivityResult
        if (ip.isNotEmpty()) screen.setFieldText("server", ip)
        if (port > 0) screen.setFieldText("serverPort", port.toString())
    }

    init {
        pbm.text("name")
        pbm.text("server")
        pbm.int("serverPort")
        pbm.text("profile")
        pbm.text("vhttp")
        pbm.text("uri")
        pbm.text("private_key")
        pbm.text("public_key")
        pbm.text("ip")
        pbm.text("ipv6")
        pbm.int("mtu")
        pbm.text("idle_timeout")
        pbm.text("keep_alive_period")
        pbm.text("network_list")
        TlsBlock.bind(pbm)
    }

    override fun ValidationForm.bindValidation() {
        bind("mtu", Validation.Rules.int(0, 65535))
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("mtu")
        passwordSummary("private_key")
        TlsBlock.setup(this, mustTls = true)

        findPreference<Preference>("warpEndpointFinder")?.setOnPreferenceClickListener {
            val host = findPreference<EditTextPreference>("server")?.text.orEmpty().trim()
            val port = findPreference<EditTextPreference>("serverPort")?.text.orEmpty().trim()
            val current = if (host.isNotEmpty() && port.isNotEmpty()) "$host:$port" else host
            pickEndpoint.launch(
                Intent(this@MasqueSettingsActivity, WarpEndpointFinderActivity::class.java)
                    .putExtra(WarpEndpointFinderActivity.EXTRA_PICK_MODE, true)
                    .putExtra(WarpEndpointFinderActivity.EXTRA_SCAN_MODE, "masque")
                    .putExtra(WarpEndpointFinderActivity.EXTRA_CURRENT_ENDPOINT, current),
            )
            true
        }

        onMenu("profile") { value ->
            val isStandard = value.trim() == "standard"
            setVisible(isStandard, "uri")
            setVisible(!isStandard, "private_key", "public_key", "warpGenerate")
        }

        WarpGenerate.bindEditorRow(
            this@MasqueSettingsActivity,
            this,
            WarpClient.TUNNEL_MASQUE,
            R.string.warp_masque_profile_name,
        ) { identity ->
            identity.endpointHostPort()?.let { (host, port) ->
                setFieldText("server", host)
                setFieldText("serverPort", port)
            }
            findPreference<SimpleMenuPreference>("profile")?.value = "cloudflare"
            setFieldText("private_key", identity.privateKey)
            setFieldText("public_key", identity.peerPublicKey)
            if (identity.ipv4.isNotEmpty()) setFieldText("ip", identity.ipv4)
            if (identity.ipv6.isNotEmpty()) setFieldText("ipv6", identity.ipv6)
            setFieldText("mtu", "1280")
            findPreference<EditTextPreference>("tls.server_name")?.let { sni ->
                if (sni.text.isNullOrBlank()) sni.text = Masque.DEFAULT_CLOUDFLARE_SNI
            }
        }
    }
}
