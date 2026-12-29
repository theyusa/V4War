package io.nekohasekai.sagernet.appwidget

/** Accessed under Widgets' render lock. Only commit after a successful host update. */
internal class WidgetSpeeds {
    private var lastMs = 0L
    private var tx = 0L
    private var rx = 0L
    var text: String? = null
        private set

    fun due(now: Long, upload: Long, download: Long) =
        text == null || (now - lastMs >= 900L && (tx != upload || rx != download))

    fun record(now: Long, upload: Long, download: Long, formatted: String) {
        lastMs = now
        tx = upload
        rx = download
        text = formatted
    }

    fun reset() {
        text = null
    }
}
