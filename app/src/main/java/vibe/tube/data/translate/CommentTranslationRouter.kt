package vibe.tube.data.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import vibe.tube.data.ai.SummaryException
import vibe.tube.data.ai.SummaryFailure

internal class CommentTranslationRouter(
    private val enabled: Flow<Boolean>,
    private val defaultTranslate: suspend (String, String) -> Translation?,
    private val aiTranslate: suspend (String, String) -> Translation?,
    private val configurationRevision: () -> Int = { 0 },
) {
    private val aiSlot = Semaphore(1)
    @Volatile private var retryAiAfter = 0L
    private var lastRevision = -1
    private val cache = object : LinkedHashMap<String, Translation>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Translation>?) = size > 500
    }
    private fun cached(key: String) = synchronized(cache) { cache[key] }
    private fun save(key: String, result: Translation?) {
        if (result != null) synchronized(cache) { cache[key] = result }
    }
    suspend fun translate(text: String, target: String): Translation? {
        val webKey = "web|$target|$text"
        if (enabled.first()) {
            val revision = configurationRevision()
            val aiKey = "ai|$revision|$target|$text"
            cached(aiKey)?.let { return it }
            val result = aiSlot.withPermit {
                if (lastRevision != revision) { lastRevision = revision; retryAiAfter = 0L }
                if (!enabled.first()) return@withPermit null
                if (text.length > 8_000) throw SummaryException(SummaryFailure.Video)
                if (System.nanoTime() < retryAiAfter) throw SummaryException(SummaryFailure.Quota)
                cached(aiKey) ?: try {
                    var translated: Translation? = null
                    for (attempt in 0..1) {
                        try { translated = aiTranslate(text, target); break }
                        catch (e: SummaryException) {
                            if (attempt == 1 || e.failure !in setOf(SummaryFailure.Network, SummaryFailure.Empty)) throw e
                            kotlinx.coroutines.delay(700)
                        }
                    }
                    (translated ?: throw SummaryException(SummaryFailure.Empty)).also { save(aiKey, it) }
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is SummaryException && e.failure == SummaryFailure.Quota) retryAiAfter = System.nanoTime() + 60_000_000_000L
                    throw e
                }
            }
            if (result != null && enabled.first()) return result
        }
        cached(webKey)?.let { return it }
        return defaultTranslate(text, target)?.also { save(webKey, it) }
    }
}
