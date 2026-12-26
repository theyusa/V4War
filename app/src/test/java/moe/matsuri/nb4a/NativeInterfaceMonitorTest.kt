package moe.matsuri.nb4a

import android.net.Network
import io.nekohasekai.sagernet.outbound.TestProxyFactory
import io.nekohasekai.sagernet.utils.DefaultNetworkMonitor
import io.nekohasekai.sagernet.utils.NetworkListenerEngine
import io.v4war.mobile.InterfaceUpdateListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NativeInterfaceMonitorTest {
    @Test
    fun physicalFamilyStateDoesNotTreatMissingOrLocalIPv6AsGlobalReachability() {
        fun state(v4Route: Boolean, v6Route: Boolean, validated: Boolean, vararg addresses: String) =
            NativeInterface.physicalFamilyStates(addresses.map { InetAddress.getByName(it) }, v4Route, v6Route, validated)

        assertEquals(2 to 1, state(true, false, true, "192.0.2.7", "fe80::1"))
        assertEquals(2 to 2, state(true, true, true, "192.0.2.7", "2001:db8::7"))
        assertEquals(1 to 2, state(false, true, true, "2001:db8::7"))
        assertEquals(0 to 0, state(false, false, false))
        assertEquals(2 to 0, state(true, true, true, "192.0.2.7", "fd00::7"))
        assertEquals(2 to 0, state(true, false, true, "192.0.2.7", "2001:db8::7"))
    }

    @Test
    fun onlyMissedUdpOwnerIsRetriedOnce() {
        var calls = 0
        assertEquals(42, NativeInterface.lookupOwnerUid(true) { if (++calls == 1) -1 else 42 })
        assertEquals(2, calls)
        assertEquals(-1, NativeInterface.lookupOwnerUid(false) { calls++; -1 })
        assertEquals(3, calls)
        assertEquals(-1, NativeInterface.lookupOwnerUid(true) { calls++; -1 })
        assertEquals(5, calls)
        assertEquals(7, NativeInterface.lookupOwnerUid(true) { calls++; 7 })
        assertEquals(6, calls)
    }


    private fun stubNetwork(): Network {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, Network::class.java) as Network
    }

    @Test
    fun proxyWrappersWithSameRefnumShareKeyAndCleanUpEngineAndReportStates() = runBlocking {
        var registerCalls = 0
        var unregisterCalls = 0
        val engine = NetworkListenerEngine(
            registerCallback = {
                registerCalls++
                true
            },
            unregisterCallback = {
                unregisterCalls++
            },
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val nativeInterface = NativeInterface(engine)

        val startWrapper = TestProxyFactory.newProxyWrapper(42)
        val closeWrapper = TestProxyFactory.newProxyWrapper(42)
        val otherWrapper = TestProxyFactory.newProxyWrapper(99)

        assertNotEquals(System.identityHashCode(startWrapper), System.identityHashCode(closeWrapper))
        assertEquals("go-iface:42", nativeInterface.monitorKey(startWrapper))
        assertEquals(nativeInterface.monitorKey(startWrapper), nativeInterface.monitorKey(closeWrapper))
        assertNotEquals(nativeInterface.monitorKey(startWrapper), nativeInterface.monitorKey(otherWrapper))

        nativeInterface.startDefaultInterfaceMonitor(startWrapper)
        nativeInterface.touchReportStateForTest(startWrapper)

        assertEquals(1, registerCalls)
        assertEquals(0, unregisterCalls)
        assertEquals(setOf<Any>("go-iface:42"), engine.snapshotKeys())
        assertTrue(nativeInterface.hasReportStateForTest(closeWrapper))
        assertEquals(1, nativeInterface.reportStateCountForTest())

        nativeInterface.closeDefaultInterfaceMonitor(closeWrapper)

        assertEquals(1, unregisterCalls)
        assertTrue("Listener must be removed from NetworkListenerEngine", engine.snapshotKeys().isEmpty())
        assertFalse("State must be removed from ifaceReportStates", nativeInterface.hasReportStateForTest(startWrapper))
        assertEquals(0, nativeInterface.reportStateCountForTest())
    }

    @Test
    fun nonProxyListenersUseIdentityFallbackWithoutCollidingOnEquals() = runBlocking {
        val engine = NetworkListenerEngine(
            registerCallback = { true },
            unregisterCallback = {},
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val nativeInterface = NativeInterface(engine)

        class AlwaysEqualListener : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) = Unit
            override fun updateNetworkPath(path: String?) = Unit
            override fun equals(other: Any?): Boolean = other is AlwaysEqualListener
            override fun hashCode(): Int = 7
        }

        val first = AlwaysEqualListener()
        val second = AlwaysEqualListener()
        assertEquals(nativeInterface.monitorKey(first), nativeInterface.monitorKey(first))
        assertNotEquals(nativeInterface.monitorKey(first), nativeInterface.monitorKey(second))

        nativeInterface.startDefaultInterfaceMonitor(first)
        nativeInterface.startDefaultInterfaceMonitor(second)
        assertEquals(2, engine.snapshotKeys().size)

        nativeInterface.closeDefaultInterfaceMonitor(first)
        assertEquals(1, engine.snapshotKeys().size)

        nativeInterface.closeDefaultInterfaceMonitor(second)
        assertTrue(engine.snapshotKeys().isEmpty())
    }

    @Test
    fun stopDoesNotUnregisterOrCrashActorWhenRegisterFellBack() = runBlocking {
        var registerCalls = 0
        var unregisterCalls = 0
        val engine = NetworkListenerEngine(
            registerCallback = {
                registerCalls++
                false
            },
            unregisterCallback = {
                unregisterCalls++
                error("unregister must not be called when callback was never registered")
            },
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val nativeInterface = NativeInterface(engine)

        val w1 = TestProxyFactory.newProxyWrapper(7)
        val w2 = TestProxyFactory.newProxyWrapper(7)
        nativeInterface.startDefaultInterfaceMonitor(w1)
        assertEquals(1, engine.snapshotKeys().size)

        nativeInterface.closeDefaultInterfaceMonitor(w2)
        assertEquals(0, unregisterCalls)
        assertTrue(engine.snapshotKeys().isEmpty())

        // Actor must remain alive for subsequent start/stop cycles.
        val w3 = TestProxyFactory.newProxyWrapper(8)
        nativeInterface.startDefaultInterfaceMonitor(w3)
        assertEquals(setOf<Any>("go-iface:8"), engine.snapshotKeys())
        nativeInterface.closeDefaultInterfaceMonitor(w3)
        assertEquals(2, registerCalls)
        assertEquals(0, unregisterCalls)
    }

    @Test
    fun laggingInterfaceProbeRetriesOffActorThreadWithoutBlockingNetworkUpdates() = runBlocking {
        val engine = NetworkListenerEngine(
            registerCallback = { true },
            unregisterCallback = {},
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val attempts = AtomicInteger(0)
        val delivered = CountDownLatch(1)
        val updates = CopyOnWriteArrayList<String>()
        val nativeInterface = NativeInterface(
            networkMonitor = engine,
            retryDispatcher = Dispatchers.Default,
            retryDelayMs = 20L,
            maxProbeAttempts = 5,
            interfaceProbe = {
                if (attempts.incrementAndGet() >= 3) {
                    NativeInterface.InterfaceSnapshot("wlan0", 12, false)
                } else {
                    null
                }
            },
        )
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                updates.add("$name:$index:$isExpensive")
                if (name == "wlan0") delivered.countDown()
            }

            override fun updateNetworkPath(path: String?) = Unit
        }

        nativeInterface.startDefaultInterfaceMonitor(listener)
        val net = stubNetwork()
        val beforePutNs = System.nanoTime()
        engine.put(net)
        val putElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - beforePutNs)

        assertTrue("put() must not block on retries (took ${putElapsedMs}ms)", putElapsedMs < 100L)
        assertTrue("Async retry must deliver wlan0", delivered.await(2, TimeUnit.SECONDS))
        assertEquals(listOf("wlan0:12:false"), updates)
        assertEquals(3, attempts.get())
        nativeInterface.closeDefaultInterfaceMonitor(listener)
    }

    @Test
    fun rejectedCoreUpdateIsRetriedAndOnlyAcceptedSnapshotsAreDeduplicated() {
        val network = stubNetwork()
        lateinit var report: (Network?) -> Unit
        val monitor = object : DefaultNetworkMonitor {
            override suspend fun start(key: Any, listener: (Network?) -> Unit) { report = listener }
            override suspend fun stop(key: Any) = Unit
        }
        val native = NativeInterface(
            networkMonitor = monitor,
            retryDispatcher = Dispatchers.Unconfined,
            retryDelayMs = 0,
            maxProbeAttempts = 3,
            interfaceProbe = { NativeInterface.InterfaceSnapshot("wlan0", 12, false) },
        )
        var attempts = 0
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                if (++attempts < 3) throw Exception("interface not ready")
                assertEquals("wlan0", name)
                assertEquals(12, index)
            }

            override fun updateNetworkPath(path: String?) = Unit
        }
        native.startDefaultInterfaceMonitor(listener)
        try {
            report(network)
            assertEquals(3, attempts)
            report(network)
            assertEquals(3, attempts)
        } finally {
            native.closeDefaultInterfaceMonitor(listener)
        }
    }

    @Test
    fun sameNetworkAddressChangeRequestsRecoveryOnceAfterDelivery() {
        val network = stubNetwork()
        lateinit var report: (Network?) -> Unit
        val monitor = object : DefaultNetworkMonitor {
            override suspend fun start(key: Any, listener: (Network?) -> Unit) { report = listener }
            override suspend fun stop(key: Any) = Unit
        }
        val events = mutableListOf<String>()
        var snapshot = NativeInterface.InterfaceSnapshot("wlan0", 12, false, listOf("192.0.2.1/24"))
        val native = NativeInterface(
            networkMonitor = monitor,
            interfaceProbe = { snapshot },
            onLinkAddressesChanged = { events.add("reset") },
        )
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                events.add("report")
            }
            override fun updateNetworkPath(path: String?) = Unit
        }
        native.startDefaultInterfaceMonitor(listener)
        try {
            report(network)
            snapshot = snapshot.copy(isExpensive = true)
            report(network)
            snapshot = snapshot.copy(addresses = listOf("192.0.2.2/24"))
            report(network)
            report(network)
            assertEquals(listOf("report", "report", "report", "reset"), events)
        } finally {
            native.closeDefaultInterfaceMonitor(listener)
        }
    }

    @Test
    fun dnsOnlyLinkChangeRefreshesCoreWithoutRequestingAddressRecovery() {
        val network = stubNetwork()
        lateinit var report: (Network?) -> Unit
        val monitor = object : DefaultNetworkMonitor {
            override suspend fun start(key: Any, listener: (Network?) -> Unit) { report = listener }
            override suspend fun stop(key: Any) = Unit
        }
        var snapshot = NativeInterface.InterfaceSnapshot("wlan0", 12, false)
        var reports = 0
        var resets = 0
        val native = NativeInterface(
            networkMonitor = monitor,
            interfaceProbe = { snapshot },
            onLinkAddressesChanged = { resets++ },
        )
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                reports++
            }
            override fun updateNetworkPath(path: String?) = Unit
        }
        native.startDefaultInterfaceMonitor(listener)
        try {
            report(network)
            snapshot = snapshot.copy(dnsServers = listOf("192.0.2.53", "192.0.2.54"))
            report(network)
            report(network)
            snapshot = snapshot.copy(dnsServers = snapshot.dnsServers.reversed())
            report(network)
            assertEquals(3, reports)
            assertEquals(0, resets)
        } finally {
            native.closeDefaultInterfaceMonitor(listener)
        }
    }

    @Test
    fun readyInterfacePopulatesSynchronouslyBeforeStartReturns() = runBlocking {
        val engine = NetworkListenerEngine(
            registerCallback = { true },
            unregisterCallback = {},
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val net = stubNetwork()
        engine.put(net)

        val updates = CopyOnWriteArrayList<String>()
        val nativeInterface = NativeInterface(
            networkMonitor = engine,
            retryDispatcher = Dispatchers.Default,
            retryDelayMs = 50L,
            maxProbeAttempts = 3,
            interfaceProbe = { NativeInterface.InterfaceSnapshot("rmnet0", 7, true) },
        )
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                updates.add("$name:$index:$isExpensive")
            }

            override fun updateNetworkPath(path: String?) = Unit
        }

        nativeInterface.startDefaultInterfaceMonitor(listener)
        assertEquals(listOf("rmnet0:7:true"), updates)
        nativeInterface.closeDefaultInterfaceMonitor(listener)
    }

    @Test
    fun lostOrCloseCancelsPendingRetryWithoutStaleCallback() = runBlocking {
        val engine = NetworkListenerEngine(
            registerCallback = { true },
            unregisterCallback = {},
            activeNetworkFallback = { null },
            elapsedRealtime = { 0L },
            describeNetwork = { "stub-net" },
            logInfo = {},
            logDebug = {},
            logWarn = {},
        )
        val attempts = AtomicInteger(0)
        val updates = CopyOnWriteArrayList<String>()
        val nativeInterface = NativeInterface(
            networkMonitor = engine,
            retryDispatcher = Dispatchers.Default,
            retryDelayMs = 40L,
            maxProbeAttempts = 5,
            interfaceProbe = {
                if (attempts.incrementAndGet() >= 3) {
                    NativeInterface.InterfaceSnapshot("wlan0", 5, false)
                } else {
                    null
                }
            },
        )
        val listener = object : InterfaceUpdateListener {
            override fun updateDefaultInterface(name: String?, index: Int, isExpensive: Boolean, isConstrained: Boolean) {
                updates.add("$name:$index")
            }

            override fun updateNetworkPath(path: String?) = Unit
        }

        nativeInterface.startDefaultInterfaceMonitor(listener)
        val net = stubNetwork()
        engine.put(net)
        engine.lost(net)
        Thread.sleep(180L)

        assertEquals(listOf(":-1"), updates)
        nativeInterface.closeDefaultInterfaceMonitor(listener)
    }
}
