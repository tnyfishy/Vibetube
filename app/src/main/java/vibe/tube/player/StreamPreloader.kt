package vibe.tube.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vibe.tube.youtube.model.VideoAvailability
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.player.ResolvedMedia

/**
 * PureTuber-style predictive stream preloader:
 * 1. Touch-down (`ACTION_DOWN`) immediately starts resolving + CDN pre-connecting the pressed video
 *    100-250ms before `onClick`, joining [vibe.tube.youtube.player.InFlightRequestCoalescer].
 * 2. Idle visible feed / search / related preloading warms the top visible videos when the player
 *    is not actively loading or buffering, and yields immediately when playback starts.
 */
class StreamPreloader(
    private val scope: CoroutineScope,
    private val resolveVideo: suspend (VideoItem) -> ResolvedMedia?,
    private val warmMedia: suspend (ResolvedMedia) -> Unit,
    private val canRunIdle: () -> Boolean,
    private val isCurrentVideo: (String) -> Boolean,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idleDebounceMs: Long = IDLE_DEBOUNCE_MS,
    private val idleLimit: Int = DEFAULT_IDLE_LIMIT,
    private val cooldownMs: Long = PRELOAD_COOLDOWN_MS,
) {
    private val recent = object : LinkedHashMap<String, Long>(MAX_HISTORY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MAX_HISTORY
    }

    private var touchJob: Job? = null
    private var touchVideoId: String? = null
    private var idleJob: Job? = null
    @Volatile private var pendingIdle: Pair<List<VideoItem>, Int>? = null

    fun onTouchDown(video: VideoItem) {
        if (!isEligible(video)) return
        // Give touch-down full network priority over background feed preloads.
        cancelIdle()
        if (touchVideoId == video.id && touchJob?.isActive == true) return
        if (isRecentlyPreloaded(video.id)) return
        touchJob?.cancel()
        touchVideoId = video.id
        markAttempted(video.id)
        touchJob = scope.launch(dispatcher) {
            try {
                val media = resolveVideo(video)
                if (media != null) warmMedia(media)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Cancels an in-flight touch-down preload when the pointer turns into a scroll/drag or is
     * canceled, clearing the cooldown entry so a genuine tap on the same card later still preloads.
     */
    fun cancelTouchDown(videoId: String) {
        if (touchVideoId != videoId) return
        val job = touchJob
        val wasRunning = job?.isActive == true
        job?.cancel()
        touchJob = null
        touchVideoId = null
        if (wasRunning) {
            synchronized(recent) { recent.remove(videoId) }
        }
    }

    fun preloadVisible(videos: List<VideoItem>, limit: Int = idleLimit) {
        if (limit <= 0) return
        if (!canRunIdle()) {
            // Queue the latest visible/related batch so it starts as soon as playback reaches Ready
            // (common on Watch open where /next finishes 200-400ms before ExoPlayer STATE_READY).
            pendingIdle = videos to limit
            return
        }
        pendingIdle = null
        val candidates = buildList {
            val seen = HashSet<String>()
            for (video in videos) {
                if (size >= limit) break
                if (!isEligible(video)) continue
                if (!seen.add(video.id)) continue
                if (isRecentlyPreloaded(video.id)) continue
                add(video)
            }
        }
        if (candidates.isEmpty()) return
        idleJob?.cancel()
        idleJob = scope.launch(dispatcher) {
            try {
                if (idleDebounceMs > 0L) delay(idleDebounceMs)
                for (video in candidates) {
                    if (!canRunIdle()) break
                    if (!isEligible(video) || isRecentlyPreloaded(video.id)) continue
                    markAttempted(video.id)
                    val media = resolveVideo(video)
                    if (media != null && canRunIdle()) {
                        warmMedia(media)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun onPlayerIdle() {
        val pending = pendingIdle ?: return
        if (!canRunIdle()) return
        pendingIdle = null
        preloadVisible(pending.first, pending.second)
    }

    fun cancelIdle() {
        pendingIdle = null
        idleJob?.cancel()
        idleJob = null
    }

    fun cancelAll() {
        cancelIdle()
        touchJob?.cancel()
        touchJob = null
        touchVideoId = null
    }

    fun clearHistory() {
        synchronized(recent) { recent.clear() }
    }

    private fun isEligible(video: VideoItem): Boolean =
        video.id.isNotBlank() &&
            !video.isLive &&
            !video.isShort &&
            video.availability == VideoAvailability.Available &&
            !isCurrentVideo(video.id)

    private fun isRecentlyPreloaded(videoId: String): Boolean = synchronized(recent) {
        val ts = recent[videoId] ?: return@synchronized false
        nowMs() - ts in 0 until cooldownMs
    }

    private fun markAttempted(videoId: String) = synchronized(recent) {
        recent[videoId] = nowMs()
    }

    companion object {
        const val IDLE_DEBOUNCE_MS = 350L
        const val DEFAULT_IDLE_LIMIT = 3
        const val PRELOAD_COOLDOWN_MS = 30_000L
        private const val MAX_HISTORY = 48
    }
}
