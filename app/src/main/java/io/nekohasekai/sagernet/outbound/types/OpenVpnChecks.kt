package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr

/** The Checks of openvpn.h: per-field rules for the OpenVPN editors and the import check; profile checks read the saved fields. */
object OpenVpnChecks {
    private val CBC_CIPHERS = listOf(
        "BF-CBC", "DES-CBC", "DES-EDE-CBC", "DES-EDE3-CBC", "CAST5-CBC", "AES-128-CBC", "AES-192-CBC", "AES-256-CBC",
        "ARIA-128-CBC", "ARIA-192-CBC", "ARIA-256-CBC", "CAMELLIA-128-CBC", "CAMELLIA-192-CBC", "CAMELLIA-256-CBC",
        "SEED-CBC", "SM4-CBC",
    )
    private val AEAD_CIPHERS = listOf("AES-128-GCM", "AES-192-GCM", "AES-256-GCM", "CHACHA20-POLY1305")
    private val DIGESTS = listOf("SHA1", "SHA224", "SHA256", "SHA384", "SHA512", "RIPEMD160", "MD5", "NONE")
    private val SHA256 = Regex("^[0-9a-f]{64}$")
    private val EKU_NAMES = setOf(
        "server", "client", "TLS Web Server Authentication", "TLS Web Client Authentication", "Code Signing",
        "E-mail Protection", "IPSec End System", "IPSec Tunnel", "IPSec User", "Time Stamping", "OCSP Signing",
        "Any Extended Key Usage", "Microsoft Server Gated Crypto", "Netscape Server Gated Crypto",
        "Microsoft Commercial Code Signing", "Microsoft Individual Code Signing",
    )
    private val TLS_CIPHERS = setOf(
        "RC4-SHA", "DES-CBC3-SHA", "AES128-SHA", "AES256-SHA", "AES128-SHA256", "AES128-GCM-SHA256",
        "AES256-GCM-SHA384", "ECDHE-ECDSA-AES128-SHA", "ECDHE-ECDSA-AES256-SHA", "ECDHE-ECDSA-RC4-SHA",
        "ECDHE-RSA-RC4-SHA", "ECDHE-RSA-DES-CBC3-SHA", "ECDHE-RSA-AES128-SHA", "ECDHE-RSA-AES256-SHA",
        "ECDHE-ECDSA-AES128-SHA256", "ECDHE-RSA-AES128-SHA256", "ECDHE-ECDSA-AES128-GCM-SHA256",
        "ECDHE-RSA-AES128-GCM-SHA256", "ECDHE-ECDSA-AES256-GCM-SHA384", "ECDHE-RSA-AES256-GCM-SHA384",
        "ECDHE-ECDSA-CHACHA20-POLY1305", "ECDHE-RSA-CHACHA20-POLY1305",
        "TLS_RSA_WITH_RC4_128_SHA", "TLS_RSA_WITH_3DES_EDE_CBC_SHA", "TLS_RSA_WITH_AES_128_CBC_SHA",
        "TLS_RSA_WITH_AES_256_CBC_SHA", "TLS_RSA_WITH_AES_128_CBC_SHA256", "TLS_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_RSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA", "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_RC4_128_SHA", "TLS_ECDHE_RSA_WITH_RC4_128_SHA", "TLS_ECDHE_RSA_WITH_3DES_EDE_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA", "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256", "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
    )
    private val TLS_GROUPS = setOf(
        "X25519", "CURVE25519", "SECP256R1", "PRIME256V1", "P-256", "NISTP256",
        "SECP384R1", "P-384", "NISTP384", "SECP521R1", "P-521", "NISTP521",
    )
    private val TLS_VERSIONS = listOf("1.0", "1.1", "1.2", "1.3")
    private val WRAP_TYPES = listOf("tls_auth", "tls_crypt", "tls_crypt_v2")

    /** sing-openvpn staticCipherKeySize. */
    private fun staticCipher(name: String) = name == "NONE" || name in CBC_CIPHERS

    /** sing-openvpn validateDataCipherName: the static ciphers, the AEADs and the -CFB/-OFB form of a CBC cipher. */
    private fun dataCipher(name: String): Boolean {
        if (staticCipher(name) || name in AEAD_CIPHERS) return true
        if (name.endsWith("-CFB") || name.endsWith("-OFB")) return (name.dropLast(4) + "-CBC") in CBC_CIPHERS
        return false
    }

    private fun durationNs(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0L
        return Validation.parseDurationNs(trimmed)
    }

    /** An unparsable value counts as set: the field's own rule reports it. */
    private fun durationSet(text: String): Boolean = (durationNs(text) ?: 1L) != 0L

    /** sing-openvpn validateDurationOption, plus validatePingDurationOption's whole seconds. */
    private fun durationRule(text: String, wholeSeconds: Boolean): String {
        Validation.duration(text, Validation.DurationRule(wholeSeconds = wholeSeconds)).let { if (it.isNotEmpty()) return it }
        val ns = durationNs(text) ?: 0L
        if (ns > 0L && ns < 1_000_000_000L) return vtr(R.string.validation_ovpn_interval_min)
        return ""
    }

    private fun staticMode(profile: OpenVpn) = profile.mode == "static_key"

    private fun pullFiltersSet(profile: OpenVpn) = profile.pull_filters.any { it.action.isNotEmpty() || it.text.isNotEmpty() }

    /** Names are checked upper-cased, as the editors save them and the build emits them. */
    @JvmStatic
    fun openVpnCipherName(name: String): String {
        val upper = name.trim().uppercase()
        if (upper.isEmpty() || dataCipher(upper)) return ""
        if (upper.contains(':')) return vtr(R.string.validation_ovpn_cipher_colons)
        return vtr(R.string.validation_ovpn_cipher_name)
    }

    @JvmStatic
    fun openVpnDigest(name: String): String = Validation.oneOf(name.trim().uppercase(), DIGESTS)

    /** Colons and spaces removed, lower-cased. */
    @JvmStatic
    fun openVpnNormalizeFingerprint(line: String): String {
        val hex = StringBuilder()
        for (c in line) if (c != ':' && !VpnFileImport.isSpace(c)) hex.append(c.lowercaseChar())
        return hex.toString()
    }

    @JvmStatic
    fun openVpnFingerprint(line: String): String {
        val hex = openVpnNormalizeFingerprint(line)
        if (hex.isEmpty() || SHA256.matches(hex)) return ""
        return vtr(R.string.validation_ovpn_fingerprint)
    }

    /** strconv.ParseUint(value, 16, 64), as --remote-cert-ku reads it. */
    @JvmStatic
    fun openVpnKeyUsage(item: String): String {
        if (Validation.hex(item, 1, 16, false).isEmpty()) return ""
        return vtr(R.string.validation_ovpn_key_usage)
    }

    /** sing-openvpn parseRemoteCertExtKeyUsage: an OpenSSL purpose name or a dotted OID. */
    @JvmStatic
    fun openVpnExtendedKeyUsage(text: String): String {
        val value = text.trim()
        if (value.isEmpty() || value in EKU_NAMES) return ""
        val parts = value.split('.')
        val oid = parts.size >= 2 && parts.all { part -> part.isNotEmpty() && part.length <= 9 && part.all { it in '0'..'9' } }
        return if (oid) "" else vtr(R.string.validation_ovpn_eku)
    }

    /** OpenVPN's TLS-ECDHE-RSA-WITH-... spelling becomes the TLS_ECDHE_RSA_WITH_... name the core knows. */
    @JvmStatic
    fun openVpnNormalizeTlsCipher(text: String): String = text.trim().split(':').joinToString(":") { token ->
        if (token.startsWith("TLS-", ignoreCase = true) && token.contains("-WITH-", ignoreCase = true)) {
            token.uppercase().replace('-', '_')
        } else {
            token
        }
    }

    /** sing-openvpn parseTLSCipherSuites: its OpenSSL table or Go's name for the same suites. */
    @JvmStatic
    fun openVpnTlsCipher(text: String): String {
        val value = openVpnNormalizeTlsCipher(text)
        if (value.isEmpty()) return ""
        for (token in value.split(':')) {
            if (token.isEmpty()) return vtr(R.string.validation_ovpn_empty_entry)
            if (token !in TLS_CIPHERS) return vtr(R.string.validation_ovpn_tls_cipher, token)
        }
        return ""
    }

    /** sing-openvpn parseTLSGroups, after the upper-casing the build applies. */
    @JvmStatic
    fun openVpnTlsGroups(text: String): String {
        val value = text.trim().uppercase()
        if (value.isEmpty()) return ""
        for (token in value.split(':')) {
            if (token.isEmpty()) return vtr(R.string.validation_ovpn_empty_entry)
            if (token !in TLS_GROUPS) return vtr(R.string.validation_ovpn_tls_group, token)
        }
        return ""
    }

    /** Renegotiation, TLS timeout and handshake window: 0 or at least 1s. */
    @JvmStatic
    fun openVpnInterval(text: String): String = durationRule(text, false)

    /** Ping interval and restart: the same, in whole seconds. */
    @JvmStatic
    fun openVpnPingInterval(text: String): String = durationRule(text, true)

    @JvmStatic
    fun openVpnReplayWindowTime(text: String): String =
        Validation.duration(text, Validation.DurationRule(wholeSeconds = true, maxNs = 600L * 1_000_000_000L))

    @JvmStatic
    fun openVpnFragment(text: String): String {
        Validation.int(text, 0, 65535).let { if (it.isNotEmpty()) return it }
        val value = Validation.toInt(text) ?: 0L
        if (value > 0L && value < 68L) return vtr(R.string.validation_ovpn_fragment)
        return ""
    }

    @JvmStatic
    fun openVpnReplayWindow(text: String): String = Validation.int(text, 0, 65536)

    /** sing-openvpn resolveClientRemotes refuses whitespace and brackets. */
    @JvmStatic
    fun openVpnRemoteHost(text: String): String {
        val host = text.trim()
        if (host.startsWith('[') || host.endsWith(']')) return vtr(R.string.validation_ovpn_remote_brackets)
        return Validation.host(host)
    }

    @JvmStatic
    fun openVpnRemotePort(text: String): String = Validation.port(text)

    /** JSON keys of the options the profile's mode refuses (static_key: TLS and authentication; tls: the static key). */
    @JvmStatic
    fun openVpnModeConflicts(profile: OpenVpn): List<String> {
        val keys = ArrayList<String>()
        fun add(set: Boolean, key: String) {
            if (set) keys.add(key)
        }
        if (!staticMode(profile)) {
            add(profile.static_key.isNotEmpty(), "static_key")
            add(profile.static_key_path.isNotEmpty(), "static_key_path")
            add(profile.key_direction.isNotEmpty(), "key_direction")
            add(profile.cipher.isNotEmpty(), "cipher")
            return keys
        }
        // sing-box buildStaticKeyClientOptions and sing-openvpn validateImplementedClientOptions.
        val tls = profile.tls
        add(profile.username.isNotEmpty(), "username")
        add(profile.password.isNotEmpty(), "password")
        add(profile.auth_retry.isNotEmpty() && profile.auth_retry != "none", "auth_retry")
        add(profile.static_challenge.isNotEmpty(), "static_challenge")
        add(profile.static_challenge_echo, "static_challenge_echo")
        add(profile.route_no_pull, "route_no_pull")
        add(pullFiltersSet(profile), "pull_filters")
        add(durationSet(profile.renegotiate_interval), "renegotiate_interval")
        add(profile.renegotiate_disabled, "renegotiate_disabled")
        add(profile.renegotiate_bytes > 0, "renegotiate_bytes")
        add(profile.renegotiate_packets > 0, "renegotiate_packets")
        add(durationSet(profile.tls_timeout), "tls_timeout")
        add(durationSet(profile.handshake_window), "handshake_window")
        add(profile.data_ciphers.isNotEmpty(), "data_ciphers")
        add(profile.data_ciphers_fallback.isNotEmpty(), "data_ciphers_fallback")
        add(tls.server_name.isNotEmpty(), "tls.server_name")
        add(tls.server_name_type.isNotEmpty(), "tls.server_name_type")
        add(tls.certificate.isNotEmpty(), "tls.certificate")
        add(tls.certificate_path.isNotEmpty(), "tls.certificate_path")
        add(tls.client_certificate.isNotEmpty(), "tls.client_certificate")
        add(tls.client_certificate_path.isNotEmpty(), "tls.client_certificate_path")
        add(tls.client_key.isNotEmpty(), "tls.client_key")
        add(tls.client_key_path.isNotEmpty(), "tls.client_key_path")
        add(tls.peer_fingerprint.isNotEmpty(), "tls.peer_fingerprint")
        add(tls.crl_path.isNotEmpty(), "tls.crl_path")
        add(tls.remote_certificate_ku.isNotEmpty(), "tls.remote_certificate_ku")
        add(tls.remote_certificate_eku.isNotEmpty(), "tls.remote_certificate_eku")
        add(tls.remote_certificate_tls.isNotEmpty(), "tls.remote_certificate_tls")
        add(tls.certificate_profile.isNotEmpty(), "tls.certificate_profile")
        add(tls.ns_certificate_type.isNotEmpty(), "tls.ns_certificate_type")
        add(tls.version_min.isNotEmpty(), "tls.version_min")
        add(tls.version_max.isNotEmpty(), "tls.version_max")
        add(tls.cipher.isNotEmpty(), "tls.cipher")
        add(tls.groups.isNotEmpty(), "tls.groups")
        add(tls.control_wrap.type.isNotEmpty(), "tls.control_wrap")
        return keys
    }

    /** The message for one key of [openVpnModeConflicts], or "" when that key is fine. */
    @JvmStatic
    fun openVpnModeConflict(profile: OpenVpn, key: String): String {
        if (key !in openVpnModeConflicts(profile)) return ""
        if (staticMode(profile)) return vtr(R.string.validation_ovpn_static_unused)
        if (key == "cipher") return vtr(R.string.validation_ovpn_cipher_static_only)
        if (key == "key_direction") return vtr(R.string.validation_ovpn_key_direction_static_only)
        return vtr(R.string.validation_ovpn_static_key_static_only)
    }

    @JvmStatic
    fun openVpnStaticKeyMissing(profile: OpenVpn): String {
        if (!staticMode(profile) || profile.static_key.isNotEmpty() || profile.static_key_path.isNotEmpty()) return ""
        return vtr(R.string.validation_ovpn_static_key_missing)
    }

    @JvmStatic
    fun openVpnStaticCipher(profile: OpenVpn): String {
        if (!staticMode(profile)) return ""
        val cipher = profile.cipher.trim().uppercase()
        if (cipher.isEmpty()) return vtr(R.string.validation_ovpn_static_cipher_missing)
        if (dataCipher(cipher) && !staticCipher(cipher)) return vtr(R.string.validation_ovpn_static_cipher_cbc)
        return ""
    }

    @JvmStatic
    fun openVpnStaticAddress(profile: OpenVpn): String {
        if (!staticMode(profile)) return ""
        if (profile.address.isEmpty()) return vtr(R.string.validation_ovpn_static_address_missing)
        var v4 = false
        var v6 = false
        for (item in profile.address) {
            // A malformed item is reported by its own rule.
            if (Validation.cidr(item).isNotEmpty()) return ""
            if (item.contains(':')) v6 = true else v4 = true
        }
        val peer4 = profile.peer_address.trim().isNotEmpty()
        val peer6 = profile.peer_address_ipv6.trim().isNotEmpty()
        if (v4 && !peer4) return vtr(R.string.validation_ovpn_static_peer4_missing)
        if (v6 && !peer6) return vtr(R.string.validation_ovpn_static_peer6_missing)
        if (peer4 && !v4) return vtr(R.string.validation_ovpn_static_address4_missing)
        if (peer6 && !v6) return vtr(R.string.validation_ovpn_static_address6_missing)
        return ""
    }

    /** sing-openvpn requireCAOrPeerFingerprint runs at session start, so a bare client pair still fails. */
    @JvmStatic
    fun openVpnTlsVerification(profile: OpenVpn): String {
        if (staticMode(profile)) return ""
        val tls = profile.tls
        if (tls.certificate.isNotEmpty() || tls.certificate_path.trim().isNotEmpty() || tls.peer_fingerprint.isNotEmpty()) return ""
        return vtr(R.string.validation_ovpn_tls_verification)
    }

    @JvmStatic
    fun openVpnClientPair(profile: OpenVpn): String {
        if (staticMode(profile)) return ""
        val tls = profile.tls
        val certificate = tls.client_certificate.isNotEmpty() || tls.client_certificate_path.isNotEmpty()
        val key = tls.client_key.isNotEmpty() || tls.client_key_path.isNotEmpty()
        if (certificate == key) return ""
        return vtr(if (certificate) R.string.validation_ovpn_client_key_missing else R.string.validation_ovpn_client_certificate_missing)
    }

    /** The same material pasted and as a file path, which the core refuses; OpenConnect uses it too. */
    @JvmStatic
    fun vpnMaterialConflict(inlineValue: List<String>, path: String): String {
        if (inlineValue.isEmpty() || path.trim().isEmpty()) return ""
        return vtr(R.string.validation_ovpn_material_conflict)
    }

    @JvmStatic
    fun openVpnControlWrapKey(profile: OpenVpn): String {
        val wrap = profile.tls.control_wrap
        val key = wrap.key.isNotEmpty() || wrap.key_path.trim().isNotEmpty()
        if (wrap.type.isEmpty()) {
            if (!key) return ""
            if (staticMode(profile)) return vtr(R.string.validation_ovpn_wrap_static)
            return vtr(R.string.validation_ovpn_wrap_type_missing)
        }
        Validation.oneOf(wrap.type, WRAP_TYPES).let { if (it.isNotEmpty()) return it }
        if (!key) return vtr(R.string.validation_ovpn_wrap_key_missing)
        return ""
    }

    @JvmStatic
    fun openVpnControlWrapDirection(profile: OpenVpn): String {
        val wrap = profile.tls.control_wrap
        if (wrap.direction.isEmpty()) return ""
        Validation.oneOf(wrap.direction, listOf("server", "client")).let { if (it.isNotEmpty()) return it }
        if (wrap.type != "tls_auth") return vtr(R.string.validation_ovpn_wrap_direction)
        return ""
    }

    @JvmStatic
    fun openVpnRemoteCertificate(profile: OpenVpn): String {
        val tls = profile.tls
        if (tls.remote_certificate_eku.trim().isEmpty() || tls.remote_certificate_tls.isEmpty()) return ""
        return vtr(R.string.validation_ovpn_remote_certificate)
    }

    /** sing-openvpn resolveTLSVersionBounds: an unset minimum is 1.2. */
    @JvmStatic
    fun openVpnTlsVersions(profile: OpenVpn): String {
        val tls = profile.tls
        val min = TLS_VERSIONS.indexOf(tls.version_min.ifEmpty { "1.2" })
        val max = TLS_VERSIONS.indexOf(tls.version_max)
        if (min < 0 || max < 0 || max >= min) return ""
        return vtr(R.string.validation_ovpn_tls_versions)
    }

    @JvmStatic
    fun openVpnMssFix(profile: OpenVpn): String {
        if (profile.mss_fix_disabled && profile.mss_fix > 0) return vtr(R.string.validation_ovpn_mss_value_disabled)
        if (profile.mss_fix_disabled && profile.mss_fix_mode.isNotEmpty()) return vtr(R.string.validation_ovpn_mss_mode_disabled)
        if (profile.mss_fix <= 0 && profile.mss_fix_mode.isNotEmpty()) return vtr(R.string.validation_ovpn_mss_mode_value)
        return ""
    }

    @JvmStatic
    fun openVpnPingRestart(profile: OpenVpn): String {
        if (!profile.ping_restart_disabled || (durationNs(profile.ping_restart) ?: 0L) <= 0L) return ""
        return vtr(R.string.validation_ovpn_ping_restart_disabled)
    }

    @JvmStatic
    fun openVpnRenegotiate(profile: OpenVpn): String {
        if (!profile.renegotiate_disabled || (durationNs(profile.renegotiate_interval) ?: 0L) <= 0L) return ""
        return vtr(R.string.validation_ovpn_renegotiate_disabled)
    }
}
