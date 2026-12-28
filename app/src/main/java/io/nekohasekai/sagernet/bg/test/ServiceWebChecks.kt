package io.nekohasekai.sagernet.bg.test

import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityChecker
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityStatus
import io.nekohasekai.sagernet.utils.toolbox.ServiceProbeSpec

/** Express the tools screen's web checks in the core's per-profile test format. */
internal object ServiceWebChecks {
    fun document(base: JsonObject): String {
        val categories = JsonArray()
        val checks = JsonArray()
        val icons = mapOf("ai" to "🤖", "streaming" to "🎬", "social" to "💬", "developer" to "💻")
        for ((group, services) in ConnectivityChecker.SERVICES.groupBy { it.category }) {
            val id = group.name.lowercase()
            categories.add(jsonObjectOf("id" to id, "name" to group.name, "icon" to icons.getValue(id)))
            for (spec in services) checks.add(check(spec, id))
        }
        // Keep the chosen definition revision and its IP reputation providers.
        base["categories"] = categories
        base["checks"] = checks
        return base.toCompact()
    }

    private fun check(spec: ServiceProbeSpec, category: String): JsonObject {
        val requests = JsonArray()
        val rules = JsonArray()
        val regions = JsonArray()
        fun region(from: String, pattern: String) {
            regions.add(jsonObjectOf("request" to "home", "from" to from, "match" to pattern))
        }
        fun request(id: String, url: String) {
            requests.add(jsonObjectOf("id" to id, "url" to url, "max_body" to 32000))
        }
        fun rule(result: String, condition: JsonObject, note: String = "") {
            rules.add(jsonObjectOf("if" to JsonArray.of(condition), "result" to result, "note" to note))
        }
        request("home", spec.url)
        if (spec.probeType == ServiceProbeSpec.ProbeKind.CF_TRACE) {
            region("body", """(?m)^loc=([A-Z]{2})\r?$""")
        }
        when (spec.id) {
            "youtube" -> region("body", """"(?:GL|countryCode)"\s*:\s*"([A-Z]{2})"""")
            "netflix" -> region("url", """netflix\.com/([a-z]{2})(?:-[a-z]{2})?(?:/|$)""")
        }
        val allowedUrl = when (spec.id) {
            "discord" -> """^https://(?:www\.)?discord\.com/"""
            "netflix" -> """^https://(?:[a-z0-9-]+\.)*netflix\.com/"""
            else -> null
        }
        fun condition(id: String, vararg codes: String) =
            jsonObjectOf("request" to id, "status" to JsonArray.of(*codes))

        for ((id, url) in listOfNotNull("home" to spec.url, spec.secondaryUrl?.let { "fallback" to it })) {
            if (id == "fallback") request(id, url)
            rule("partial", jsonObjectOf("request" to id, "url" to "(?i)unsupportedcountry"), "Region restricted")
            rule("partial", jsonObjectOf("request" to id, "body" to "(?i)not available in your country"), "Region restricted")
            val success = condition(id, "2xx")
            if (allowedUrl != null) success["url"] = allowedUrl
            rule("available", success)
        }
        if (spec.secondaryUrl != null) {
            val denied = JsonArray.of(condition("home", "403", "451"), condition("fallback", "403", "451"))
            rules.add(jsonObjectOf("if" to denied, "result" to "blocked"))
            rule("failed", condition("home", "2xx", "3xx", "4xx", "5xx"))
        } else {
            for (code in listOf(403, 451)) {
                val status = ConnectivityChecker.httpStatus(spec, code)
                val partial = status == ConnectivityStatus.PARTIAL
                rule(if (partial) "partial" else "blocked", condition("home", code.toString()),
                    if (partial) "HTTP 403" else "HTTP $code")
            }
            rule("failed", condition("home", "5xx"))
            rule("partial", condition("home", "2xx", "3xx", "4xx"))
        }
        return jsonObjectOf(
            "id" to spec.profileId, "name" to spec.name, "category" to category,
            "requests" to requests, "rules" to rules, "region" to regions,
            "deny_regions" to JsonArray.of(*spec.restrictedRegions.toTypedArray()),
        )
    }
}
