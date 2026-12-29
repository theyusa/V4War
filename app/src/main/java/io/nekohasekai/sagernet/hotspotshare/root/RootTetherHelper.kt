package io.nekohasekai.sagernet.hotspotshare.root

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.nekohasekai.sagernet.hotspotshare.shizuku.ShellContextHelper
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Standalone `app_process` entrypoint invoked under root (`su`) by RootBackend
 * to automatically start or stop Wi-Fi, USB (RNDIS/NCM), Ethernet, or Bluetooth tethering
 * via AOSP TetheringManager (with WifiManager / ConnectivityManager fallbacks).
 *
 * Usage: CLASSPATH=<apkPath> /system/bin/app_process /system/bin io.nekohasekai.sagernet.hotspotshare.root.RootTetherHelper start|stop [wifi|usb|ncm|ethernet|bluetooth]
 */
object RootTetherHelper {

    private const val TETHERING_WIFI = 0
    private const val TETHERING_USB = 1
    private const val TETHERING_BLUETOOTH = 2
    private const val TETHERING_NCM = 4
    private const val TETHERING_ETHERNET = 5
    private const val START_TIMEOUT_SEC = 15L

    @JvmStatic
    fun main(args: Array<String>) {
        val action = args.getOrNull(0)?.lowercase() ?: "start"
        val channel = args.getOrNull(1)?.lowercase() ?: "wifi"
        val type = parseChannelType(channel)
        val code = runCatching {
            if (Looper.getMainLooper() == null) {
                @Suppress("DEPRECATION")
                Looper.prepareMainLooper()
            }
            exemptHiddenApis()
            val ctx = ShellContextHelper.createShellContext()
            when (action) {
                "start" -> if (startTethering(ctx, type)) 0 else 1
                "stop" -> {
                    stopTethering(ctx, type)
                    0
                }
                else -> 2
            }
        }.getOrElse { err ->
            System.err.println("RootTetherHelper failed: ${err.message}")
            err.printStackTrace(System.err)
            1
        }
        exitProcess(code)
    }

    private fun parseChannelType(channel: String): Int = when (channel) {
        "wifi", "hotspot", "0" -> TETHERING_WIFI
        "usb", "rndis", "1" -> TETHERING_USB
        "bluetooth", "bt", "2" -> TETHERING_BLUETOOTH
        "ncm", "4" -> TETHERING_NCM
        "ethernet", "eth", "5" -> TETHERING_ETHERNET
        else -> channel.toIntOrNull() ?: TETHERING_WIFI
    }

    private fun exemptHiddenApis() {
        runCatching {
            val vmRuntime = Class.forName("dalvik.system.VMRuntime")
            val runtime = vmRuntime.getMethod("getRuntime").invoke(null)
            vmRuntime.getMethod("setHiddenApiExemptions", Array<String>::class.java)
                .invoke(runtime, arrayOf("L"))
        }
    }

    private fun startTethering(ctx: Context, type: Int): Boolean {
        val tm = getTetheringManager(ctx)
        if (tm != null) {
            ShellContextHelper.injectContextIntoTetheringManager(tm, ctx)
            if (startViaTetheringRequest(tm, type, exempt = true)) return true
            if (startViaTetheringRequest(tm, type, exempt = false)) return true
            if (type == TETHERING_USB) {
                if (startViaTetheringRequest(tm, TETHERING_NCM, exempt = true)) return true
                if (startViaTetheringRequest(tm, TETHERING_NCM, exempt = false)) return true
            } else if (type == TETHERING_NCM) {
                if (startViaTetheringRequest(tm, TETHERING_USB, exempt = true)) return true
                if (startViaTetheringRequest(tm, TETHERING_USB, exempt = false)) return true
            }
        }
        return when (type) {
            TETHERING_WIFI -> startViaWifiManager(ctx)
            TETHERING_USB, TETHERING_NCM -> setUsbTetheringViaConnectivityManager(ctx, true)
            else -> false
        }
    }

    private fun stopTethering(ctx: Context, type: Int) {
        val tm = getTetheringManager(ctx)
        if (tm != null) {
            ShellContextHelper.injectContextIntoTetheringManager(tm, ctx)
            invokeStop(tm, type)
            if (type == TETHERING_USB) invokeStop(tm, TETHERING_NCM)
            if (type == TETHERING_NCM) invokeStop(tm, TETHERING_USB)
        }
        when (type) {
            TETHERING_WIFI -> runCatching {
                val wm = ctx.getSystemService(Context.WIFI_SERVICE)
                wm?.javaClass?.getMethod("stopSoftAp")?.invoke(wm)
            }
            TETHERING_USB, TETHERING_NCM -> setUsbTetheringViaConnectivityManager(ctx, false)
        }
    }

    private fun invokeStop(tm: Any, type: Int) {
        runCatching {
            tm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
                .invoke(tm, type)
        }
    }

    private fun setUsbTetheringViaConnectivityManager(ctx: Context, enable: Boolean): Boolean {
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) ?: return false
            val res = cm.javaClass.getMethod("setUsbTethering", Boolean::class.javaPrimitiveType)
                .invoke(cm, enable) as? Int
            res == 0
        }.getOrDefault(false)
    }

    private fun getTetheringManager(ctx: Context): Any? {
        runCatching { ctx.getSystemService("tethering") }.getOrNull()?.let { return it }
        return runCatching {
            val gss = Context::class.java.getMethod("getSystemService", Class::class.java)
            gss.invoke(ctx, Class.forName("android.net.TetheringManager"))
        }.getOrNull()
    }

    private fun startViaTetheringRequest(tm: Any, type: Int, exempt: Boolean): Boolean {
        return runCatching {
            val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType)
                .newInstance(type)
            if (exempt) {
                runCatching {
                    builderClass.getDeclaredMethod("setExemptFromEntitlementCheck", Boolean::class.javaPrimitiveType)
                        .invoke(builder, true)
                }
                runCatching {
                    builderClass.getDeclaredMethod("setShouldShowEntitlementUi", Boolean::class.javaPrimitiveType)
                        .invoke(builder, false)
                }
            }
            val request = builderClass.getMethod("build").invoke(builder) ?: return false

            val latch = CountDownLatch(1)
            val ok = AtomicBoolean(false)
            val cbClass = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val cbProxy = Proxy.newProxyInstance(
                cbClass.classLoader,
                arrayOf(cbClass),
            ) { _, method, _ ->
                when (method.name) {
                    "onTetheringStarted" -> {
                        ok.set(true)
                        latch.countDown()
                    }
                    "onTetheringFailed" -> {
                        latch.countDown()
                    }
                }
                null
            }

            val mainHandler = Handler(Looper.getMainLooper())
            val executor = Executor { cmd -> mainHandler.post(cmd) }
            tm.javaClass.getMethod(
                "startTethering",
                Class.forName("android.net.TetheringManager\$TetheringRequest"),
                Executor::class.java,
                cbClass,
            ).invoke(tm, request, executor, cbProxy)

            latch.await(START_TIMEOUT_SEC, TimeUnit.SECONDS) && ok.get()
        }.getOrDefault(false)
    }

    private fun startViaWifiManager(ctx: Context): Boolean {
        return runCatching {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) ?: return false
            val configClass = Class.forName("android.net.wifi.SoftApConfiguration")
            val method = wm.javaClass.getMethod("startTetheredHotspot", configClass)
            method.invoke(wm, null) as? Boolean ?: false
        }.getOrDefault(false)
    }
}
