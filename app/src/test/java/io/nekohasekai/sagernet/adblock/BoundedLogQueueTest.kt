package io.nekohasekai.sagernet.adblock

import org.junit.Assert.*
import org.junit.Test

class BoundedLogQueueTest {
    @Test
    fun keepsRecentEventsAndOnlyOneWriter() {
        val q = BoundedLogQueue<Int>(3)
        assertTrue(q.offer(1))
        assertFalse(q.offer(2))
        assertFalse(q.offer(3))
        assertFalse(q.offer(4))
        assertEquals(1L, q.droppedCount())
        assertEquals(listOf(2, 3), q.take(2)!!.entries)
        assertEquals(listOf(4), q.take(2)!!.entries)
        assertNull(q.take(2))
        assertTrue(q.offer(5))
    }

    @Test
    fun resetInvalidatesInFlightBatches() {
        val q = BoundedLogQueue<String>(4)
        q.offer("before")
        val old = q.take(2)!!
        q.reset()
        assertFalse(q.isCurrent(old))
        assertFalse(q.offer("after"))
        val current = q.take(2)!!
        assertTrue(q.isCurrent(current))
        assertEquals(listOf("after"), current.entries)
    }
}
