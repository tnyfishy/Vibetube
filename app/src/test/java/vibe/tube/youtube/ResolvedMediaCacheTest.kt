package vibe.tube.youtube

import org.junit.Assert.*
import org.junit.Test
import vibe.tube.youtube.player.ResolvedMediaCache
import vibe.tube.youtube.player.ResolvedMedia

class ResolvedMediaCacheTest {
    private var now = 100_000L
    private fun media(id: String = "v", expires: Long? = null, live: Boolean = false) = ResolvedMedia(
        videoId = id, title = null, author = null, durationSeconds = 60, isLive = live,
        hlsUrl = null, muxed = emptyList(), videoOnly = emptyList(), audioOnly = emptyList(),
        captions = emptyList(), expiresAtMillis = expires, clientName = "TVHTML5", userAgent = "ua", skippedCipherFormats = 0,
    )

    @Test fun reuseExpiresBeforeTheIdleStreamCutoff() {
        val cache = ResolvedMediaCache<String>({ now })
        val media = media()
        cache.put("v", media)
        now += 44_999
        assertSame(media, cache.get("v"))
        now++
        assertNull(cache.get("v"))
    }

    @Test fun nearlyExpiredUrlsAreNeverReused() {
        val cache = ResolvedMediaCache<String>({ now })
        cache.put("v", media(expires = now + 61_000))
        assertNotNull(cache.get("v"))
        now += 1_000
        assertNull(cache.get("v"))
    }

    @Test fun evictionKeepsTheRecentlyUsedResult() {
        val cache = ResolvedMediaCache<String>({ now }, capacity = 2)
        cache.put("a", media("a"))
        cache.put("b", media("b"))
        assertNotNull(cache.get("a"))
        cache.put("c", media("c"))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("a"))
        cache.remove("a")
        assertNull(cache.get("a"))
        cache.clear()
        assertNull(cache.get("c"))
    }

    @Test fun liveManifestsAndBackwardsClockChangesCannotReturnStaleMedia() {
        val cache = ResolvedMediaCache<String>({ now })
        cache.put("live", media(live = true))
        assertNull(cache.get("live"))
        cache.put("v", media())
        now--
        assertNull(cache.get("v"))
    }

    @Test fun inFlightAnswerCannotRestoreAnInvalidatedIdentity() {
        val cache = ResolvedMediaCache<String>({ now })
        val generation = cache.generation
        cache.clear()
        cache.put("v", media(), generation)
        assertNull(cache.get("v"))
        cache.put("v", media())
        assertNotNull(cache.get("v"))
        val beforeRefusal = cache.generation
        cache.remove("v")
        cache.put("v", media(), beforeRefusal)
        assertNull(cache.get("v"))
    }
}
