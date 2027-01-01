package io.nekohasekai.sagernet.bg

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RootStopTest {
    @Test fun cleanupOnlyAfterFailedUnlockedStop() = runBlocking {
        val failure = IOException("disconnected")
        var retries = 0
        assertNull(stopRootSession(false, { assertFalse(it) }, { retries++ }))
        assertSame(failure, stopRootSession(false, { throw failure }, { retries++ }))
        val locked = runCatching { stopRootSession(true, { throw failure }, { retries++ }) }
        assertSame(failure, locked.exceptionOrNull())
        assertEquals(1, retries)
    }

    @Test fun activeSessionRefusalIsNotSwallowed() = runBlocking {
        val failure = IOException("stop")
        val refusal = IllegalStateException("root tun active")
        val result = runCatching { stopRootSession(false, { throw failure }, { throw refusal }) }
        assertSame(failure, result.exceptionOrNull())
        assertSame(refusal, failure.suppressed.single())
    }
}
