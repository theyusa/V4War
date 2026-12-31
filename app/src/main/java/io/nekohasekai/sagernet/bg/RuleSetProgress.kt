package io.nekohasekai.sagernet.bg

internal object RuleSetProgress {
    // The core owns its cache. Only a real fetch event can establish a download.
    // Never forward the URL, credentials or arbitrary log text to a notification.
    val safeTag = Regex("[A-Za-z0-9_.-]{1,80}")
    fun downloadTag(message: String, tags: List<String>): String? {
        val suffix = message.substringAfter("updating rule-set ", "")
        val tag = suffix.substringBefore(" from URL: ", "")
        return tag.takeIf { safeTag.matches(it) && it in tags }
    }
}
