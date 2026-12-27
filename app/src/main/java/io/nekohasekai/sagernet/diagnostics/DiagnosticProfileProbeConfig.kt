package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratedConfig
import org.json.JSONArray
import org.json.JSONObject

/** Only generated test configs are accepted; opaque custom runtime configs remain unsupported. */
internal object DiagnosticProfileProbeConfig {
    data class Prepared(val core: String, val xray: String?, val xrayDnsStrategy: String, val tag: String)
    private val authPattern = Regex("[A-Za-z0-9]{32}")
    private val xrayKeys = setOf("log", "inbounds", "outbounds", "routing")

    fun prepare(generated: GeneratedConfig, profileId: Long, leasedPorts: Set<Int>): Prepared? = runCatching {
        require(profileId > 0 && generated.ok && generated.fullConfigs.isEmpty() && generated.xrayFullConfigs.isEmpty())
        val tag = generated.outboundTags.single()
        require(generated.tagToProfileId == mapOf(tag to profileId))
        val core = JSONObject(generated.coreConfig)
        require(!core.has("services") && !core.has("ntp"))
        val usedPorts = HashSet<Int>()
        val coreInbounds = core.getJSONArray("inbounds")
        val xray = if (generated.needXray) {
            val config = JSONObject(requireNotNull(generated.xrayConfig))
            require(config.keys().asSequence().toSet() == xrayKeys)
            require(config.getJSONArray("outbounds").length() > 0)
            val inbounds = config.getJSONArray("inbounds")
            require(inbounds.length() > 0)
            validateListeners(coreInbounds, false, leasedPorts, usedPorts)
            validateListeners(inbounds, true, leasedPorts, usedPorts)
            config.put("log", JSONObject().put("loglevel", "none").put("access", "none").put("error", "none"))
            config.toString()
        } else {
            require(generated.xrayConfig == null && coreInbounds.length() == 0)
            null
        }
        core.remove("experimental")
        core.put("log", JSONObject().put("disabled", true))
        Prepared(core.toString(), xray, generated.xrayDnsStrategy, tag)
    }.getOrNull()

    private fun validateListeners(inbounds: JSONArray, xray: Boolean, leased: Set<Int>, used: MutableSet<Int>) {
        require(inbounds.length() <= 16)
        repeat(inbounds.length()) { index ->
            val inbound = inbounds.getJSONObject(index)
            require(inbound.getString("listen") in setOf("127.0.0.1", "::1"))
            val rawPort = inbound.get(if (xray) "port" else "listen_port")
            require(rawPort is Int && rawPort in 1..65535 && rawPort in leased && used.add(rawPort))
            require(inbound.optString("tag").isNotBlank())
            val user: String
            val password: String
            if (xray) {
                require(inbound.keys().asSequence().toSet() == setOf("tag", "listen", "port", "protocol", "settings"))
                require(inbound.getString("protocol") == "socks")
                val settings = inbound.getJSONObject("settings")
                require(settings.keys().asSequence().toSet() == setOf("auth", "udp", "accounts"))
                require(settings.getString("auth") == "password" && settings.getBoolean("udp"))
                val accounts = settings.getJSONArray("accounts")
                require(accounts.length() == 1)
                val account = accounts.getJSONObject(0)
                require(account.keys().asSequence().toSet() == setOf("user", "pass"))
                user = account.getString("user")
                password = account.getString("pass")
            } else {
                require(inbound.keys().asSequence().toSet() == setOf("type", "tag", "listen", "listen_port", "users"))
                require(inbound.getString("type") == "socks")
                val users = inbound.getJSONArray("users")
                require(users.length() == 1)
                val account = users.getJSONObject(0)
                require(account.keys().asSequence().toSet() == setOf("username", "password"))
                user = account.getString("username")
                password = account.getString("password")
            }
            require(authPattern.matches(user) && user == password)
        }
    }

    fun supportedGeoAssets(files: Set<String>): Boolean = files.all { it == "geoip.dat" || it == "geosite.dat" }
}
