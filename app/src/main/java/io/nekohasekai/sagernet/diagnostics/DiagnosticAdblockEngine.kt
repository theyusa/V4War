package io.nekohasekai.sagernet.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Only the generated policy and a disposable synthetic list reach the isolated native preview. */
internal object DiagnosticAdblockEngine {
    fun run(cache: File, preview: (JSONObject) -> JSONObject): DiagnosticStatus {
        val policy = DiagnosticAdblockCheck.VPN_CACHE.generate().adblockRoutingPolicy
        val list = File.createTempFile("diagnostic-adblock-", ".txt", cache)
        try {
            list.writeText("ads.example.invalid\nsafe.example.invalid\n")
            val pkg = "example.diagnostics.alpha"
            fun matches(host: String, mode: String, evaluated: Boolean, blocked: Boolean,
                        app: String = pkg, exempt: Boolean = false, enabled: Boolean = true): Boolean {
                val request = JSONObject().put("policy", policy).put("enabled", enabled)
                    .put("domain", "$host.example.invalid").put("package_name", app)
                    .put("inbound", "tun-in").put("ad_file", list.absolutePath)
                if (exempt) request.put("bypass_packages", JSONArray().put(pkg))
                val result = preview(request)
                return result.opt("mode") == mode && result.opt("evaluated") == evaluated &&
                    result.opt("blocked") == blocked
            }
            val passed = matches("ads", "apply", true, true) &&
                matches("clean", "apply", true, false) &&
                matches("safe", "bypass", false, false) &&
                matches("ads", "default", false, false, app = "") &&
                matches("ads", "app_exempt", false, false, exempt = true) &&
                matches("ads", "disabled", false, false, enabled = false)
            return if (passed) DiagnosticStatus.PASS else DiagnosticStatus.FAIL
        } finally {
            list.delete()
        }
    }
}
