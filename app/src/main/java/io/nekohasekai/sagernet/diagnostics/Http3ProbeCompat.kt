package io.nekohasekai.sagernet.diagnostics

/**
 * Selects the HTTP/3 probe strategy across Android API levels:
 * - API 35+: platform `android.net.http.HttpEngine` (native QUIC/HTTP3).
 * - API 33–34: sing-box core QUIC/HTTP3 probe fallback (avoids skipping HTTP/3 diagnostics on Android 13–14).
 * - Below API 33: unsupported for platform engine; core fallback available when core is running.
 */
object Http3ProbeCompat {

    enum class Engine {
        PLATFORM_HTTP_ENGINE,
        CORE_QUIC_FALLBACK,
        UNAVAILABLE,
    }

    fun selectEngine(apiLevel: Int, coreAvailable: Boolean): Engine = when {
        apiLevel >= 35 -> Engine.PLATFORM_HTTP_ENGINE
        apiLevel in 33..34 && coreAvailable -> Engine.CORE_QUIC_FALLBACK
        coreAvailable -> Engine.CORE_QUIC_FALLBACK
        else -> Engine.UNAVAILABLE
    }

    fun supportsHttp3(apiLevel: Int, coreAvailable: Boolean): Boolean =
        selectEngine(apiLevel, coreAvailable) != Engine.UNAVAILABLE
}
