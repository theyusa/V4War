package io.nekohasekai.sagernet.ui.warp

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.CoreServiceClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.ktx.HttpGetOptions
import io.nekohasekai.sagernet.ktx.LOCALHOST
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.appRequestsNeedProxy
import io.nekohasekai.sagernet.ktx.appRequestsViaProxy
import io.nekohasekai.sagernet.ktx.httpGet
import io.nekohasekai.sagernet.ktx.noProfileRequestError
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.config.TypeAccess
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.link.LinkCodec
import io.nekohasekai.sagernet.plugin.PluginOutbound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Main-process side of the WARP registration (src/configs/sub/warp.cpp); the core call itself runs in :bg. */
object WarpClient {

    const val TUNNEL_WIREGUARD = "wireguard"
    const val TUNNEL_MASQUE = "masque"
    const val MODE_MASQUE = TUNNEL_MASQUE
    /** The warp_mode that runs the WireGuard identity as AmneziaWG; it registers as [TUNNEL_WIREGUARD]. */
    const val MODE_AMNEZIA = "amnezia"
    const val DEFAULT_API_HOST = "api.cloudflareclient.com"
    const val DEFAULT_API_HOSTS_DISPLAY = "api.cloudflareclient.com, api.devices.cloudflare.com"
    const val TERMS_URL = "https://www.cloudflare.com/application/terms/"
    const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"

    data class TraceResult(
        val ok: Boolean,
        val warpState: String = "",
        val colo: String = "",
        val ip: String = "",
        val error: String = "",
    )

    fun isModeGenerated(mode: String): Boolean {
        if (mode == MODE_MASQUE) {
            return DataStore.warpMasquePrivateKey.isNotEmpty() && DataStore.warpMasquePeerPublicKey.isNotEmpty() &&
                DataStore.warpMasqueEp.isNotEmpty() && DataStore.warpMasqueIfcAddrs.isNotEmpty()
        }
        return DataStore.warpPrivateKey.isNotEmpty() && DataStore.warpPublicKey.isNotEmpty() &&
            DataStore.warpEp.isNotEmpty() && DataStore.warpIfcAddrs.isNotEmpty() &&
            (mode != MODE_AMNEZIA || DataStore.warpAmneziaPackets.isNotEmpty())
    }

    fun saveIdentity(identity: Identity, masque: Boolean) {
        if (masque) {
            DataStore.warpMasquePrivateKey = identity.privateKey
            DataStore.warpMasquePeerPublicKey = identity.peerPublicKey
            DataStore.warpMasqueEp = identity.endpoint
            DataStore.warpMasqueIfcAddrs = identity.addresses
        } else {
            DataStore.warpPrivateKey = identity.privateKey
            DataStore.warpPublicKey = identity.peerPublicKey
            DataStore.warpEp = identity.endpoint
            DataStore.warpIfcAddrs = identity.addresses
            DataStore.warpReserved = identity.reserved
        }
    }

    fun formatRegisterError(raw: String): String {
        val lower = raw.lowercase()
        val hint = when {
            "429" in lower || "rate limit" in lower || "too many requests" in lower ->
                app.getString(R.string.warp_err_rate_limit)
            "timeout" in lower || "deadline exceeded" in lower || "timed out" in lower ->
                app.getString(R.string.warp_err_timeout)
            "udp" in lower || "use of closed network connection" in lower ->
                app.getString(R.string.warp_err_udp)
            else -> ""
        }
        return if (hint.isNotEmpty()) "$hint\n\n($raw)" else raw
    }

    private fun outboundSupportsUdp(outbound: Outbound): Boolean = when {
        outbound is PluginOutbound -> outbound.supportsUdp()
        outbound.type == "http" || outbound.type == "byedpi" -> false
        TypeAccess.asSocks(outbound)?.let { it.version == 4 && !it.socks4a } == true -> false
        outbound.type == "chain" -> TypeAccess.chainHops(outbound).all { hopId ->
            val hop = ProfileManager.getProfile(hopId)?.outbound
            hop == null || outboundSupportsUdp(hop)
        }
        else -> true
    }

    /** Returns (udpSupported, profileDisplayName) for the given or currently selected profile. */
    suspend fun checkProfileUdpCompatibility(profileId: Long = DataStore.selectedProxy): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (profileId <= 0L) return@withContext true to ""
            val entity = ProfileManager.getProfile(profileId) ?: return@withContext true to ""
            val outbound = entity.outbound ?: return@withContext true to entity.displayName()
            outboundSupportsUdp(outbound) to entity.displayName()
        }

    /** Verifies WARP egress by fetching Cloudflare cdn-cgi/trace over the active proxy/VPN tunnel. */
    suspend fun testTrace(): TraceResult = withContext(Dispatchers.IO) {
        if (!DataStore.serviceState.connected) {
            return@withContext TraceResult(ok = false, error = app.getString(R.string.warp_test_not_connected))
        }
        val resp = httpGet(TRACE_URL, HttpGetOptions(useProxy = true))
        if (resp.error.isNotEmpty()) {
            return@withContext TraceResult(ok = false, error = resp.error)
        }
        val fields = HashMap<String, String>()
        for (line in resp.data.decodeToString().lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) fields[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
        }
        val warpState = fields["warp"].orEmpty()
        val colo = fields["colo"].orEmpty()
        val ip = fields["ip"].orEmpty()
        TraceResult(
            ok = warpState.equals("on", ignoreCase = true) || warpState.equals("plus", ignoreCase = true),
            warpState = warpState.ifEmpty { "unknown" },
            colo = colo,
            ip = ip,
        )
    }

    /** One registration of the requested tunnel type; device id, token and license are not stored (as on the desktop). */
    class Identity(
        val deviceId: String,
        val token: String,
        val license: String,
        val ipv4: String,
        val ipv6: String,
        val privateKey: String,
        val peerPublicKey: String,
        val endpoint: String,
        val reserved: List<String>,
    ) {
        /** `ipv4/32`, `ipv6/128` (dialog_manage_routes.cpp:481-483). */
        val addresses: List<String>
            get() = listOfNotNull(
                ipv4.takeIf { it.isNotEmpty() }?.let { "$it/32" },
                ipv6.takeIf { it.isNotEmpty() }?.let { "$it/128" },
            )

        /** The endpoint split into host (IPv6 unbracketed) and port (edit_wireguard.cpp:44-49); null without a port. */
        fun endpointHostPort(): Pair<String, String>? {
            val sep = endpoint.lastIndexOf(':')
            if (sep <= 0) return null
            var host = endpoint.substring(0, sep)
            if (host.startsWith('[') && host.endsWith(']')) host = host.substring(1, host.length - 1)
            return host to endpoint.substring(sep + 1)
        }
    }

    fun modeName(mode: String): String = app.getString(
        when (mode) {
            TUNNEL_MASQUE -> R.string.warp_mode_masque
            MODE_AMNEZIA -> R.string.warp_mode_amnezia
            else -> R.string.warp_mode_wireguard
        }
    )

    /** generate.cpp:559-571: the key, endpoint or addresses of the active mode, or the amnezia packets, are missing. */
    fun isGenerated(): Boolean {
        val mode = DataStore.warpMode
        if (mode == MODE_MASQUE) {
            return DataStore.warpMasquePrivateKey.isNotEmpty() && DataStore.warpMasquePeerPublicKey.isNotEmpty() &&
                DataStore.warpMasqueEp.isNotEmpty() && DataStore.warpMasqueIfcAddrs.isNotEmpty()
        }
        return DataStore.warpPrivateKey.isNotEmpty() && DataStore.warpPublicKey.isNotEmpty() &&
            DataStore.warpEp.isNotEmpty() && DataStore.warpIfcAddrs.isNotEmpty() &&
            (mode != MODE_AMNEZIA || DataStore.warpAmneziaPackets.isNotEmpty())
    }

    /** normalizeWarpApiHosts (dialog_manage_routes.cpp:38-49). */
    fun normalizeApiHosts(text: String?): List<String> {
        val hosts = ArrayList<String>()
        for (line in text.orEmpty().split('\n')) {
            var host = line.trim().lowercase()
            if (host.startsWith("https://")) host = host.substring(8)
            else if (host.startsWith("http://")) host = host.substring(7)
            val end = host.indexOfFirst { it == '/' || it == '?' || it == '#' }
            if (end >= 0) host = host.substring(0, end)
            if (host.isNotEmpty() && host !in hosts) hosts.add(host)
        }
        return hosts
    }

    /**
     * warpProxy (warp.cpp:10-25) with the Android app-request rule of ktx/Nets.kt httpGet: when app requests use the
     * proxy they go through the mixed inbound, which speaks HTTP; without that inbound a VPN tunnels the request.
     * While no profile runs only net_use_proxy fails, the proxy service mode goes direct. "" is a direct request.
     */
    fun proxy(): String {
        if (!appRequestsViaProxy()) return ""
        if (!DataStore.serviceState.connected) {
            if (appRequestsNeedProxy()) error(noProfileRequestError(R.string.warp_proxy_not_started))
            return ""
        }
        if (DataStore.mixedInboundDisabled) return ""
        var host = DataStore.inboundAddress.let { if (it == "::") LOCALHOST else it }
        if (host.contains(':')) host = "[$host]"
        val credentials = if (DataStore.inboundAuth) {
            val user = LinkCodec.percentEncodeAll(DataStore.inboundUser)
            "$user:${LinkCodec.percentEncodeAll(DataStore.inboundPass)}@"
        } else {
            ""
        }
        return "http://$credentials$host:${DataStore.inboundSocksPort}"
    }

    /** RegisterWarp (warp.cpp:28-54) through ICoreService.warpRegister; failures throw with the core's text. */
    suspend fun register(tunnelType: String): Identity = withContext(Dispatchers.IO) {
        val proxy = proxy()
        val hosts = DataStore.warpApiHosts.toTypedArray()
        val fragment = DataStore.warpApiTlsFragment
        val recordFragment = DataStore.warpApiTlsRecordFragment
        // The screen validates the delay only while fragmenting is on.
        val fallbackDelay = if (fragment) DataStore.warpApiTlsFragmentFallbackDelay.trim() else ""
        val raw = try {
            CoreServiceClient.call { it.warpRegister(tunnelType, proxy, hosts, fragment, recordFragment, fallbackDelay) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w(e)
            null
        }
        val result = raw?.let { JsonInput.parseObjectOrNull(it) }
            ?: error(app.getString(R.string.warp_core_unreachable))
        val coreError = result.string("error")
        if (coreError.isNotEmpty()) error(formatRegisterError(coreError))
        Identity(
            deviceId = result.string("device_id"),
            token = result.string("token"),
            license = result.string("license"),
            ipv4 = result.string("ipv4"),
            ipv6 = result.string("ipv6"),
            privateKey = result.string("private_key"),
            peerPublicKey = result.string("peer_public_key"),
            endpoint = result.string("endpoint"),
            reserved = result.string("reserved").split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
    }

    /**
     * GenerateWarpCamouflage (warp.cpp): a fresh offline QUIC flight through ICoreService.genQuicSignature, the
     * amnezia mode's I1-I5. A failure, or anything but one to five non-empty packets, fails with the text to show.
     */
    suspend fun generateCamouflage(): Result<List<String>> = withContext(Dispatchers.IO) {
        val raw = try {
            CoreServiceClient.call { it.genQuicSignature(CAMOUFLAGE_DOMAIN) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w(e)
            null
        }
        val result = raw?.let { JsonInput.parseObjectOrNull(it) }
        val packets = result?.array("packets")?.strings().orEmpty()
        var message = if (result == null) app.getString(R.string.warp_core_unreachable) else result.string("error")
        if (message.isEmpty() && (packets.isEmpty() || packets.size > 5 || packets.any { it.isEmpty() })) {
            message = app.getString(R.string.warp_quic_signature_invalid)
        }
        if (message.isEmpty()) {
            Result.success(packets)
        } else {
            Result.failure(IllegalStateException(app.getString(R.string.warp_quic_signature_failed, message)))
        }
    }

    private const val CAMOUFLAGE_DOMAIN = "www.cloudflare.com"
}
