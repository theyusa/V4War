package io.nekohasekai.sagernet.bg.test

import io.nekohasekai.sagernet.aidl.ITestSessionCallback
import io.nekohasekai.sagernet.database.ProxyEntity
import io.v4war.mobile.Mobile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicInteger

/**
 * The :bg test engine behind ICoreService.startTest (the desktop TestRunner): one session at a time under a lock held
 * for the whole sweep; interactive sessions are refused while it is held, [queueUrlTests] waits for it.
 */
object TestEngine {

    /** How long a stopped session may take to wind down before its coroutines are cancelled. */
    private const val STOP_GRACE_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = Mutex()
    private val sessionIds = AtomicInteger()

    private val stateLock = Any()
    private val stopTimers = HashMap<Int, Job>()

    @Volatile
    private var current: TestSession? = null

    /** Starts a session and returns its id, or -1 while another session runs. */
    fun start(spec: TestSpec, callback: ITestSessionCallback): Int {
        if (!session.tryLock()) return -1
        val test = TestSession(sessionIds.incrementAndGet(), spec, callback)
        synchronized(stateLock) { current = test }
        test.job = scope.launch {
            try {
                test.run()
            } finally {
                finish(test)
            }
        }
        return test.id
    }

    /** Core test abort hook; overridden in unit tests to avoid JNI calls. */
    @Volatile
    internal var stopCoreTests: () -> Unit = { Mobile.stopTests() }

    /** How [stop] reaches the run of [startExclusive] in progress. */
    @Volatile
    private var exclusiveStop: (() -> Unit)? = null

    /**
     * Runs [block] on the engine's scope under the session lock, so no session overlaps it; false while one runs
     * (TestRunner::runChainStepTest's tryLock). [stop] and [stopExclusive] call [onStop] and stop the core's tests.
     */
    fun startExclusive(onStop: () -> Unit, block: suspend () -> Unit): Boolean {
        if (!session.tryLock()) return false
        synchronized(stateLock) { exclusiveStop = onStop }
        scope.launch {
            try {
                block()
            } finally {
                synchronized(stateLock) { exclusiveStop = null }
                session.unlock()
            }
        }
        return true
    }

    /** Suspended diagnostic probe: return only after releasing the same exclusive engine ownership. */
    internal suspend fun <T : Any> tryExclusive(onStop: () -> Unit, block: suspend () -> T): T? {
        synchronized(stateLock) {
            if (!session.tryLock()) return null
            exclusiveStop = onStop
        }
        try { return block() }
        finally {
            synchronized(stateLock) {
                exclusiveStop = null
                session.unlock()
            }
        }
    }

    /** Stops the run of [startExclusive] in progress, if any; a session is left alone. */
    fun stopExclusive() {
        val onStop = synchronized(stateLock) { exclusiveStop } ?: return
        onStop()
        stopCoreTests()
    }

    /** TestRunner::stop: the core aborts what runs, the session starts nothing new and ends with onDone(cancelled). */
    fun stop() {
        val (test, onStop) = synchronized(stateLock) { current to exclusiveStop }
        if (test == null) {
            onStop?.invoke()
            stopCoreTests()
        } else stop(test)
    }

    /** profile_stop (mainwindow_profile_lifecycle.cpp:419-423): a test of the running box ends with the box. */
    fun onRunningClosed() {
        synchronized(stateLock) { current }?.takeIf { it.spec.testCurrent }?.let { stop(it) }
    }

    private fun stop(test: TestSession) {
        test.stop()
        scheduleStopTimer(test.id, stillActive = { current === test }) {
            test.job?.cancel()
        }
    }

    internal fun scheduleStopTimer(
        sessionId: Int,
        stillActive: () -> Boolean = { true },
        onTimeout: () -> Unit,
    ): Job {
        val timer = scope.launch {
            delay(STOP_GRACE_MS)
            onTimeout()
        }
        val previous = synchronized(stateLock) {
            if (stillActive()) stopTimers.put(sessionId, timer) else null
        }
        if (previous != null) {
            previous.cancel()
        } else if (synchronized(stateLock) { !stillActive() }) {
            timer.cancel()
        }
        return timer
    }

    internal fun cancelStopTimer(sessionId: Int): Job? {
        val timer = synchronized(stateLock) { stopTimers.remove(sessionId) }
        timer?.cancel()
        return timer
    }

    /** The running session id, 0 when idle. */
    fun runningSession(): Int = synchronized(stateLock) { current?.id ?: 0 }

    /**
     * Waits for a running session to finish, then URL-tests [ids] and persists the results (desktop queueUrlTests);
     * cancelling the caller stops the tests. [onResult] gets each stored result on a test thread, a profile possibly
     * twice (a failure, then its Connect OK verdict).
     */
    suspend fun queueUrlTests(ids: List<Long>, onResult: ((ProxyEntity) -> Unit)? = null) =
        queue(TestSpec.KIND_URL, ids, onResult)

    /**
     * Waits for a running session to finish, then IP-tests [ids] and persists the results (desktop queueIpTests);
     * cancelling the caller stops the tests.
     */
    suspend fun queueIpTests(ids: List<Long>) = queue(TestSpec.KIND_IP, ids, null)

    private suspend fun queue(kind: Int, ids: List<Long>, onResult: ((ProxyEntity) -> Unit)?) {
        if (ids.isEmpty()) return
        session.lock()
        val test = TestSession(sessionIds.incrementAndGet(), TestSpec(kind, ids.toLongArray()), null, onResult)
        synchronized(stateLock) { current = test }
        try {
            coroutineScope {
                val job = launch(Dispatchers.IO) { test.run() }
                test.job = job
                job.join()
            }
        } finally {
            finish(test)
        }
    }

    private fun finish(test: TestSession) {
        val timer = synchronized(stateLock) {
            if (current === test) current = null
            stopTimers.remove(test.id)
        }
        timer?.cancel()
        session.unlock()
    }

    /** Unit-test helpers for verifying stop-timer cancellation and exclusiveStop synchronization. */
    internal fun activeStopTimerCount(): Int = synchronized(stateLock) { stopTimers.size }
    internal fun hasExclusiveStop(): Boolean = synchronized(stateLock) { exclusiveStop != null }
}
