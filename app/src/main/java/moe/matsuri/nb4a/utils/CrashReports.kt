package moe.matsuri.nb4a.utils

import android.os.Build
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ktx.app
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent crash report archive under `filesDir/crash_reports/`, modeled after LxBox's `CrashReports`.
 */
object CrashReports {

    data class Report(
        val file: File,
        val name: String,
        val timestampMs: Long,
        val sizeBytes: Long,
        val summary: String,
    )

    private const val DIR_NAME = "crash_reports"
    private const val MAX_REPORTS = 20

    private fun dir(): File = File(app.filesDir, DIR_NAME).apply { mkdirs() }

    fun recordJvmCrash(thread: Thread, throwable: Throwable) {
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
            val out = File(dir(), "jvm-crash-$stamp.txt")
            val coreVersions = runCatching {
                File(app.filesDir, "core_versions.txt").takeIf { it.exists() }?.readText()?.trim()
            }.getOrNull().orEmpty()
            val text = buildString {
                appendLine("=== ThroneForAndroid Crash Report ===")
                appendLine("Time    : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())}")
                appendLine("App     : ${SagerNet.appVersionNameForDisplay} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
                if (coreVersions.isNotEmpty()) appendLine("Core    : $coreVersions")
                appendLine("Device  : ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
                appendLine("Thread  : ${thread.name} (id=${thread.id})")
                appendLine()
                appendLine(throwable.stackTraceToString())
            }
            out.writeText(text, Charsets.UTF_8)
            pruneOld()
        }
    }

    fun list(): List<Report> {
        val d = File(app.filesDir, DIR_NAME)
        if (!d.exists()) return emptyList()
        return d.listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val firstErr = runCatching {
                    file.useLines { seq ->
                        seq.firstOrNull { line ->
                            line.contains("Exception") || line.contains("Error") || line.contains("panic:")
                        } ?: ""
                    }
                }.getOrDefault("")
                Report(
                    file = file,
                    name = file.name,
                    timestampMs = file.lastModified(),
                    sizeBytes = file.length(),
                    summary = firstErr.take(140),
                )
            }
            ?: emptyList()
    }

    fun clearAll(): Int {
        val d = File(app.filesDir, DIR_NAME)
        if (!d.exists()) return 0
        var count = 0
        d.listFiles()?.forEach { if (it.isFile && it.delete()) count++ }
        return count
    }

    private fun pruneOld() {
        val files = dir().listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        if (files.size > MAX_REPORTS) {
            files.drop(MAX_REPORTS).forEach { runCatching { it.delete() } }
        }
    }
}
