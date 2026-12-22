package io.nekohasekai.sagernet.database.preference

import android.database.sqlite.SQLiteDatabaseLockedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsStoreRetryTest {

    @Test
    fun retryOnLocked_recoversAfterTransientBusyErrors() {
        var attempts = 0
        val result = SettingsStore.retryOnLocked {
            attempts++
            if (attempts < 3) throw SQLiteDatabaseLockedException("database is locked")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(3, attempts)
    }

    @Test
    fun retryOnLocked_throwsAfterMaxRetries() {
        var attempts = 0
        assertThrows(SQLiteDatabaseLockedException::class.java) {
            SettingsStore.retryOnLocked {
                attempts++
                throw SQLiteDatabaseLockedException("database is locked")
            }
        }
        assertEquals(5, attempts)
    }
}
