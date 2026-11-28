package vibe.tube.data.repo

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import vibe.tube.data.db.FeedCacheDao
import vibe.tube.data.db.FeedCacheEntity
import vibe.tube.youtube.model.FeedItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CachedFeed(val items: List<FeedItem>, val fetchedAt: Long)

interface FeedCache {
    suspend fun read(key: String): CachedFeed?
    suspend fun write(key: String, scopeKey: String, feedType: String, items: List<FeedItem>, fetchedAt: Long)
    suspend fun clearAccount(accountId: String)
    suspend fun clearAll()
    suspend fun purgeOlderThan(timestamp: Long)
}

class RoomFeedCache(private val dao: FeedCacheDao, private val json: Json) : FeedCache {
    private val serializer = ListSerializer(FeedItem.serializer())

    override suspend fun read(key: String): CachedFeed? = withContext(Dispatchers.Default) {
        // Filter in SQLite before materializing the payload in Android's CursorWindow.
        val row = dao.get(key, MAX_PAYLOAD_BYTES) ?: run {
            dao.deleteOversized(key, MAX_PAYLOAD_BYTES)
            return@withContext null
        }
        val items = runCatching { json.decodeFromString(serializer, row.payload) }.getOrNull() ?: return@withContext null
        CachedFeed(items, row.fetchedAt)
    }

    override suspend fun write(key: String, scopeKey: String, feedType: String, items: List<FeedItem>, fetchedAt: Long) = withContext(Dispatchers.Default) {
        val payload = json.encodeToString(serializer, items)
        if (payload.toByteArray(Charsets.UTF_8).size > MAX_PAYLOAD_BYTES) dao.deleteKey(key)
        else dao.put(FeedCacheEntity(key, scopeKey, feedType, payload, fetchedAt))
    }

    private companion object { const val MAX_PAYLOAD_BYTES = 512 * 1024 }

    override suspend fun clearAccount(accountId: String) = dao.deleteAccount(accountId)

    override suspend fun clearAll() = dao.clear()

    override suspend fun purgeOlderThan(timestamp: Long) = dao.deleteOlderThan(timestamp)
}

class InMemoryFeedCache : FeedCache {
    val entries = LinkedHashMap<String, Pair<String, CachedFeed>>()

    override suspend fun read(key: String): CachedFeed? = entries[key]?.second

    override suspend fun write(key: String, scopeKey: String, feedType: String, items: List<FeedItem>, fetchedAt: Long) {
        entries[key] = scopeKey to CachedFeed(items, fetchedAt)
    }

    override suspend fun clearAccount(accountId: String) {
        entries.entries.removeAll { it.value.first.startsWith("$accountId/") }
    }

    override suspend fun clearAll() = entries.clear()

    override suspend fun purgeOlderThan(timestamp: Long) {
        entries.entries.removeAll { it.value.second.fetchedAt < timestamp }
    }
}
