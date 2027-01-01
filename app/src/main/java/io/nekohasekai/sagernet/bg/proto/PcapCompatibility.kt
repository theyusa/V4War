package io.nekohasekai.sagernet.bg.proto

import org.json.JSONObject

internal object PcapCompatibility {
    // Check the final configuration. Plugins and hidden root TUN can override
    // the preference, and custom profiles supply their own inbounds. The Go
    // stack needs *NativeTun, while mixed and gVisor need GVisorTun methods
    // that the Read/Write capture wrapper cannot provide.
    fun supportsCapture(coreConfig: String): Boolean {
        val inbounds = try {
            JSONObject(coreConfig).optJSONArray("inbounds")
        } catch (_: org.json.JSONException) {
            null
        } ?: return false
        var found = false
        for (index in 0 until inbounds.length()) {
            val inbound = inbounds.optJSONObject(index) ?: return false
            if (inbound.optString("type") != "tun") continue
            // One exclusive file lease cannot represent two TUN devices.
            if (found || inbound.optString("stack") != "system") return false
            found = true
        }
        return found
    }
}
