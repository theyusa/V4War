package io.nekohasekai.sagernet.diagnostics

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException

/** Use one fixed directory in app-private storage. Never delete the lock file. */
class AndroidDiagnosticSessionJournal(private val directory: File) : DiagnosticSessionJournal {
    private val base = File(directory, "session.v1")
    private val atomic = AtomicFile(base)
    private val lockFile = File(directory, "session.lock")

    override suspend fun <T> exclusive(block: suspend () -> T): T {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        RandomAccessFile(lockFile, "rw").use { file ->
            val lock = try {
                file.channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } ?: throw DiagnosticSessionBusy()
            lock.use { return block() }
        }
    }

    override fun read(): DiagnosticRestorePoint? {
        val raw = try {
            atomic.openRead().use { input ->
                val bytes = ByteArray(129)
                var count = 0
                while (count < bytes.size) {
                    val n = input.read(bytes, count, bytes.size - count)
                    if (n < 0) break
                    count += n
                }
                check(count < bytes.size) { "Invalid diagnostic journal size" }
                bytes.decodeToString(0, count)
            }
        } catch (missing: FileNotFoundException) {
            // A partial or unreadable journal is not proof that no session existed.
            if (hasArtifacts()) throw missing
            return null
        }
        val lines = raw.split('\n')
        check(lines.size == 3 && lines[0] == "V1") { "Invalid diagnostic journal" }
        return DiagnosticRestorePoint(lines[1].toLong(), lines[2].takeUnless { it == "-" }?.toLong())
    }

    override fun write(point: DiagnosticRestorePoint) {
        check(read() == null) { "Diagnostic journal already exists" }
        val output = atomic.startWrite()
        try {
            output.write("V1\n${point.selectedProfileId}\n${point.runningProfileId ?: "-"}".encodeToByteArray())
            output.fd.sync()
            atomic.finishWrite(output)
        } catch (failure: Throwable) {
            atomic.failWrite(output)
            throw failure
        }
        check(read() == point) { "Diagnostic journal write could not be verified" }
    }

    override fun clear() {
        atomic.delete()
        check(!hasArtifacts()) { "Diagnostic journal could not be cleared" }
    }

    private fun hasArtifacts(): Boolean = base.exists() || File(base.path + ".bak").exists() || File(base.path + ".new").exists()
}
