package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.database.PcapLimits

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class PcapStorageTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun storage(destination: File, vararg directories: File) = PcapStorage.Storage(
        File(temp.root, "locks"), destination, directories.toList(),
    )

    private fun record(dir: File, index: Int, bytes: Long = 1): File {
        return File(dir, "v4war_20261231_0000${index.toString().padStart(2, '0')}.pcap").apply {
            RandomAccessFile(this, "rw").use { it.setLength(bytes) }
            setLastModified(1_700_000_000_000L + index * 1000)
        }
    }

    @Test
    fun keepsAtMostFiveSessionsAcrossDirectories() {
        val internal = temp.newFolder("internal")
        val external = temp.newFolder("external")
        val store = storage(external, internal, external)
        val oldest = record(internal, 0)
        val unrelated = File(external, "other.pcap").apply { writeText("keep") }
        for (index in 1..9) {
            store.beginCapture()!!.use { lease ->
                lease.file.writeText("capture")
                lease.file.setLastModified(1_700_000_000_000L + index * 1000)
            }
            assertTrue(store.totalBytes() <= 5 * 7)
        }
        assertFalse(oldest.exists())
        assertEquals(5, external.listFiles()!!.count { it.name.startsWith("v4war_") })
        assertEquals("keep", unrelated.readText())
    }

    @Test
    fun customLimitsAreStoredAndValidatedAsOnePair() {
        assertEquals("100,200", PcapLimits().encoded)
        for (pair in listOf("1,1", "12,50", "1024,4096")) assertEquals(pair, PcapLimits.parse(pair)?.encoded)
        for (bad in listOf("0,2", "2,1", "1025,4096", "20,4097", "2", ",", "x,200", "1,2,3")) {
            assertNull(PcapLimits.parse(bad))
        }
    }

    @Test
    fun limitsAndFileActionsRespectActiveRecordAndDirectory() {
        val dir = temp.newFolder("pcap")
        val store = storage(dir, dir)
        val old = record(dir, 0, 2L * 1024 * 1024)
        val recent = record(dir, 1, 1024L * 1024)
        val outside = record(temp.root, 2)
        store.beginCapture(PcapLimits(2, 3))!!.use { lease ->
            assertEquals(2, lease.maxFileMiB)
            assertFalse(old.exists())
            lease.file.writeText("active")
            val files = store.recordings()
            val active = files.single { it.active }
            val closed = files.single { !it.active }
            assertNull(store.shareable(active))
            assertFalse(store.remove(active.copy(active = false)))
            assertFalse(store.remove(closed.copy(file = outside)))
            assertEquals(recent.canonicalFile, store.shareable(closed))
            assertTrue(store.remove(closed))
            assertNull(store.shareable(closed))
            assertTrue(lease.file.exists())
        }
        assertTrue(store.remove(store.recordings().single()))
        assertTrue(outside.exists())
    }

    @Test
    fun reservesOneHundredMiBAndProtectsActiveCaptureDuringCleanup() {
        val dir = temp.newFolder("pcap")
        val old = record(dir, 0, 100L * 1024 * 1024)
        val newer = record(dir, 1, 100L * 1024 * 1024)
        val store = storage(dir, dir)
        store.beginCapture()!!.use { lease ->
            assertFalse(old.exists())
            assertTrue(newer.exists())
            assertTrue(store.totalBytes() <= 100L * 1024 * 1024)
            lease.file.writeText("active")
            assertNull(storage(dir, dir).beginCapture())
            assertTrue(storage(dir, dir).clearClosed())
            assertFalse(newer.exists())
            assertEquals("active", lease.file.readText())
        }
        assertTrue(store.clearClosed())
        assertEquals(0L, store.totalBytes())
    }

    @Test
    fun refusesCollisionAndDeletionFailureWithoutOverwritingOrExceedingQuota() {
        val dir = temp.newFolder("pcap")
        val old = record(dir, 0, 101L * 1024 * 1024)
        val lockDir = File(temp.root, "locks")
        val collision = PcapStorage.Storage(lockDir, dir, listOf(dir), newName = { old.name })
        assertNull(collision.beginCapture())
        assertTrue(old.exists())
        val cannotDelete = PcapStorage.Storage(lockDir, dir, listOf(dir), delete = { false })
        assertTrue(runCatching { cannotDelete.beginCapture() }.exceptionOrNull() is IOException)
        assertFalse(cannotDelete.clearClosed())
        assertTrue(old.exists())
    }

    @Test
    fun inaccessibleDirectorySkipsCapture() {
        val file = temp.newFile("pcap")
        assertTrue(runCatching { storage(file, file).beginCapture() }.exceptionOrNull() is IOException)
    }

    @Test
    fun concurrentStartsHaveOnlyOneActiveLease() {
        val dir = temp.newFolder("pcap")
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = List(2) {
                executor.submit<PcapStorage.Lease?> {
                    start.await()
                    storage(dir, dir).beginCapture()
                }
            }
            start.countDown()
            val leases = futures.map { it.get() }
            assertEquals(1, leases.count { it != null })
            leases.filterNotNull().forEach { it.close() }
            val next = storage(dir, dir).beginCapture()
            assertNotNull(next)
            next?.close()
        } finally {
            executor.shutdownNow()
        }
    }
}
