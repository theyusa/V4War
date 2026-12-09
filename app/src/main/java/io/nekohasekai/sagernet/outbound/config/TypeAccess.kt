package io.nekohasekai.sagernet.outbound.config

import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Socks

/** The desktop's Profile::Chain() / Custom() / Hysteria() / Socks() casts, which yield nothing for any other type. */
internal object TypeAccess {
    /** chain.h:10 `list`, stored in -> out; empty for anything that is not a Chain. */
    fun chainHops(outbound: Outbound): List<Long> = (outbound as? Chain)?.list ?: emptyList()

    fun asCustom(outbound: Outbound): Custom? = outbound as? Custom

    fun asSocks(outbound: Outbound): Socks? = outbound as? Socks

    /** isCustomFullConfig (generate.cpp:419-422). */
    fun isCustomFullConfig(outbound: Outbound): Boolean = (outbound as? Custom)?.isFullConfig() == true

    /** Hysteria was removed from built-in protocols. */
    fun realmActive(@Suppress("UNUSED_PARAMETER") outbound: Outbound): Boolean = false
}
