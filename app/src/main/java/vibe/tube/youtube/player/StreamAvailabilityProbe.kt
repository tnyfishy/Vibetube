package vibe.tube.youtube.player

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import vibe.tube.network.await
import vibe.tube.youtube.cipher.CipherHttp
import java.util.concurrent.TimeUnit

class StreamAvailabilityProbe(
    private val http: () -> OkHttpClient = { CipherHttp.get() },
    private val timeoutMs: Long = 1_000L,
) {
    suspend fun isServed(url: String, userAgent: String, attempt: Int = 0): Boolean {
        val started = System.nanoTime()
        return try {
            val streamUrl = url.toHttpUrl()
            val request = Request.Builder()
                .url(streamUrl.newBuilder()
                    .setQueryParameter("rn", attempt.toString())
                    .setQueryParameter("range", "0-1")
                    .build())
                .post(byteArrayOf(0x78, 0).toRequestBody())
                .header("User-Agent", userAgent)
                .apply { StreamRequestHeaders.forClient(streamUrl.queryParameter("c")).forEach { (name, value) -> header(name, value) } }
                .build()
            val call = http().newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            call.await().use { response ->
                android.util.Log.d("StreamProbe", "http=${response.code} client=${request.url.queryParameter("c")} itag=${request.url.queryParameter("itag")} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
                response.isSuccessful
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.d("StreamProbe", "${e.javaClass.simpleName} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
            false
        }
    }
}
