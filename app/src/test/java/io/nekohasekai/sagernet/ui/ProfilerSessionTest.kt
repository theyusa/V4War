package io.nekohasekai.sagernet.ui

import org.junit.Assert.*
import org.junit.Test

class ProfilerSessionTest {
    private val session = ProfilerSession().apply { transition(true, false, 10, 100) }

    @Test fun noHistoryOrDuplicatesButSameMillisecondIsAllowed() {
        val batch = session.token!!
        assertFalse(session.acceptDns(batch, 99, 1))
        assertTrue(session.acceptDns(batch, 101, 2))
        assertFalse(session.acceptDns(batch, 101, 2))
        assertTrue(session.acceptDns(batch, 101, 3))
    }

    @Test fun pauseAndStopInvalidatePendingEventsAndFreezeTime() {
        val first = session.token!!
        session.transition(true, true, 20, 110)
        assertNull(session.token)
        assertEquals(10L, session.elapsed(40))
        session.transition(true, false, 50, 140)
        val second = session.token!!
        assertFalse(session.acceptDns(first, 150, 2))
        assertFalse(session.acceptDns(second, 130, 3))
        session.transition(false, false, 60, 150)
        assertFalse(session.acceptDns(second, 151, 4))
        assertEquals(20L, session.elapsed(90))
    }

    @Test fun clearRejectsOldBatchAndKeepsRecording() {
        val first = session.token!!
        session.transition(true, false, 40, 130, reset = true)
        assertFalse(session.acceptDns(first, 131, 1))
        assertFalse(session.acceptsConnection(first, 131))
        assertFalse(session.acceptsConnection(session.token!!, 125))
        assertTrue(session.acceptsConnection(session.token!!, 135))
        assertFalse(session.acceptDns(session.token!!, 129, 1))
        assertTrue(session.acceptDns(session.token!!, 131, 2))
        assertEquals(1L, session.elapsed(41))
    }

    @Test fun exportKeepsEachEventOnOneLine() {
        assertEquals("123\törnek alan\tizin  verildi", profilerLine(123L, "örnek\talan", "izin\r\nverildi"))
    }
}
