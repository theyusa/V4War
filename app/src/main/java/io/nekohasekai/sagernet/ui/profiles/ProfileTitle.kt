package io.nekohasekai.sagernet.ui.profiles

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.types.ByeDpi

/** Presentation only. Do not rename imported profiles or change subscription matching. */
internal fun ProxyEntity.cardTitle(): String {
    if (outbound.name.isBlank() && (type == "byedpi" || (type == "direct" && displayAddress() == "Empty"))) {
        return displayType() + " #$id"
    }
    return displayName()
}

internal fun ProxyEntity.cardAddress(brief: Boolean, showAddress: Boolean): String {
    if (brief) return ""
    val config = outbound
    if (config is ByeDpi) return config.args.trim()
    return if (showAddress && config.name.isNotBlank()) displayAddress() else ""
}
