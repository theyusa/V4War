package io.nekohasekai.sagernet.adblock

import java.util.ArrayDeque

/** A producer may run on a native callback thread. At most one drain job is active. */
internal class BoundedLogQueue<T>(private val capacity: Int) {
    data class Batch<T>(val epoch: Long, val entries: List<T>)
    private val queue = ArrayDeque<T>()
    private var epoch = 0L
    private var draining = false
    private var dropped = 0L

    init { require(capacity > 0) }

    @Synchronized
    fun offer(entry: T): Boolean {
        if (queue.size == capacity) {
            queue.removeFirst()
            dropped++
        }
        queue.addLast(entry)
        if (draining) return false
        draining = true
        return true
    }

    @Synchronized
    fun take(max: Int): Batch<T>? {
        require(max > 0)
        if (queue.isEmpty()) {
            draining = false
            return null
        }
        return Batch(epoch, List(minOf(max, queue.size)) { queue.removeFirst() })
    }

    @Synchronized
    fun reset() {
        queue.clear()
        epoch++
        dropped = 0
    }

    @Synchronized
    fun isCurrent(batch: Batch<T>): Boolean = batch.epoch == epoch

    @Synchronized
    fun droppedCount(): Long = dropped
}
