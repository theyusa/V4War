package io.nekohasekai.sagernet.adblock

import org.json.JSONObject

internal data class AdblockLogDetails(
    val reason: String = "",
    val stage: String = "",
    val packageName: String = "",
    val rule: String = "",
    val generation: String = "",
    val routePolicy: String = "",
    val routePolicyId: String = "",
    val outbound: String = "",
    val cnameTarget: String = "",
) {
    fun toJson(): String = JSONObject().apply {
        put("reason", reason)
        put("stage", stage)
        put("package", packageName)
        put("rule", rule)
        put("generation", generation)
        put("route_policy", routePolicy)
        put("route_policy_id", routePolicyId)
        put("outbound", outbound)
        put("cname_target", cnameTarget)
    }.toString()

    companion object {
        fun fromJson(raw: String): AdblockLogDetails? = runCatching {
            val obj = JSONObject(raw)
            AdblockLogDetails(obj.optString("reason"), obj.optString("stage"), obj.optString("package"),
                obj.optString("rule"), obj.optString("generation"), obj.optString("route_policy"),
                obj.optString("route_policy_id"), obj.optString("outbound"), obj.optString("cname_target"))
        }.getOrNull()

        fun fromLog(log: DnsLogEntity): AdblockLogDetails? = fromJson(log.detailsJson) ?: decode(log.blockReason)

        fun decode(raw: String): AdblockLogDetails? {
            if (raw.startsWith("detail:")) return fromJson(raw.removePrefix("detail:"))
            if (!raw.startsWith("cname:")) return null
            val body = raw.removePrefix("cname:")
            val target = body.substringAfterLast(':', "")
            val decision = body.substringBeforeLast(':', "")
            if (target.isBlank() || decision.isBlank()) return null
            return if (decision.startsWith("detail:")) {
                fromJson(decision.removePrefix("detail:"))?.copy(cnameTarget = target)
            } else {
                AdblockLogDetails(reason = decision, stage = "dns", cnameTarget = target)
            }
        }
    }
}
