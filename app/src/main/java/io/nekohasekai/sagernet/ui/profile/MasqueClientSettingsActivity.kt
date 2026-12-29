package io.nekohasekai.sagernet.ui.profile

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.types.MASQUE_CLIENT_DEFAULT_MTU
import io.nekohasekai.sagernet.outbound.types.MASQUE_CLIENT_DEFAULT_PATH
import io.nekohasekai.sagernet.outbound.types.MASQUE_CLIENT_DEFAULT_PROTOCOL
import io.nekohasekai.sagernet.outbound.types.Masque
import io.nekohasekai.sagernet.outbound.types.MasqueClient
import io.nekohasekai.sagernet.outbound.types.MasqueClientChecks
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.ui.WarpEndpointFinderActivity
import io.nekohasekai.sagernet.ui.warp.WarpClient
import io.nekohasekai.sagernet.ui.warp.WarpGenerate
import io.nekohasekai.sagernet.ui.warp.setFieldText

/** MASQUE IP endpoint (sing-box masque-client): sign-in, path and HTTP version up front, the rest under Advanced. */
class MasqueClientSettingsActivity : BindingSettingsActivity<MasqueClient>() {

    override fun createEntity() = MasqueClient()
    override val preferencesResource = R.xml.masque_client_preferences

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
        pbm.text("private_key")
        pbm.text("public_key")
        pbm.text("network_list")
        pbm.text("tunnel_idle_timeout")
        pbm.text("handshake_detour")
        pbm.text("username")
        pbm.text("password")
        pbm.text("path")
        pbm.int("version")
        pbm.bool("disable_version_fallback")
        pbm.text("http2_connect_mode")
        pbm.tri("capsule_include_context_id", "capsule_context_unspecified")
        pbm.text("protocol")
        pbm.text("address")
        pbm.int("mtu")
        pbm.text("headers")
        TlsBlock.bind(pbm)
        QuicBlock.bind(pbm)
        DialBlock.bindQuicOpener(pbm)
    }

    // Preserve explicit CONNECT mode; zero MTU uses the profile default.
    override fun MasqueClient.writeUnboundToCache() {
        val store = DataStore.profileCacheStore
        if (capsule_context_unspecified) store.putString("capsule_include_context_id", "0")
        if (store.getString("mtu") == "0") store.putString("mtu", "")
    }

    override fun MasqueClient.readUnboundFromCache() {
        profile = profile.trim()
        network_list = ArrayList(network_list.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
        protocol = protocol.trim()
        // Comma-separated addresses are accepted too, and bare ones are saved with /32 or /128.
        address = MasqueClient.hostPrefixed(address.flatMap { it.replace(" ", "").split(',') })
    }

    override fun ValidationForm.bindValidation() {
        bind("mtu", MasqueClientChecks::mtu)
    }

    override fun PreferenceFragmentCompat.onPreferencesCreated() {
        portInput("serverPort")
        numberInput("mtu")
        passwordSummary("password")
        passwordSummary("private_key")
        multilineInput("network_list")
        multilineInput("address", "headers")
        presetTextSummary("path", "", MASQUE_CLIENT_DEFAULT_PATH)
        // Profile-specific summaries are updated by the profile menu below.

        findPreference<EditTextPreference>("address")?.summaryProvider = Preference.SummaryProvider<EditTextPreference> {
            it.text.orEmpty().trim().ifEmpty { it.context.getString(if (findPreference<androidx.preference.ListPreference>("profile")?.value == "cloudflare") R.string.validation_masque_address_required else R.string.masque_client_address_auto) }
        }
        TlsBlock.setup(this, mustTls = true)
        QuicBlock.setup(this)

        findPreference<Preference>("warpEndpointFinder")?.setOnPreferenceClickListener {
            val host = findPreference<EditTextPreference>("server")?.text.orEmpty().trim()
            val port = findPreference<EditTextPreference>("serverPort")?.text.orEmpty().trim()
            val current = if (host.isNotEmpty() && port.isNotEmpty()) "$host:$port" else host
            pickEndpoint.launch(
                Intent(this@MasqueClientSettingsActivity, WarpEndpointFinderActivity::class.java)
                    .putExtra(WarpEndpointFinderActivity.EXTRA_PICK_MODE, true)
                    .putExtra(WarpEndpointFinderActivity.EXTRA_SCAN_MODE, "masque")
                    .putExtra(WarpEndpointFinderActivity.EXTRA_CURRENT_ENDPOINT, current),
            )
            true
        }

        var selectedProfile = findPreference<androidx.preference.ListPreference>("profile")?.value.orEmpty()
        var selectedVersion = findPreference<androidx.preference.ListPreference>("version")?.value ?: "0"
        var fixedVersion = findPreference<androidx.preference.TwoStatePreference>("disable_version_fallback")?.isChecked == true
        fun updateTransportRows() {
            val h3 = selectedVersion == "0" || selectedVersion == "3"
            val detour = findPreference<EditTextPreference>("handshake_detour")
            val hasDetour = !detour?.text.isNullOrBlank()
            val canH2 = selectedProfile != "standard" && (selectedVersion == "2" || (h3 && (!fixedVersion || hasDetour)))
            setVisible(selectedProfile == "cloudflare", "warpGenerate")
            setVisible(canH2, "http2_connect_mode")
            setVisible((selectedProfile == "cloudflare" && h3) || hasDetour, "handshake_detour")
            setVisible(!h3, "tls.utls.fingerPrint")
            findPreference<Preference>("quicCategory")?.isVisible = selectedVersion != "1"
            setVisible(h3, "quic.initial_packet_size", "quic.disable_path_mtu_discovery", "dial.quic_opener")
        }
        val versionMenu = findPreference<androidx.preference.ListPreference>("version")
        if (versionMenu != null) {
            val allEntries = versionMenu.entries.copyOf()
            val allValues = versionMenu.entryValues.copyOf()
            onMenu("profile") { profile ->
                selectedProfile = profile
                for (key in arrayOf("private_key", "public_key", "handshake_detour")) {
                    findPreference<EditTextPreference>(key)?.let {
                        it.isVisible = profile == "cloudflare" ||
                            (profile == "standard" && key != "handshake_detour") ||
                            !it.text.isNullOrEmpty()
                    }
                }
                findPreference<Preference>("disable_version_fallback")?.isVisible = profile != "standard"
                presetTextSummary("protocol", "", if (profile == "cloudflare") "cf-connect-ip" else MASQUE_CLIENT_DEFAULT_PROTOCOL)
                presetTextSummary("mtu", "", if (profile == "cloudflare") "1300" else MASQUE_CLIENT_DEFAULT_MTU.toString())
                val allowed = when (profile) {
                    "cloudflare" -> setOf("0", "2", "3")
                    "standard" -> setOf("0", "3")
                    else -> setOf("0", "1", "2", "3")
                }
                val indices = allValues.indices.filter { allValues[it].toString() in allowed }
                versionMenu.entries = indices.map { allEntries[it] }.toTypedArray()
                versionMenu.entryValues = indices.map { allValues[it] }.toTypedArray()
                if (versionMenu.value !in allowed) {
                    versionMenu.value = "0"
                    versionMenu.callChangeListener("0")
                }
                selectedVersion = versionMenu.value ?: "0"
                updateTransportRows()
            }
        }

        onMenu("version") { version ->
            selectedVersion = version
            updateTransportRows()
        }
        onSwitch("disable_version_fallback") { fixed ->
            fixedVersion = fixed
            updateTransportRows()
        }
        WarpGenerate.bindEditorRow(
            this@MasqueClientSettingsActivity,
            this,
            WarpClient.TUNNEL_MASQUE,
            R.string.warp_masque_profile_name,
        ) { identity ->
            identity.endpointHostPort()?.let { (host, port) ->
                setFieldText("server", host)
                setFieldText("serverPort", port)
            }
            findPreference<androidx.preference.ListPreference>("profile")?.let {
                it.value = "cloudflare"
                it.callChangeListener("cloudflare")
            }
            setFieldText("private_key", identity.privateKey)
            setFieldText("public_key", identity.peerPublicKey)
            setFieldText("address", MasqueClient.hostPrefixed(listOf(identity.ipv4, identity.ipv6)).joinToString("\n"))
            findPreference<EditTextPreference>("tls.server_name")?.let { sni ->
                if (sni.text.isNullOrBlank()) sni.text = Masque.DEFAULT_CLOUDFLARE_SNI
            }
        }
    }

}
