package io.nekohasekai.sagernet.ui

internal class ProfilerSession {
    @Volatile var token: Any? = null
        private set
    var recording = false
        private set
    val paused get() = recording && token == null
    private var since = 0L
    private var accumulated = 0L
    var dnsTime = 0L
        private set
    private var boundary = 0L
    private var dnsId = 0L

    fun elapsed(now: Long) = accumulated + if (token != null) now - since else 0L

    fun transition(record: Boolean, pause: Boolean, now: Long, wall: Long, reset: Boolean = false) {
        accumulated = if (reset || !recording && record) 0L else elapsed(now)
        recording = record
        since = now
        boundary = wall
        dnsTime = wall
        dnsId = Long.MAX_VALUE
        token = if (record && !pause) Any() else null
    }

    fun acceptsConnection(batch: Any, time: Long) =
        token === batch && (time <= 0L || time >= boundary)

    fun acceptDns(batch: Any, time: Long, id: Long): Boolean {
        if (token !== batch || time < dnsTime || time == dnsTime && id <= dnsId) return false
        dnsTime = time
        dnsId = id
        return true
    }
}

internal fun profilerLine(vararg fields: Any): String =
    fields.joinToString("\t") { it.toString().replace('\n', ' ').replace('\r', ' ').replace('\t', ' ') }
