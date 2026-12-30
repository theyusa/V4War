package io.nekohasekai.sagernet.group

import androidx.core.net.toUri
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.SubHttpVersion
import io.nekohasekai.sagernet.database.SubUserInfo
import io.nekohasekai.sagernet.ktx.HttpGetOptions
import io.nekohasekai.sagernet.ktx.HttpGetResponse
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.httpGet
import io.nekohasekai.sagernet.ktx.readableMessage
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date

/** GroupUpdater::fetch (GroupUpdater.cpp:448-463), plus the Android `content://` subscription URLs. */
object SubscriptionFetch {

    /** kMaxSubscriptionBytes (GroupUpdater.cpp:24). */
    const val MAX_BYTES = 64L * 1024 * 1024

    /**
     * [error] is null on success; [subInfo] is what the headers and the body's head said ([SubscriptionMetadata]);
     * [routing] is the trimmed `routing` header (GroupUpdater.cpp fetch), "" when absent.
     */
    class Result(
        @JvmField val body: String,
        @JvmField val subInfo: SubUserInfo,
        @JvmField val error: String?,
        @JvmField val routing: String = "",
        @JvmField val hwid: HwidAnswer = HwidAnswer(),
        @JvmField val zipEntries: List<ZipConfigExtractor.Entry> = emptyList(),
    )

    /** HwidAnswer (GroupUpdater.hpp): what the panel said about this device's ID. */
    class HwidAnswer(
        @JvmField val active: Boolean = false,
        @JvmField val notSupported: Boolean = false,
        @JvmField val limitReached: Boolean = false,
        @JvmField val blocked: Boolean = false,
        @JvmField val status: Int = 0,
    ) {
        /** The panel serves only clients that send their HWID. */
        fun required(): Boolean = notSupported || (active && status in 400..499)

        /** The body is a placeholder or an error, never the subscription. */
        fun refused(): Boolean = required() || limitReached || blocked
    }

    fun fetch(url: String, rawName: String, identity: RequestIdentity): Result {
        // ImportUrl names the request by its URL, whose userinfo is the Basic auth credential.
        val name = withoutUrls(withoutUserInfo(rawName), url)
        Logs.i(">>>>>>>> " + app.getString(R.string.subs_requesting, name))
        val result = if (url.startsWith("content://", ignoreCase = true)) readContent(url) else request(url, identity)
        if (result.error != null) {
            val reason = withoutUrls(result.error, url)
            Logs.w("<<<<<<<< " + app.getString(R.string.subs_request_error, name, reason))
            return Result("", SubUserInfo(), reason, hwid = result.hwid)
        }
        Logs.i("<<<<<<<< " + app.getString(R.string.subs_request_finished, name))
        if (result.subInfo.serverInterval > 0) {
            Logs.i(app.getString(R.string.subs_server_interval, result.subInfo.serverInterval))
        }
        if (result.subInfo.refill > 0) {
            val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result.subInfo.refill * 1000))
            Logs.i(app.getString(R.string.subs_traffic_resets_log, name, date))
        }
        return result
    }

    private val URL = Regex("""[A-Za-z][A-Za-z0-9+.\-]*://[^\s"'<>]+""")

    private val USER_INFO = Regex("""([A-Za-z][A-Za-z0-9+.\-]*://)[^/?#\s]*@""")

    private fun withoutUserInfo(text: String): String = USER_INFO.replace(text, "$1")

    /** withoutUrls (GroupUpdater.cpp): an HTTP error text can embed the request or redirect URL, and with it the subscription token. */
    private fun withoutUrls(text: String, url: String): String {
        fun hostOf(u: String): String = runCatching { u.toUri().host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "\u2026"
        var redacted = text
        if (url.isNotEmpty()) redacted = redacted.replace(url, hostOf(url))
        return URL.replace(redacted) { hostOf(it.value) }
    }

    internal fun shadowTlsDocument(url: String, identity: RequestIdentity): String? {
        val compatible = RequestIdentity("HiddifyNext/4.0.0 ${identity.userAgent}", identity.sendHwid,
            identity.device, identity.tlsVersion, identity.httpVersion)
        val response = request(url, compatible)
        return response.body.takeIf { response.error == null && !response.hwid.refused() && it.trimStart().startsWith("{") }
    }

    private fun request(url: String, identity: RequestIdentity): Result {
        val response = httpGet(
            url,
            HttpGetOptions(
                userAgent = identity.userAgent,
                headers = identity.headers(),
                maxBytes = MAX_BYTES,
                tlsVersion = identity.tlsVersion,
                http2 = identity.httpVersion != SubHttpVersion.HTTP11,
            ),
        )
        val hwid = hwidAnswerOf(response)
        if (!response.ok) {
            return Result("", SubUserInfo(), response.error, hwid = hwid)
        }
        if (ZipConfigExtractor.isZip(response.data)) {
            val extracted = ZipConfigExtractor.extract(response.data)
            if (extracted.error != null) {
                return Result("", SubUserInfo(), extracted.error, hwid = hwid)
            }
            return Result(
                "",
                SubscriptionMetadata.read(response::header, ""),
                null,
                response.header(SubscriptionRoute.HEADER).trim(),
                hwid = hwid,
                zipEntries = extracted.entries,
            )
        }
        val body = String(response.data, Charsets.UTF_8)
        return Result(
            body, SubscriptionMetadata.read(response::header, body), null, response.header(SubscriptionRoute.HEADER).trim(),
            hwid = hwid,
        )
    }

    /** hwidAnswerOf (GroupUpdater.cpp). */
    internal fun hwidAnswerOf(response: HttpGetResponse): HwidAnswer {
        fun flag(name: String) = response.header(name).trim().equals("true", ignoreCase = true)
        var notSupported = flag("x-hwid-not-supported")
        var limitReached = flag("x-hwid-max-devices-reached")
        // PasarGuard sends no x-hwid headers, only these 403 texts.
        if (response.status == 403) {
            val text = String(response.data, 0, minOf(4096, response.data.size), Charsets.UTF_8)
            notSupported = notSupported || text.contains("HWID header required")
            limitReached = limitReached || text.contains("Device limit reached")
        }
        return HwidAnswer(flag("x-hwid-active"), notSupported, limitReached, flag("x-hwid-blocked"), response.status)
    }

    private fun readContent(url: String): Result = try {
        val input = app.contentResolver.openInputStream(url.toUri()) ?: error("cannot open $url")
        val out = ByteArrayOutputStream()
        input.use {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_BYTES) error(app.getString(R.string.subs_response_too_large, MAX_BYTES / (1024 * 1024)))
            }
        }
        val rawBytes = out.toByteArray()
        if (ZipConfigExtractor.isZip(rawBytes)) {
            val extracted = ZipConfigExtractor.extract(rawBytes)
            if (extracted.error != null) {
                Result("", SubUserInfo(), extracted.error)
            } else {
                Result("", SubscriptionMetadata.read({ "" }, ""), null, zipEntries = extracted.entries)
            }
        } else {
            val body = String(rawBytes, Charsets.UTF_8)
            Result(body, SubscriptionMetadata.read({ "" }, body), null)
        }
    } catch (e: Exception) {
        Result("", SubUserInfo(), e.readableMessage)
    }
}
