package io.nekohasekai.sagernet.ktx

import io.nekohasekai.sagernet.database.SettingsRegistry
import moe.matsuri.nb4a.utils.AppLog
import moe.matsuri.nb4a.utils.CoreLog
import java.io.InputStream
import java.io.OutputStream

object Logs {

    private fun mkTag(): String {
        val stackTrace = Thread.currentThread().stackTrace
        return stackTrace[4].className.substringAfterLast(".")
    }

    // Gated at the source by log_level; coreLogsVerbose unlocks debug+info; an unreadable DataStore (JVM tests) lets the line through.
    private fun enabled(required: String): Boolean {
        if (CoreLog.coreLogsVerbose) return SettingsRegistry.logAllows("debug", required)
        val level = CoreLog.logLevel ?: return true
        return SettingsRegistry.logAllows(level, required)
    }

    // No app context in JVM unit tests: a failed write is ignored.
    private fun printLog(level: AppLog.Level, tag: String, body: String, legacyPrefix: String) {
        runCatching { AppLog.write(AppLog.Source.APP, level, "[$tag] $body") }
        runCatching { CoreLog.write("[$legacyPrefix] [$tag] $body") }
    }

    fun d(message: String) {
        if (!enabled("debug")) return
        printLog(AppLog.Level.DEBUG, mkTag(), message, "Debug")
    }

    fun d(message: String, exception: Throwable) {
        if (!enabled("debug")) return
        printLog(AppLog.Level.DEBUG, mkTag(), "$message\n${exception.stackTraceToString()}", "Debug")
    }

    fun i(message: String) {
        if (!enabled("info")) return
        printLog(AppLog.Level.INFO, mkTag(), message, "Info")
    }

    fun i(message: String, exception: Throwable) {
        if (!enabled("info")) return
        printLog(AppLog.Level.INFO, mkTag(), "$message\n${exception.stackTraceToString()}", "Info")
    }

    fun w(message: String) {
        if (!enabled("warn")) return
        printLog(AppLog.Level.WARNING, mkTag(), message, "Warning")
    }

    fun w(message: String, exception: Throwable) {
        if (!enabled("warn")) return
        printLog(AppLog.Level.WARNING, mkTag(), "$message\n${exception.stackTraceToString()}", "Warning")
    }

    fun w(exception: Throwable) {
        if (!enabled("warn")) return
        printLog(AppLog.Level.WARNING, mkTag(), exception.stackTraceToString(), "Warning")
    }

    fun e(message: String) {
        if (!enabled("error")) return
        printLog(AppLog.Level.ERROR, mkTag(), message, "Error")
    }

    fun e(message: String, exception: Throwable) {
        if (!enabled("error")) return
        printLog(AppLog.Level.ERROR, mkTag(), "$message\n${exception.stackTraceToString()}", "Error")
    }

    fun e(exception: Throwable) {
        if (!enabled("error")) return
        printLog(AppLog.Level.ERROR, mkTag(), exception.stackTraceToString(), "Error")
    }

}

fun InputStream.use(out: OutputStream) {
    use { input ->
        out.use { output ->
            input.copyTo(output)
        }
    }
}