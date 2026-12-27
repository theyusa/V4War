package io.nekohasekai.sagernet.bg

import android.net.Network
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import androidx.annotation.RequiresApi
import io.nekohasekai.sagernet.diagnostics.DiagnosticHttp3Verdict
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeTargets
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import io.nekohasekai.sagernet.ktx.app
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** A fresh platform HTTP engine bound to the verified VPN, with no persistent cache or redirect. */
@RequiresApi(35)
internal object DiagnosticHttp3Probe {
    fun run(network: Network, shouldStop: () -> Boolean): DiagnosticProbeResult = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        var engine: HttpEngine? = null
        var request: UrlRequest? = null
        var attempted = false
        val completion = CompletableDeferred<DiagnosticProbeResult>()
        val rejected = AtomicReference<DiagnosticProbeResult?>(null)
        fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, message, attempted)
        var verdict = try {
            val client = HttpEngine.Builder(app)
                .setEnableQuic(true).setEnableHttp2(true)
                .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0)
                .addQuicHint(DiagnosticProbeTargets.VPN_DNS_HOST, 443, 443).build()
            engine = client
            val callback = object : UrlRequest.Callback {
                override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                    rejected.set(DiagnosticProbeResult(DiagnosticStatus.FAIL, "HTTP/3 endpoint returned a redirect", true))
                    request.cancel()
                }
                override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                    if (info.httpStatusCode != 204 || info.wasCached()) {
                        rejected.set(if (info.wasCached()) DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "Cached HTTP response", true)
                            else DiagnosticHttp3Verdict.response(info.httpStatusCode, info.negotiatedProtocol))
                        request.cancel()
                    } else request.read(ByteBuffer.allocateDirect(1024))
                }
                override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                    if (byteBuffer.position() > 0) {
                        rejected.set(DiagnosticProbeResult(DiagnosticStatus.FAIL, "Unexpected response body for HTTP 204", true))
                        request.cancel()
                    } else { byteBuffer.clear(); request.read(byteBuffer) }
                }
                override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                    completion.complete(rejected.get() ?: DiagnosticHttp3Verdict.response(info.httpStatusCode, info.negotiatedProtocol))
                }
                override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                    completion.complete(rejected.get() ?: DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "HTTP/3 request failed before protocol verification", true))
                }
                override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                    completion.complete(rejected.get() ?: DiagnosticProbeResult(DiagnosticStatus.CANCELLED, "HTTP/3 request cancelled", true))
                }
            }
            val call = client.newUrlRequestBuilder(DiagnosticProbeTargets.VPN_HTTPS, executor, callback)
                .bindToNetwork(network).setCacheDisabled(true).setHttpMethod("GET").build()
            request = call
            if (shouldStop()) result(DiagnosticStatus.CANCELLED, "HTTP/3 probe cancelled before start") else {
                call.start()
                attempted = true
                val end = android.os.SystemClock.elapsedRealtime() + 10_000L
                var observed: DiagnosticProbeResult? = null
                while (observed == null && !shouldStop() && android.os.SystemClock.elapsedRealtime() < end) {
                    observed = withTimeoutOrNull(200L) { completion.await() }
                }
                if (shouldStop()) result(DiagnosticStatus.CANCELLED, "HTTP/3 probe cancelled") else if (observed != null) observed
                else result(DiagnosticStatus.TIMEOUT, "HTTP/3 request timed out")
            }
        } catch (_: Exception) { result(DiagnosticStatus.INCONCLUSIVE, "Platform HTTP/3 probe unavailable") }
        catch (_: LinkageError) { result(DiagnosticStatus.BLOCKED, "Platform HTTP engine unavailable") }
        finally {
            if (request != null && attempted && !completion.isCompleted) {
                runCatching { request?.cancel() }
                withTimeoutOrNull(5_000L) { completion.await() }
            }
        }
        try { engine?.shutdown() } catch (_: Exception) { verdict = result(DiagnosticStatus.INCONCLUSIVE, "HTTP engine cleanup could not be verified") }
        catch (_: LinkageError) { verdict = result(DiagnosticStatus.INCONCLUSIVE, "HTTP engine cleanup backend unavailable") }
        finally { executor.shutdown() }
        verdict
    }
}
