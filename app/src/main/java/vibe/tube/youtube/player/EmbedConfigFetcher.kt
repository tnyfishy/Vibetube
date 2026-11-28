package vibe.tube.youtube.player

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import vibe.tube.core.Clock
import vibe.tube.network.await
import vibe.tube.youtube.cipher.CipherHttp
import vibe.tube.youtube.model.ContentLocale
import java.util.concurrent.TimeUnit

data class EmbedConfig(
    val encryptedHostFlags: String? = null,
    val signatureTimestamp: Int? = null,
)

/**
 * Fetches YouTube's public `/embed/{videoId}` HTML directly to extract `encryptedHostFlags`
 * required by `WEB_EMBEDDED_PLAYER` for age/kids/restricted embeds, with bounded caching.
 */
class EmbedConfigFetcher(
    private val http: () -> OkHttpClient = { CipherHttp.get() },
    private val clock: Clock = Clock.System,
    private val baseUrl: String = YOUTUBE_WEB_BASE,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private data class CachedEntry(val config: EmbedConfig, val fetchedAtMs: Long)

    private val cache = object : LinkedHashMap<String, CachedEntry>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?) = size > MAX_ENTRIES
    }
    private val sharedByLocale = object : LinkedHashMap<String, CachedEntry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?) = size > 8
    }

    suspend fun fetch(videoId: String, locale: ContentLocale): EmbedConfig? {
        val now = clock.nowMillis()
        val localeKey = "${locale.language}_${locale.region}"
        synchronized(cache) {
            cache[videoId]?.takeIf { now - it.fetchedAtMs < CACHE_TTL_MS }?.let { return it.config }
            sharedByLocale[localeKey]?.takeIf { now - it.fetchedAtMs < CACHE_TTL_MS }?.let { return it.config }
        }
        return try {
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/embed/$videoId")
                .get()
                .header("User-Agent", ClientUserAgents.WEB)
                .header("Accept-Language", "${locale.language}-${locale.region},${locale.language};q=0.9")
                .header("Referer", "https://www.youtube-nocookie.com/?videoID=$videoId")
                .build()
            val call = http().newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            val html = call.await().use { response ->
                if (!response.isSuccessful) return null
                response.body.string()
            }
            val config = parseHtml(html)
            if (config.encryptedHostFlags != null || config.signatureTimestamp != null) {
                val fetchedAt = clock.nowMillis()
                synchronized(cache) {
                    val entry = CachedEntry(config, fetchedAt)
                    cache[videoId] = entry
                    sharedByLocale[localeKey] = entry
                }
                config
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseHtml(html: String): EmbedConfig {
        val rawFlags = HOST_FLAGS_PATTERN.find(html)?.groupValues?.get(1)?.let(::unescapeJsonString)
        val sts = STS_PATTERN.find(html)?.groupValues?.get(1)?.toIntOrNull()
        return EmbedConfig(encryptedHostFlags = rawFlags, signatureTimestamp = sts)
    }

    private fun unescapeJsonString(raw: String): String =
        runCatching { Json.decodeFromString<String>("\"$raw\"") }.getOrElse {
            raw.replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u003D", "=")
                .replace("\\/", "/")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }

    companion object {
        private const val YOUTUBE_WEB_BASE = "https://www.youtube.com"
        private const val DEFAULT_TIMEOUT_MS = 3_500L
        private const val CACHE_TTL_MS = 20L * 60 * 1000
        private const val MAX_ENTRIES = 32

        private val HOST_FLAGS_PATTERN = Regex("""["']encryptedHostFlags["']\s*:\s*["']((?:[^"'\\]|\\.)+)["']""")
        private val STS_PATTERN = Regex("""["']sts["']\s*:\s*(\d+)""")
    }
}
