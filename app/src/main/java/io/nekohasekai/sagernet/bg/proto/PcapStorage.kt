package io.nekohasekai.sagernet.bg.proto

import android.content.Context
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.PcapLimits
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Coordinates capture reservations and cleanup across the UI and core processes. */
object PcapStorage {
    private const val MAX_FILES = 5
    private val captureName = Regex("v4war_\\d{8}_\\d{6}(?:_[0-9a-f-]{36})?\\.pcap")
    private val monitor = Any()
    private val localLeases = mutableMapOf<File, Lease>()

    fun beginCapture(context: Context): Lease? = storage(context).beginCapture(DataStore.pcapLimits)

    data class Recording(val file: File, val bytes: Long, val modified: Long, val active: Boolean)

    fun recordings(context: Context) = storage(context).recordings()
    fun remove(context: Context, record: Recording) = storage(context).remove(record)
    fun shareable(context: Context, record: Recording) = storage(context).shareable(record)

    fun totalBytes(context: Context): Long = storage(context).totalBytes()

    fun clearClosed(context: Context): Boolean = storage(context).clearClosed()

    private fun storage(context: Context): Storage {
        val internal = File(context.filesDir, "pcap")
        val external = context.getExternalFilesDir(null)?.let { File(it, "pcap") }
        return Storage(File(context.filesDir, "pcap-locks"), external ?: internal, listOfNotNull(internal, external))
    }

    class Lease internal constructor(
        val file: File,
        val maxFileMiB: Int,
        private val lockFile: File,
        private val access: RandomAccessFile,
        private val lock: FileLock,
    ) : AutoCloseable {
        override fun close() {
            synchronized(monitor) {
                if (localLeases[lockFile] !== this) return
                try {
                    lock.release()
                } finally {
                    try {
                        access.close()
                    } finally {
                        localLeases.remove(lockFile)
                    }
                }
            }
        }
    }

    internal class Storage(
        lockDirectory: File,
        private val destination: File,
        directories: List<File>,
        private val newName: () -> String = {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            "v4war_${stamp}_${UUID.randomUUID()}.pcap"
        },
        private val delete: (File) -> Boolean = File::delete,
    ) {
        private val locks = lockDirectory.canonicalFile
        private val guard = File(locks, "operation.lock")
        private val activeLock = File(locks, "capture.lock")
        private val activeName = File(locks, "active.path")
        private val directories = directories.map { it.canonicalFile }.distinct()

        private fun <T> locked(block: () -> T): T = synchronized(monitor) {
            if (!locks.isDirectory && !locks.mkdirs()) throw IOException("Cannot create PCAP lock directory")
            RandomAccessFile(guard, "rw").use { access ->
                access.channel.lock().use { block() }
            }
        }

        private fun files(): List<File> = directories.flatMap { directory ->
            if (!directory.exists()) return@flatMap emptyList()
            val children = directory.listFiles() ?: throw IOException("Cannot list PCAP directory")
            children.filter { file ->
                captureName.matches(file.name) && file.isFile && file.canonicalFile == file
            }
        }

        private fun activeFile(): File? {
            localLeases[activeLock]?.let { return it.file }
            RandomAccessFile(activeLock, "rw").use { access ->
                val lock = access.channel.tryLock()
                if (lock != null) {
                    lock.release()
                    return null
                }
            }
            // The other process wrote this path while holding the operation lock.
            return File(activeName.readText()).canonicalFile
        }

        fun recordings(): List<Recording> = locked {
            val active = activeFile()
            files().map { Recording(it, it.length(), it.lastModified(), it == active) }
                .sortedByDescending { it.modified }
        }

        private fun isClosed(record: Recording): Boolean =
            !record.active && record.file in files() && record.file != activeFile() &&
                record.file.lastModified() == record.modified && record.file.length() == record.bytes

        fun shareable(record: Recording): File? = locked { record.file.takeIf { isClosed(record) } }

        fun remove(record: Recording): Boolean = locked { isClosed(record) && delete(record.file) }

        fun beginCapture(limits: PcapLimits = PcapLimits()): Lease? = locked {
            if (activeFile() != null) return@locked null
            if (!destination.isDirectory && !destination.mkdirs()) throw IOException("Cannot create PCAP directory")
            val file = File(destination.canonicalFile, newName())
            if (!captureName.matches(file.name) || file.exists()) return@locked null
            val old = files().sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            var count = old.size
            var bytes = old.sumOf { it.length() }
            val available = (limits.totalMiB - limits.fileMiB) * 1024L * 1024
            for (record in old) {
                if (count < MAX_FILES && bytes <= available) break
                val size = record.length()
                if (!delete(record)) throw IOException("Cannot delete old PCAP capture: ${record.name}")
                count--
                bytes -= size
            }
            val access = RandomAccessFile(activeLock, "rw")
            try {
                val lock = access.channel.tryLock()
                if (lock == null) {
                    access.close()
                    return@locked null
                }
                activeName.writeText(file.absolutePath)
                Lease(file, limits.fileMiB, activeLock, access, lock).also { localLeases[activeLock] = it }
            } catch (error: Throwable) {
                access.close()
                throw error
            }
        }

        fun totalBytes(): Long = locked { files().sumOf { it.length() } }

        fun clearClosed(): Boolean = runCatching {
            locked {
                val active = activeFile()
                var success = true
                files().filter { it != active }.forEach {
                    if (!delete(it)) success = false
                }
                success
            }
        }.getOrDefault(false)
    }
}
