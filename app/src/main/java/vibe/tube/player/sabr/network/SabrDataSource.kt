package vibe.tube.player.sabr.network

import android.util.Log
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.UploadDataProviders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import vibe.tube.player.CronetSupport
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * HTTP transport for SABR protocol.
 * Prefers Cronet (HTTP/3 QUIC + HTTP/2, matching PureTuber's SABR transport) when available on
 * HTTPS endpoints, falling back transparently to OkHttp if Cronet is unavailable or fails before
 * receiving response headers.
 */
class SabrDataSource(
    private val userAgent: String,
    private val sharedClient: OkHttpClient? = null,
    private val cronetEngineProvider: () -> CronetEngine? = { CronetSupport.engineOrNull() },
    private val cronetExecutor: Executor = CronetSupport.executor,
) {
    companion object {
        private const val TAG = "SabrDataSource"
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val READ_TIMEOUT_MS = 30_000L
        private const val CRONET_BUFFER_BYTES = 64 * 1024
        private const val MAX_QUEUED_CHUNKS = 4
    }

    private var client: OkHttpClient? = null

    @Volatile
    private var currentCall: Call? = null

    @Volatile
    private var currentCronetRequest: UrlRequest? = null

    private var currentResponse: Response? = null
    private var currentStream: InputStream? = null

    @Volatile
    private var cancelled = false

    private fun getClient(): OkHttpClient =
        client ?: (sharedClient?.newBuilder() ?: OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
            .also { client = it }

    /**
     * Opens a streaming POST request to the SABR endpoint.
     *
     * @param url The GVS SABR streaming URL (contains sabr=1 parameter)
     * @param body Serialized VideoPlaybackAbrRequest protobuf
     * @return InputStream for reading the UMP response
     */
    @Throws(IOException::class)
    fun open(
        url: String,
        body: ByteArray,
        visitorId: String? = null,
    ): InputStream {
        close()
        cancelled = false

        Log.d(TAG, "SABR POST: ${url.take(100)}... bodySize=${body.size}")

        val cronet = if (url.startsWith("https://")) cronetEngineProvider() else null
        if (cronet != null) {
            try {
                return openWithCronet(cronet, url, body, visitorId)
            } catch (e: HttpStatusException) {
                throw e
            } catch (e: IOException) {
                if (cancelled) throw e
                Log.w(TAG, "Cronet SABR transport failed before headers (${e.message}), falling back to OkHttp")
                currentCronetRequest = null
                currentStream = null
            } catch (e: RuntimeException) {
                if (cancelled) throw IOException("SABR request canceled", e)
                Log.w(TAG, "Cronet SABR setup failed (${e.message}), falling back to OkHttp")
                currentCronetRequest = null
                currentStream = null
            }
        }

        return openWithOkHttp(url, body, visitorId)
    }

    @Throws(IOException::class)
    private fun openWithCronet(
        engine: CronetEngine,
        url: String,
        body: ByteArray,
        visitorId: String?,
    ): InputStream {
        val headerLatch = CountDownLatch(1)
        val responseRef = AtomicReference<UrlResponseInfo?>(null)
        val openErrorRef = AtomicReference<Throwable?>(null)
        val requestCanceled = AtomicBoolean(false)
        val queue = LinkedBlockingQueue<CronetChunk>()
        val pausedBuffer = AtomicReference<ByteBuffer?>(null)
        val streamClosed = AtomicBoolean(false)
        val streamFinished = AtomicBoolean(false)

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                if (streamClosed.get() || cancelled) {
                    request.cancel()
                } else {
                    request.followRedirect()
                }
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                responseRef.set(info)
                headerLatch.countDown()
                if (info.httpStatusCode !in 200..299 || streamClosed.get() || cancelled) {
                    request.cancel()
                    return
                }
                request.read(ByteBuffer.allocateDirect(CRONET_BUFFER_BYTES))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                byteBuffer.flip()
                val remaining = byteBuffer.remaining()
                if (remaining > 0) {
                    val copy = ByteArray(remaining)
                    byteBuffer.get(copy)
                    queue.offer(CronetChunk.Data(copy))
                }
                if (streamClosed.get() || cancelled) {
                    request.cancel()
                    return
                }
                if (queue.size < MAX_QUEUED_CHUNKS) {
                    byteBuffer.clear()
                    request.read(byteBuffer)
                } else {
                    pausedBuffer.set(byteBuffer)
                    if (queue.size < MAX_QUEUED_CHUNKS && !streamClosed.get() && !cancelled) {
                        pausedBuffer.getAndSet(null)?.let { buf ->
                            buf.clear()
                            request.read(buf)
                        }
                    }
                }
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                streamFinished.set(true)
                queue.offer(CronetChunk.Eof)
                headerLatch.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
                streamFinished.set(true)
                openErrorRef.compareAndSet(null, error)
                queue.offer(CronetChunk.Failure(error))
                headerLatch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                streamFinished.set(true)
                requestCanceled.set(true)
                queue.offer(CronetChunk.Canceled)
                headerLatch.countDown()
            }
        }

        val builder = engine.newUrlRequestBuilder(url, callback, cronetExecutor)
            .setHttpMethod("POST")
            .setUploadDataProvider(UploadDataProviders.create(body), cronetExecutor)
            .addHeader("Content-Type", "application/x-protobuf")
            .addHeader("User-Agent", userAgent)
            .addHeader("Origin", "https://www.youtube.com")
            .addHeader("Referer", "https://www.youtube.com/")
            .addHeader("Sec-Fetch-Dest", "empty")
            .addHeader("Sec-Fetch-Mode", "cors")
            .addHeader("Sec-Fetch-Site", "cross-site")
            .addHeader("Accept", "*/*")
        if (!visitorId.isNullOrEmpty()) {
            builder.addHeader("X-Goog-Visitor-Id", visitorId)
        }
        val request = builder.build()
        currentCronetRequest = request
        request.start()

        val gotHeaders = try {
            headerLatch.await(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            request.cancel()
            throw InterruptedIOException("Interrupted waiting for Cronet SABR response")
        }
        if (!gotHeaders) {
            request.cancel()
            throw SocketTimeoutException("Cronet SABR connect timeout")
        }

        val info = responseRef.get()
        if (info == null) {
            openErrorRef.get()?.let { throw IOException("Cronet SABR failed: ${it.message}", it) }
            if (requestCanceled.get() || cancelled) throw IOException("Cronet SABR request canceled")
            throw IOException("Cronet SABR finished without response headers")
        }

        if (info.httpStatusCode !in 200..299) {
            request.cancel()
            throw HttpStatusException("SABR request failed: HTTP ${info.httpStatusCode}")
        }

        val contentType = info.allHeaders["content-type"]?.firstOrNull()
            ?: info.allHeaders["Content-Type"]?.firstOrNull()
            ?: ""
        if (!contentType.contains("application/vnd.yt-ump") && !contentType.contains("application/x-protobuf")) {
            Log.w(TAG, "Unexpected content-type: $contentType (expected application/vnd.yt-ump)")
        }

        val stream = CronetStreamingInputStream(
            request = request,
            queue = queue,
            pausedBuffer = pausedBuffer,
            closed = streamClosed,
            finished = streamFinished,
        )
        currentStream = stream
        Log.d(TAG, "SABR stream opened (cronet ${info.negotiatedProtocol}): content-type=$contentType")
        return stream
    }

    @Throws(IOException::class)
    private fun openWithOkHttp(
        url: String,
        body: ByteArray,
        visitorId: String?,
    ): InputStream {
        val request =
            Request
                .Builder()
                .url(url)
                // WEB SABR sends a binary body without a Content-Type header.
                .post(body.toRequestBody(null))
                .header("User-Agent", userAgent)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
                .header("Accept", "*/*")
                .apply {
                    if (!visitorId.isNullOrEmpty()) header("X-Goog-Visitor-Id", visitorId)
                }.build()

        val call = getClient().newCall(request)
        currentCall = call
        val response = call.execute()

        if (!response.isSuccessful) {
            val errorBody = response.body?.string()?.take(500) ?: ""
            response.close()
            throw IOException("SABR request failed: HTTP ${response.code} - $errorBody")
        }

        val contentType = response.header("Content-Type") ?: ""
        if (!contentType.contains("application/vnd.yt-ump") && !contentType.contains("application/x-protobuf")) {
            Log.w(TAG, "Unexpected content-type: $contentType (expected application/vnd.yt-ump)")
        }

        currentResponse = response
        currentStream = response.body?.byteStream()
            ?: throw IOException("SABR response has no body")

        Log.d(TAG, "SABR stream opened (okhttp ${response.protocol}): content-type=$contentType")
        return currentStream!!
    }

    /**
     * The only teardown safe while another thread reads the stream: closing a body clears the
     * socket timeout under a concurrent read, which okio answers with an AssertionError (#1236).
     */
    fun cancel() {
        cancelled = true
        try {
            currentCronetRequest?.cancel()
        } catch (e: Exception) {
            Log.v(TAG, "Error cancelling Cronet request", e)
        }
        try {
            currentCall?.cancel()
        } catch (e: Exception) {
            Log.v(TAG, "Error cancelling call", e)
        }
    }

    /** Must run on the thread that reads the stream returned by [open]. */
    fun close() {
        // Cancelled first so an unfinished body is not drained just to pool the connection.
        cancel()
        try {
            currentStream?.close()
        } catch (e: Exception) {
            Log.v(TAG, "Error closing stream", e)
        }
        try {
            currentResponse?.close()
        } catch (e: Exception) {
            Log.v(TAG, "Error closing response", e)
        }
        currentStream = null
        currentResponse = null
        currentCall = null
        currentCronetRequest = null
    }

    fun release() {
        cancel()
        if (sharedClient == null) {
            client?.dispatcher?.executorService?.shutdown()
        }
        client = null
    }

    private class HttpStatusException(message: String) : IOException(message)

    private sealed class CronetChunk {
        class Data(val bytes: ByteArray) : CronetChunk()
        object Eof : CronetChunk()
        object Canceled : CronetChunk()
        class Failure(val error: Throwable) : CronetChunk()
    }

    private class CronetStreamingInputStream(
        private val request: UrlRequest,
        private val queue: LinkedBlockingQueue<CronetChunk>,
        private val pausedBuffer: AtomicReference<ByteBuffer?>,
        private val closed: AtomicBoolean,
        private val finished: AtomicBoolean,
    ) : InputStream() {
        private var current: ByteArray? = null
        private var offset = 0
        private val singleByte = ByteArray(1)

        override fun read(): Int {
            val n = read(singleByte, 0, 1)
            return if (n == -1) -1 else singleByte[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (closed.get()) return -1

            if (current == null || offset >= current!!.size) {
                val chunk = try {
                    queue.poll(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    request.cancel()
                    throw InterruptedIOException("Interrupted reading Cronet SABR stream")
                } ?: run {
                    request.cancel()
                    throw SocketTimeoutException("Cronet SABR read timeout")
                }

                when (chunk) {
                    is CronetChunk.Eof -> return -1
                    is CronetChunk.Canceled -> {
                        if (closed.get()) return -1
                        throw IOException("Cronet SABR stream canceled")
                    }
                    is CronetChunk.Failure -> throw IOException(chunk.error.message ?: "Cronet SABR read failed", chunk.error)
                    is CronetChunk.Data -> {
                        current = chunk.bytes
                        offset = 0
                        resumeReadingIfPaused()
                    }
                }
            }

            val buf = current ?: return -1
            val available = buf.size - offset
            val toCopy = minOf(available, len)
            System.arraycopy(buf, offset, b, off, toCopy)
            offset += toCopy
            if (offset >= buf.size) {
                current = null
                offset = 0
                resumeReadingIfPaused()
            }
            return toCopy
        }

        private fun resumeReadingIfPaused() {
            if (closed.get() || finished.get()) return
            if (queue.size < MAX_QUEUED_CHUNKS) {
                pausedBuffer.getAndSet(null)?.let { buf ->
                    buf.clear()
                    request.read(buf)
                }
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                request.cancel()
                queue.clear()
                queue.offer(CronetChunk.Canceled)
            }
        }
    }
}
