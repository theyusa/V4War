package moe.matsuri.nb4a.utils

import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.preference.SettingsStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppLogTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("v4war-applog-test-").toFile()
        AppLog.resetForTest(tempDir)
    }

    @After
    fun tearDown() {
        AppLog.resetForTest(null)
        tempDir.deleteRecursively()
    }

    @Test
    fun crashLogCapPreservesEmptyAndExactLimitFilesAndKeepsNewestBytes() {
        val file = File(tempDir, "core-crash.log")
        val max = 2 * 1024 * 1024
        val keep = 512 * 1024
        assertTrue(CoreLog.capCrashFile(file, max.toLong(), keep.toLong()))
        assertFalse(file.exists())

        file.writeBytes(byteArrayOf())
        assertTrue(CoreLog.capCrashFile(file, max.toLong(), keep.toLong()))
        assertEquals(0L, file.length())

        val bytes = ByteArray(max + 1) { (it % 251).toByte() }
        file.writeBytes(bytes.copyOf(max))
        assertTrue(CoreLog.capCrashFile(file, max.toLong(), keep.toLong()))
        assertArrayEquals(bytes.copyOf(max), file.readBytes())

        file.writeBytes(bytes)
        assertTrue(CoreLog.capCrashFile(file, max.toLong(), keep.toLong()))
        assertArrayEquals(bytes.copyOfRange(bytes.size - keep, bytes.size), file.readBytes())
        assertEquals(listOf(file.name), tempDir.listFiles()!!.map { it.name })
    }

    @Test
    fun crashLogRotationCapsPreviousWithoutCurrentAndRotatesCappedCurrent() {
        val current = File(tempDir, "core-crash.log")
        val previous = File(tempDir, "core-crash.log.prev")
        val keep = 512 * 1024
        val previousBytes = ByteArray(2 * 1024 * 1024 + 1) { (it % 239).toByte() }
        previous.writeBytes(previousBytes)
        CoreLog.rotateCrashFiles(current, previous)
        assertFalse(current.exists())
        assertArrayEquals(previousBytes.copyOfRange(previousBytes.size - keep, previousBytes.size), previous.readBytes())

        val currentBytes = ByteArray(previousBytes.size) { (it % 241).toByte() }
        current.writeBytes(currentBytes)
        CoreLog.rotateCrashFiles(current, previous)
        assertFalse(current.exists())
        assertArrayEquals(currentBytes.copyOfRange(currentBytes.size - keep, currentBytes.size), previous.readBytes())
    }

    @Test
    fun levelParsingMapsCoreAndAppLevels() {
        assertEquals(AppLog.Level.DEBUG, AppLog.Level.fromId("trace"))
        assertEquals(AppLog.Level.DEBUG, AppLog.Level.fromId("DEBUG"))
        assertEquals(AppLog.Level.INFO, AppLog.Level.fromId("info"))
        assertEquals(AppLog.Level.WARNING, AppLog.Level.fromId("warn"))
        assertEquals(AppLog.Level.WARNING, AppLog.Level.fromId("warning"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("error"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("fatal"))
        assertEquals(AppLog.Level.ERROR, AppLog.Level.fromId("panic"))
    }

    @Test
    fun sourceLookupSupportsAllChannels() {
        assertEquals(AppLog.Source.SINGBOX, AppLog.Source.fromId("singbox"))
        assertEquals(AppLog.Source.XRAY, AppLog.Source.fromId("XRAY"))
        assertEquals(AppLog.Source.APP, AppLog.Source.fromId("app"))
        assertEquals(null, AppLog.Source.fromId("unknown"))
    }

    @Test
    fun formatEntriesIncludesSourceAndPrevSessionTag() {
        val entries = listOf(
            AppLog.Entry(
                id = 1L,
                timestampMs = 1700000000000L,
                timestampText = "2026-12-11 00:00:00.000",
                source = AppLog.Source.SINGBOX,
                level = AppLog.Level.INFO,
                message = "router started",
                fromPreviousSession = false,
            ),
            AppLog.Entry(
                id = 2L,
                timestampMs = 1700000001000L,
                timestampText = "2026-12-11 00:00:01.000",
                source = AppLog.Source.XRAY,
                level = AppLog.Level.ERROR,
                message = "dial failed",
                fromPreviousSession = true,
            ),
        )
        val text = AppLog.formatEntriesAsText(entries)
        assertTrue(text.contains("sing-box"))
        assertTrue(text.contains("Xray"))
        assertTrue(text.contains("[PREV]"))
        assertFalse(text.lines().first().contains("[PREV]"))
    }

    @Test
    fun readEntriesOldestFirstWithLimitKeepsNewestEntries() {
        for (i in 1..10) {
            AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "msg-%02d".format(i), maxFileBytes = 64 * 1024L)
        }

        val chronological = AppLog.readEntries(
            sources = setOf(AppLog.Source.APP),
            includePreviousSession = false,
            limit = 3,
            newestFirst = false,
        )
        assertEquals(listOf("msg-08", "msg-09", "msg-10"), chronological.map { it.message })

        val newestFirst = AppLog.readEntries(
            sources = setOf(AppLog.Source.APP),
            includePreviousSession = false,
            limit = 3,
            newestFirst = true,
        )
        assertEquals(listOf("msg-10", "msg-09", "msg-08"), newestFirst.map { it.message })
    }

    @Test
    fun currentSessionWarningsAndErrorsAreNotDuplicatedAsPrev() {
        AppLog.write(AppLog.Source.SINGBOX, AppLog.Level.WARNING, "dns fallback", maxFileBytes = 64 * 1024L)
        AppLog.write(AppLog.Source.SINGBOX, AppLog.Level.ERROR, "tls handshake failed", maxFileBytes = 64 * 1024L)

        val current = AppLog.readEntries(
            sources = setOf(AppLog.Source.SINGBOX),
            includePreviousSession = true,
            newestFirst = false,
        )
        assertEquals(2, current.size)
        assertTrue(current.none { it.fromPreviousSession })
        assertEquals(listOf("dns fallback", "tls handshake failed"), current.map { it.message })

        AppLog.newSession()

        val afterRestart = AppLog.readEntries(
            sources = setOf(AppLog.Source.SINGBOX),
            includePreviousSession = true,
            newestFirst = false,
        )
        assertEquals(2, afterRestart.size)
        assertTrue(afterRestart.all { it.fromPreviousSession })
        assertEquals(listOf("dns fallback", "tls handshake failed"), afterRestart.map { it.message })
    }

    @Test
    fun errorCounterTracksNewErrorsAndSuppressesCoreTeardown() {
        assertEquals(0L, AppLog.errorsSinceSeen)

        AppLog.write(AppLog.Source.SINGBOX, AppLog.Level.ERROR, "dial timeout", maxFileBytes = 64 * 1024L)
        AppLog.write(AppLog.Source.APP, AppLog.Level.WARNING, "minor warning", maxFileBytes = 64 * 1024L)
        assertEquals(1L, AppLog.errorsSinceSeen)

        AppLog.markErrorsSeen()
        assertEquals(0L, AppLog.errorsSinceSeen)

        AppLog.coreTeardown = true
        AppLog.write(AppLog.Source.SINGBOX, AppLog.Level.ERROR, "expected shutdown error", maxFileBytes = 64 * 1024L)
        AppLog.write(AppLog.Source.XRAY, AppLog.Level.ERROR, "expected xray stop", maxFileBytes = 64 * 1024L)
        assertEquals(0L, AppLog.errorsSinceSeen)

        AppLog.write(AppLog.Source.APP, AppLog.Level.ERROR, "app error during teardown", maxFileBytes = 64 * 1024L)
        assertEquals(1L, AppLog.errorsSinceSeen)
    }

    @Test
    fun rotationCapsFileSizeAndPreservesValidLines() {
        val cap = 512L
        for (i in 1..40) {
            AppLog.write(AppLog.Source.XRAY, AppLog.Level.INFO, "xray-line-%02d-payload".format(i), maxFileBytes = cap)
        }

        val file = AppLog.fileFor(AppLog.Source.XRAY)
        assertTrue("Expected rotated log file to stay within cap", file.length() <= cap)

        val entries = AppLog.readEntries(
            sources = setOf(AppLog.Source.XRAY),
            includePreviousSession = false,
            newestFirst = false,
        )
        assertTrue(entries.isNotEmpty())
        assertEquals("xray-line-40-payload", entries.last().message)
    }

    @Test
    fun logRedactorMasksSecretsPublicIpsAndOptionalDestinations() {
        val baseRedactor = LogRedactor(hideDestinations = false)
        val line = "connect https://user:pass@proxy.example.com/v1?a=1 token=abc12345 127.0.0.1 -> 8.8.8.8"
        val redacted = baseRedactor.redact(line)

        assertFalse(redacted.contains("user:pass"))
        assertFalse(redacted.contains("abc12345"))
        assertFalse(redacted.contains("8.8.8.8"))
        assertTrue(redacted.contains("127.0.0.1"))
        assertTrue(redacted.contains("<redacted>"))
        assertTrue(redacted.contains("<ip>"))

        val strictRedactor = LogRedactor(hideDestinations = true)
        val dnsLine = strictRedactor.redact("dns lookup for secret.example.org")
        assertFalse(dnsLine.contains("secret.example.org"))
        assertTrue(dnsLine.contains("<domain>.org"))

        val profileRedacted = strictRedactor.redact(
            "outbound/vless[MyPrivateHomeNode] profile_name=\"Turkey-VIP\" https://u:p@my-secret-host.example.com/ws?k=1"
        )
        assertFalse(profileRedacted.contains("MyPrivateHomeNode"))
        assertFalse(profileRedacted.contains("Turkey-VIP"))
        assertFalse(profileRedacted.contains("my-secret-host.example.com"))
        assertTrue(profileRedacted.contains("outbound/vless[<redacted>]"))
        assertTrue(profileRedacted.contains("profile_name=\"<redacted>\""))
    }

    @Test
    fun defaultLogLevelAndCacheBypassCoverLogAndDebugApiKeys() {
        assertEquals("warn", SettingsRegistry.LOG_LEVEL.default)
        assertTrue(SettingsRegistry.logAllows(SettingsRegistry.LOG_LEVEL.default, "warn"))
        assertFalse(SettingsRegistry.logAllows(SettingsRegistry.LOG_LEVEL.default, "info"))
        for (key in listOf(
            "log_level",
            "xray_log_level",
            "forward_core_logs",
            "core_logs_verbose",
            Key.LOG_BUF_SIZE,
            "debug_api_enabled",
            "debug_api_port",
            "debug_api_token",
            Key.PROXY_APPS,
            Key.BYPASS_MODE,
            Key.INDIVIDUAL,
            Key.BLOCK_EXCLUDED_APPS,
        )) {
            assertTrue("Expected cache bypass for $key", SettingsStore.shouldBypassCache(key))
        }
    }

    @Test
    fun defaultLevelsForLogLevelFollowsEffectiveSetting() {
        assertEquals(
            setOf(AppLog.Level.WARNING, AppLog.Level.ERROR),
            io.nekohasekai.sagernet.ui.LogcatFragment.defaultLevelsForLogLevel("warn", verbose = false),
        )
        assertEquals(
            setOf(AppLog.Level.INFO, AppLog.Level.WARNING, AppLog.Level.ERROR),
            io.nekohasekai.sagernet.ui.LogcatFragment.defaultLevelsForLogLevel("info", verbose = false),
        )
        assertEquals(
            AppLog.Level.entries.toSet(),
            io.nekohasekai.sagernet.ui.LogcatFragment.defaultLevelsForLogLevel("debug", verbose = false),
        )
        assertEquals(
            AppLog.Level.entries.toSet(),
            io.nekohasekai.sagernet.ui.LogcatFragment.defaultLevelsForLogLevel("trace", verbose = false),
        )
        assertEquals(
            AppLog.Level.entries.toSet(),
            io.nekohasekai.sagernet.ui.LogcatFragment.defaultLevelsForLogLevel("warn", verbose = true),
        )
    }
}
