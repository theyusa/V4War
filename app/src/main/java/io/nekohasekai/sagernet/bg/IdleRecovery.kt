package io.nekohasekai.sagernet.bg

import java.lang.ref.WeakReference

/** The screen-on and Doze-exit broadcasts can describe the same wake. The caller holds idleLock. */
internal class IdleRecovery<T : Any> {
    enum class Resume { NONE, WAKE, RESET }

    private var lastDozeBox: WeakReference<T>? = null
    private var lastDozeResetMs = 0L

    fun recordDozeReset(box: T, nowMs: Long) {
        lastDozeBox = WeakReference(box)
        lastDozeResetMs = nowMs
    }

    fun screenResume(box: T, nowMs: Long, inDoze: Boolean, paused: Boolean, resetEnabled: Boolean): Resume {
        if (inDoze) return Resume.NONE
        val age = nowMs - lastDozeResetMs
        val alreadyReset = lastDozeBox?.get() === box && age in 0..2_000L
        if (resetEnabled && !alreadyReset) return Resume.RESET
        return if (paused) Resume.WAKE else Resume.NONE
    }
}
