package vibe.tube.youtube.player

import vibe.tube.core.Clock

internal class ResolvedMediaCache<K>(
    private val clock: Clock,
    private val ttlMs: Long = 45_000L,
    private val capacity: Int = 24,
) {
    private data class Entry(val media: ResolvedMedia, val createdAt: Long)
    private val entries = LinkedHashMap<K, Entry>(capacity, 0.75f, true)
    @Volatile var generation = 0L
        private set

    @Synchronized fun get(key: K): ResolvedMedia? {
        val entry = entries[key] ?: return null
        val now = clock.nowMillis()
        if (now - entry.createdAt !in 0 until ttlMs ||
            entry.media.expiresAtMillis?.let { it - now <= 60_000L } == true) {
            entries.remove(key)
            return null
        }
        return entry.media
    }

    @Synchronized fun put(key: K, media: ResolvedMedia, expectedGeneration: Long = generation) {
        // Live manifests must always be resolved fresh; immutable SabrOffers are safe to reuse within TTL
        // because each playback instantiates a fresh SabrSessionState and SabrOrchestrator.
        if (expectedGeneration != generation || media.isLive) return
        entries[key] = Entry(media, clock.nowMillis())
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    @Synchronized fun remove(key: K) { generation++; entries.remove(key) }
    @Synchronized fun clear() { generation++; entries.clear() }
}
