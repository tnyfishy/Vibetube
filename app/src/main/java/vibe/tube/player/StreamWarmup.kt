package vibe.tube.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import vibe.tube.network.await
import vibe.tube.youtube.player.ClientUserAgents
import vibe.tube.youtube.player.MediaPlan
import vibe.tube.youtube.player.PlanKind
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.StreamDenialClassifier
import vibe.tube.youtube.player.StreamFormat
import vibe.tube.youtube.player.StreamRequestHeaders
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Performs lightweight connection + TLS/QUIC + init-byte warm-up against resolved `googlevideo.com`
 * CDN hosts (via Cronet when available, matching PureTuber's `preConnect`, and via OkHttp for SABR
 * or Cronet fallback) so playback starts without a cold handshake.
 */
object StreamWarmup {
    private const val WARMUP_TIMEOUT_MS = 2_500L
    private const val MAX_INIT_PREFETCH_BYTES = 1024L

    suspend fun warm(
        http: OkHttpClient,
        media: ResolvedMedia,
        plan: MediaPlan,
        cronetEngine: CronetEngine? = CronetSupport.engineOrNull(),
    ) {
        if (media.isLive) return
        val prerollActive = media.prerollDeadlineMs > 0L && System.currentTimeMillis() < media.prerollDeadlineMs
        when (plan.kind) {
            PlanKind.Adaptive -> {
                for (format in listOfNotNull(plan.video, plan.audio)) {
                    if (prerollActive) warmHost(http, format.url, media, cronetEngine)
                    else warmFormat(http, format, media, cronetEngine)
                }
            }
            PlanKind.Muxed -> {
                plan.muxed?.let { format ->
                    if (prerollActive) warmHost(http, format.url, media, cronetEngine)
                    else warmFormat(http, format, media, cronetEngine)
                }
            }
            PlanKind.AudioOnly -> {
                plan.audio?.let { format ->
                    if (prerollActive) warmHost(http, format.url, media, cronetEngine)
                    else warmFormat(http, format, media, cronetEngine)
                }
            }
            PlanKind.Sabr -> {
                // SabrDataSource prefers Cronet (QUIC/HTTP3) when available, matching PureTuber's preConnect.
                val sabrUrl = plan.sabr?.streamingUrl ?: media.sabr?.streamingUrl ?: return
                val probeUrl = hostProbeUrl(sabrUrl) ?: return
                val ua = plan.sabr?.clientUserAgent?.ifEmpty { media.userAgent } ?: media.userAgent
                if (cronetEngine != null) {
                    preConnectCronet(cronetEngine, probeUrl, ua, emptyMap())
                } else {
                    warmOkHttpHost(http, sabrUrl, ua)
                }
            }
            PlanKind.Hls, PlanKind.Dash -> Unit
        }
    }

    private suspend fun warmHost(http: OkHttpClient, streamUrl: String, media: ResolvedMedia, cronetEngine: CronetEngine?) {
        val probeUrl = hostProbeUrl(streamUrl) ?: return
        val client = StreamDenialClassifier.clientOf(streamUrl) ?: media.clientName
        val userAgent = ClientUserAgents.forClient(client, media.userAgent)
        if (cronetEngine != null) {
            preConnectCronet(cronetEngine, probeUrl, userAgent, emptyMap())
        } else {
            warmOkHttpHost(http, streamUrl, userAgent)
        }
    }

    private suspend fun warmOkHttpHost(http: OkHttpClient, streamUrl: String, userAgent: String) {
        val probeUrl = hostProbeUrl(streamUrl) ?: return
        try {
            val call = http.newCall(
                Request.Builder()
                    .url(probeUrl)
                    .get()
                    .header("User-Agent", userAgent)
                    .build(),
            )
            call.timeout().timeout(WARMUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            call.await().close()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun warmFormat(
        http: OkHttpClient,
        format: StreamFormat,
        media: ResolvedMedia,
        cronetEngine: CronetEngine?,
    ) {
        val url = format.url
        if (!url.startsWith("https://")) return
        val httpUrl = url.toHttpUrlOrNull() ?: return
        val endByte = (format.initEnd ?: MAX_INIT_PREFETCH_BYTES).coerceIn(1L, 4096L)
        val probeUrl = httpUrl.newBuilder().addQueryParameter("range", "0-$endByte").build().toString()
        val client = StreamDenialClassifier.clientOf(url) ?: media.clientName
        val userAgent = ClientUserAgents.forClient(client, media.userAgent)
        val headers = StreamRequestHeaders.forClient(client, allowCompression = false)
        if (cronetEngine != null) {
            preConnectCronet(cronetEngine, probeUrl, userAgent, headers)
            return
        }
        try {
            val builder = Request.Builder()
                .url(probeUrl)
                .post(YoutubeRequests.body().toRequestBody())
                .header("User-Agent", userAgent)
            headers.forEach { (k, v) -> builder.header(k, v) }
            val call = http.newCall(builder.build())
            call.timeout().timeout(WARMUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            call.await().close()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun preConnectCronet(
        engine: CronetEngine,
        url: String,
        userAgent: String,
        headers: Map<String, String>,
    ) {
        withTimeoutOrNull(WARMUP_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val callback = object : UrlRequest.Callback() {
                    override fun onRedirectReceived(req: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                        req.followRedirect()
                    }

                    override fun onResponseStarted(req: UrlRequest, info: UrlResponseInfo) {
                        // QUIC/HTTP2 connection + TLS handshake are now hot in Cronet's pool.
                        req.cancel()
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onReadCompleted(req: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                        req.cancel()
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onSucceeded(req: UrlRequest, info: UrlResponseInfo) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onFailed(req: UrlRequest, info: UrlResponseInfo?, error: CronetException?) {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onCanceled(req: UrlRequest, info: UrlResponseInfo?) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
                val built = runCatching {
                    val builder = engine.newUrlRequestBuilder(url, callback, CronetSupport.executor)
                        .setHttpMethod("GET")
                        .addHeader("User-Agent", userAgent)
                    headers.forEach { (k, v) -> builder.addHeader(k, v) }
                    builder.build()
                }.getOrNull()
                if (built == null) {
                    if (cont.isActive) cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation { runCatching { built.cancel() } }
                runCatching { built.start() }.onFailure {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    internal fun hostProbeUrl(url: String): String? {
        if (!url.startsWith("https://")) return null
        val host = url.toHttpUrlOrNull()?.host?.takeIf { it.isNotBlank() } ?: return null
        return "https://$host/generate_204"
    }
}
