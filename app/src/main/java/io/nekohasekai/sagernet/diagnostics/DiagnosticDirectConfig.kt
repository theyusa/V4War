package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.types.Direct
import org.json.JSONObject

/** In-memory Direct candidate using the production test-config generator; never a database profile. */
object DiagnosticDirectConfig {
    data class Probe(val config: String, val tag: String)
    private const val PROFILE_ID = 9_000_000_000L

    fun generate(): Probe {
        val direct = Direct().apply { name = "Diagnostic Direct" }
        val settings = GeneratorSettings(
            directDns = "localhost", remoteDns = "localhost", underlyingDns = "", dnsFinalOut = "direct",
            dnsDisableCache = true, dnsPredefinedEnable = false, dnsPersistCache = false,
        )
        val built = ConfigGenerator(ProfileProvider { id -> if (id == PROFILE_ID) direct else null }, settings)
            .buildTest(listOf(TestCandidate(PROFILE_ID)))
        check(built.ok && !built.needXray && built.xrayFullConfigs.isEmpty() && built.fullConfigs.isEmpty())
        val tag = built.outboundTags.single()
        val config = JSONObject(built.coreConfig)
        check(config.optJSONArray("inbounds")?.length() == 0)
        check((config.optJSONArray("endpoints")?.length() ?: 0) == 0)
        check(!config.has("ntp") && !config.has("services"))
        config.remove("experimental")
        val outbounds = config.getJSONArray("outbounds")
        check((0 until outbounds.length()).all { outbounds.getJSONObject(it).getString("type") == "direct" })
        check((0 until outbounds.length()).count { outbounds.getJSONObject(it).getString("tag") == tag } == 1)
        val dns = config.getJSONObject("dns").getJSONArray("servers")
        check(dns.length() > 0 && (0 until dns.length()).all { dns.getJSONObject(it).getString("type") == "local" })
        return Probe(config.toString(), tag)
    }
}
