package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import android.net.Network
import androidx.annotation.DrawableRes
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException

enum class ConnectivityCategory {
    AI,
    STREAMING,
    SOCIAL,
    DEVELOPER,
    WEB, CDN, DNS, PROTOCOL,
}

enum class ConnectivityStatus {
    PENDING,
    TESTING,
    AVAILABLE,
    PARTIAL,
    BLOCKED,
    ERROR,
}

data class ServiceProbeSpec(
    val id: String,
    val name: String,
    val category: ConnectivityCategory,
    val probeType: ProbeKind,
    val url: String,
    val restrictedRegions: Set<String> = emptySet(),
    val secondaryUrl: String? = null,
    val tcpHost: String? = null,
    val tcpPort: Int = 443,
    @DrawableRes val iconRes: Int = 0,
    val adaptDarkTint: Boolean = false,
) {
    // Keep existing profile preferences and historical service reports readable.
    val profileId: String get() = when (id) {
        "openai" -> "chatgpt"
        "youtube" -> "youtube_premium"
        "google" -> "google_search"
        else -> id
    }

    enum class ProbeKind {
        CF_TRACE,
        HTTP_GET,
        NETFLIX,
        TELEGRAM,
        DIAGNOSTIC,
    }
}

data class ServiceProbeResult(
    val spec: ServiceProbeSpec,
    val status: ConnectivityStatus = ConnectivityStatus.PENDING,
    val region: String = "",
    val rttMs: Long = 0,
    val detail: String = "",
    val trace: WebTrace? = null,
    val samples: List<ProbeSample> = emptyList(),
)

object ConnectivityChecker {
    const val DISCORD_WEB = "https://discord.com/"

    private val aiRestricted = setOf("CN", "HK", "MO", "RU", "BY", "IR", "KP", "SY", "CU")
    private val grokRestricted = setOf("CN", "HK", "MO", "RU", "BY", "IR", "KP")

    val SERVICES = listOf(
        // AI
        ServiceProbeSpec("openai", "ChatGPT / OpenAI", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.CF_TRACE, "https://chatgpt.com/cdn-cgi/trace", restrictedRegions = aiRestricted, iconRes = R.drawable.ic_platform_chatgpt),
        ServiceProbeSpec("claude", "Claude (Anthropic)", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.CF_TRACE, "https://claude.ai/cdn-cgi/trace", restrictedRegions = aiRestricted, iconRes = R.drawable.ic_platform_claude),
        ServiceProbeSpec("gemini", "Google Gemini", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://gemini.google.com/", iconRes = R.drawable.ic_platform_gemini),
        ServiceProbeSpec("copilot", "Microsoft Copilot", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://copilot.microsoft.com/", iconRes = R.drawable.ic_service_copilot),
        ServiceProbeSpec("grok", "Grok (xAI)", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.CF_TRACE, "https://api.x.ai/cdn-cgi/trace", restrictedRegions = grokRestricted, iconRes = R.drawable.ic_platform_grok, adaptDarkTint = true),
        ServiceProbeSpec("perplexity", "Perplexity AI", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.CF_TRACE, "https://www.perplexity.ai/cdn-cgi/trace", restrictedRegions = setOf("CN", "KP", "IR"), iconRes = R.drawable.ic_platform_perplexity),
        ServiceProbeSpec("openrouter", "OpenRouter", ConnectivityCategory.AI, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://openrouter.ai/", iconRes = R.drawable.ic_platform_openrouter),

        // Streaming
        ServiceProbeSpec("netflix", "Netflix", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.NETFLIX, "https://www.netflix.com/", secondaryUrl = "https://www.netflix.com/login", iconRes = R.drawable.ic_platform_netflix),
        ServiceProbeSpec("youtube", "YouTube", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.youtube.com/premium", iconRes = R.drawable.ic_platform_youtube),
        ServiceProbeSpec("disney", "Disney+", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.disneyplus.com/", iconRes = R.drawable.ic_platform_disney),
        ServiceProbeSpec("prime_video", "Prime Video", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.primevideo.com/", iconRes = R.drawable.ic_service_prime_video, adaptDarkTint = true),
        ServiceProbeSpec("spotify", "Spotify", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://open.spotify.com/", iconRes = R.drawable.ic_platform_spotify),
        ServiceProbeSpec("twitch", "Twitch", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.twitch.tv/", iconRes = R.drawable.ic_platform_twitch),
        ServiceProbeSpec("tiktok", "TikTok", ConnectivityCategory.STREAMING, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.tiktok.com/", iconRes = R.drawable.ic_platform_tiktok),

        // Social
        ServiceProbeSpec("telegram", "Telegram", ConnectivityCategory.SOCIAL, ServiceProbeSpec.ProbeKind.TELEGRAM, "https://t.me/", tcpHost = "91.108.56.100", tcpPort = 443, iconRes = R.drawable.ic_platform_telegram),
        ServiceProbeSpec("discord", "Discord", ConnectivityCategory.SOCIAL, ServiceProbeSpec.ProbeKind.HTTP_GET, DISCORD_WEB, iconRes = R.drawable.ic_platform_discord),
        ServiceProbeSpec("x_twitter", "X (Twitter)", ConnectivityCategory.SOCIAL, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://x.com/", iconRes = R.drawable.ic_platform_x, adaptDarkTint = true),
        ServiceProbeSpec("reddit", "Reddit", ConnectivityCategory.SOCIAL, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.reddit.com/", iconRes = R.drawable.ic_platform_reddit),

        // Developer
        ServiceProbeSpec("google", "Google", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.google.com/generate_204", iconRes = R.drawable.ic_platform_google),
        ServiceProbeSpec("github", "GitHub", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://github.com/", iconRes = R.drawable.ic_platform_github),
        ServiceProbeSpec("cloudflare", "Cloudflare", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.CF_TRACE, "https://www.cloudflare.com/cdn-cgi/trace", iconRes = R.drawable.ic_platform_cloudflare),
        ServiceProbeSpec("docker", "Docker Hub", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://hub.docker.com/", iconRes = R.drawable.ic_platform_docker),
        ServiceProbeSpec("npm", "npm Registry", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://registry.npmjs.org/", iconRes = R.drawable.ic_platform_npm),
        ServiceProbeSpec("steam", "Steam", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://store.steampowered.com/", iconRes = R.drawable.ic_service_steam, adaptDarkTint = true),
        ServiceProbeSpec("wikipedia", "Wikipedia", ConnectivityCategory.DEVELOPER, ServiceProbeSpec.ProbeKind.HTTP_GET, "https://www.wikipedia.org/", iconRes = R.drawable.ic_platform_wikipedia, adaptDarkTint = true),
    )

    fun runChecks(
        specs: List<ServiceProbeSpec>,
        viaProxy: Boolean,
        connectivity: ConnectivityManager?,
    ): Flow<ServiceProbeResult> = channelFlow {
        val physical = if (!viaProxy) IpLookupEngine.findPhysicalNetwork(connectivity) else null
        val unavailable = when {
            viaProxy && !DataStore.serviceState.connected -> R.string.reach_offline
            !viaProxy && DataStore.killSwitch -> R.string.reach_blocked
            !viaProxy && physical == null -> R.string.reach_network
            else -> null
        }
        if (unavailable != null) {
            val reason = app.getString(unavailable)
            specs.forEach { send(ServiceProbeResult(it, ConnectivityStatus.ERROR, detail = reason)) }
            return@channelFlow
        }
        val client = buildClient(viaProxy, physical)
        val sem = Semaphore(4)
        coroutineScope {
            specs.map { spec ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        send(ServiceProbeResult(spec, ConnectivityStatus.TESTING))
                        val result = checkSingle(spec, client, viaProxy, physical)
                        send(result)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun checkSingle(
        spec: ServiceProbeSpec,
        client: OkHttpClient,
        viaProxy: Boolean,
        physical: Network?,
    ): ServiceProbeResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val trace = WebTraceListener(viaProxy)
        val measured = client.newBuilder().eventListener(trace).build()
        val result = when (spec.probeType) {
            ServiceProbeSpec.ProbeKind.CF_TRACE -> probeCfTrace(spec, measured, startNs)
            ServiceProbeSpec.ProbeKind.HTTP_GET -> probeHttpGet(spec, measured, startNs)
            ServiceProbeSpec.ProbeKind.NETFLIX -> probeNetflix(spec, measured, startNs)
            ServiceProbeSpec.ProbeKind.TELEGRAM -> probeTelegram(spec, measured, viaProxy, physical, startNs)
            ServiceProbeSpec.ProbeKind.DIAGNOSTIC -> return@withContext NetworkChecks.check(spec, client, physical)
        }
        result.copy(trace = trace.snapshot())
    }

    private suspend fun probeCfTrace(spec: ServiceProbeSpec, client: OkHttpClient, startNs: Long): ServiceProbeResult {
        return try {
            val req = Request.Builder().url(spec.url).header("User-Agent", appUserAgent()).build()
            client.newCall(req).executeCancellable { resp ->
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                val body = resp.body?.string().orEmpty()
                val loc = parseTraceLoc(body)
                when {
                    !resp.isSuccessful -> ServiceProbeResult(spec, httpStatus(spec, resp.code), loc, rtt, "HTTP ${resp.code}")
                    loc.isNotBlank() && spec.restrictedRegions.contains(loc.uppercase()) ->
                        ServiceProbeResult(spec, ConnectivityStatus.PARTIAL, loc, rtt, "Region restricted ($loc)")
                    else -> ServiceProbeResult(spec, ConnectivityStatus.AVAILABLE, loc, rtt, "HTTP ${resp.code}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            ServiceProbeResult(spec, ConnectivityStatus.ERROR, "", rtt, e.message ?: "Connection failed")
        }
    }

    internal fun httpStatus(spec: ServiceProbeSpec, code: Int): ConnectivityStatus = when {
        code in 200..299 -> ConnectivityStatus.AVAILABLE
        code == 403 && spec.id == "reddit" -> ConnectivityStatus.PARTIAL
        code == 403 || code == 451 -> ConnectivityStatus.BLOCKED
        code in 500..599 -> ConnectivityStatus.ERROR
        else -> ConnectivityStatus.PARTIAL
    }

    internal suspend fun probeHttpGet(spec: ServiceProbeSpec, client: OkHttpClient, startNs: Long): ServiceProbeResult {
        return try {
            val req = Request.Builder()
                .url(spec.url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")
                .header("Upgrade-Insecure-Requests", "1")
                .build()
            client.newCall(req).executeCancellable { resp ->
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                val code = resp.code
                val finalUrl = resp.request.url.toString()
                val body = runCatching {
                    resp.body?.source()?.let { source ->
                        source.request(32_000)
                        val count = minOf(source.buffer.size, 32_000L)
                        source.buffer.clone().readString(count, Charsets.UTF_8)
                    }.orEmpty()
                }.getOrDefault("")

                val status = when {
                    spec.id == "discord" && (resp.request.url.scheme != "https" ||
                        resp.request.url.host !in setOf("discord.com", "www.discord.com")) -> ConnectivityStatus.PARTIAL
                    spec.id == "discord" && code in 300..399 -> ConnectivityStatus.PARTIAL
                    else -> httpStatus(spec, code)
                }

                var region = ""
                if (spec.id == "youtube") {
                    val m = Regex(""""GL"\s*:\s*"([A-Z]{2})"""").find(body)
                        ?: Regex(""""countryCode"\s*:\s*"([A-Z]{2})"""").find(body)
                    region = m?.groupValues?.getOrNull(1).orEmpty()
                } else if (finalUrl.contains("unsupportedcountry", ignoreCase = true) ||
                    body.contains("not available in your country", ignoreCase = true)
                ) {
                    return@executeCancellable ServiceProbeResult(spec, ConnectivityStatus.PARTIAL, region, rtt, "Region restricted")
                }

                ServiceProbeResult(spec, status, region, rtt, "HTTP $code")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            ServiceProbeResult(spec, ConnectivityStatus.ERROR, "", rtt, e.message ?: "Connection failed")
        }
    }

    // Android title pages redirect to intent:// even when the site is reachable.
    // Probe the web entry points only. This does not establish playback or catalog rights.
    internal suspend fun probeNetflix(spec: ServiceProbeSpec, client: OkHttpClient, startNs: Long): ServiceProbeResult {
        fun elapsed() = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
        suspend fun check(url: String): ServiceProbeResult {
            val request = Request.Builder().url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            return client.newCall(request).executeCancellable { response ->
                val target = response.request.url
                if (!target.isHttps || (target.host != "netflix.com" && !target.host.endsWith(".netflix.com"))) {
                    return@executeCancellable ServiceProbeResult(
                        spec, ConnectivityStatus.ERROR, "", elapsed(), "Unexpected redirect"
                    )
                }
                val region = Regex("""^/([a-z]{2})(?:-[a-z]{2})?(?:/|$)""", RegexOption.IGNORE_CASE)
                    .find(target.encodedPath)?.groupValues?.get(1)?.uppercase().orEmpty()
                val status = when {
                    response.code == 451 || response.code == 403 -> ConnectivityStatus.BLOCKED
                    target.encodedPath.contains("unsupportedcountry", ignoreCase = true) -> ConnectivityStatus.PARTIAL
                    response.isSuccessful -> ConnectivityStatus.AVAILABLE
                    else -> ConnectivityStatus.ERROR
                }
                ServiceProbeResult(spec, status, region, elapsed(), "HTTP ${response.code}")
            }
        }
        return try {
            val first = check(spec.url)
            val fallback = spec.secondaryUrl
            if (fallback == null || first.status == ConnectivityStatus.AVAILABLE ||
                first.status == ConnectivityStatus.PARTIAL) return first
            val second = check(fallback)
            // Only report a block if both web endpoints explicitly deny access.
            if (second.status == ConnectivityStatus.BLOCKED && first.status != ConnectivityStatus.BLOCKED) first else second
        } catch (e: java.io.IOException) {
            currentCoroutineContext().ensureActive()
            ServiceProbeResult(spec, ConnectivityStatus.ERROR, "", elapsed(), e.message ?: "Connection failed")
        }
    }

    private suspend fun probeTelegram(
        spec: ServiceProbeSpec,
        client: OkHttpClient,
        viaProxy: Boolean,
        physical: Network?,
        startNs: Long,
    ): ServiceProbeResult {
        val httpRes = probeHttpGet(spec, client, startNs)
        if (httpRes.status == ConnectivityStatus.AVAILABLE) return httpRes
        val tcpHost = spec.tcpHost ?: return httpRes
        if (!viaProxy && !DataStore.killSwitch) {
            try {
                (physical?.socketFactory?.createSocket() ?: Socket()).use { socket ->
                    withImmediateCancel(onCancel = { socket.close() }) {
                        val resolved = physical?.getAllByName(tcpHost)?.firstOrNull()
                        val target = if (resolved != null) InetSocketAddress(resolved, spec.tcpPort)
                        else InetSocketAddress(tcpHost, spec.tcpPort)
                        socket.connect(target, 4000)
                    }
                }
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                return ServiceProbeResult(spec, ConnectivityStatus.AVAILABLE, "", rtt, "DC TCP reachable")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                currentCoroutineContext().ensureActive()
            }
        }
        return httpRes
    }

    fun parseTraceLoc(body: String): String {
        for (line in body.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("loc=")) {
                return trimmed.substringAfter("loc=").trim()
            }
        }
        return ""
    }

    private fun buildClient(viaProxy: Boolean, physical: Network?): OkHttpClient {
        // newHttpClient also binds to the VPN network when the mixed inbound is disabled.
        if (viaProxy) {
            val client = newHttpClient(viaProxy = true, timeoutSeconds = 10)
            check(DataStore.serviceState.connected) { app.getString(R.string.reach_offline) }
            return client
        }
        val base = newHttpClient(viaProxy = false, timeoutSeconds = 10)
        requireNotNull(physical)
        return base.newBuilder()
            .proxy(java.net.Proxy.NO_PROXY)
            .socketFactory(physical.socketFactory)
            .dns(
                Dns { host ->
                    val addrs = runCatching { physical.getAllByName(host).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("Unable to resolve $host on physical network")
                },
            )
            .build()
    }
}
