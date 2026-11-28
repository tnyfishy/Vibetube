package vibe.tube.data.repo

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vibe.tube.account.AuthState
import vibe.tube.account.SessionManager
import vibe.tube.core.Clock
import vibe.tube.data.settings.SettingsRepository
import vibe.tube.youtube.ProviderCall
import vibe.tube.youtube.YouTubeProvider
import vibe.tube.youtube.model.VideoItem
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The signed-in account's unfinished videos, as YouTube keeps them: read from its watch history, where each one's link
 * carries the exact second it was left at. Whatever is watched here updates the list at once, and the watch-time
 * reports carry the same position back to YouTube, so the list and every other place signed in to the account agree.
 * Signed out the list is empty and the device's own history is used instead.
 */
@Singleton
class YouTubeResume @Inject constructor(
    private val provider: YouTubeProvider,
    private val session: SessionManager,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock: Clock = Clock.System
    private val lock = Mutex()
    private val mutable = MutableStateFlow<List<VideoItem>>(emptyList())
    private val loadedFlow = MutableStateFlow(false)
    private var account: String? = null
    private var loadedAt = 0L
    private var loadJob: Job? = null
    private val finishedHere = java.util.Collections.synchronizedSet(HashSet<String>())
    private val playedHereAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Unfinished long videos, most recently watched first, each with [VideoItem.resumeSeconds] and [VideoItem.watchedPercent]. */
    val unfinished: StateFlow<List<VideoItem>> = mutable.asStateFlow()

    /** The first answer for the current account has come in (or there is no account to ask). */
    val loaded: StateFlow<Boolean> = loadedFlow.asStateFlow()

    init {
        scope.launch {
            kotlinx.coroutines.flow.combine(session.context, session.authState) { ctx, auth -> ctx?.accountId?.takeIf { auth is AuthState.Verified } }
                .distinctUntilChanged()
                .collect { id ->
                    loadJob?.cancel()
                    account = id
                    mutable.value = emptyList()
                    finishedHere.clear()
                    loadedAt = 0L
                    loadedFlow.value = id == null
                    if (id != null) refresh(force = true)
                }
        }
    }

    /** Reads the account's history again when the last read is older than [maxAgeMs]. */
    fun refresh(force: Boolean = false, maxAgeMs: Long = STALE_MS) {
        val id = account ?: return
        if (!force && clock.nowMillis() - loadedAt < maxAgeMs) return
        if (loadJob?.isActive == true) return
        loadJob = scope.launch {
            try {
                val auth = session.authFor(id) ?: return@launch
                val call = ProviderCall(settings.latest.value.contentLocale(), auth)
                val seen = HashSet<String>()
                val found = ArrayList<VideoItem>()
                suspend fun publish(markLoaded: Boolean) {
                    if (account != id) return
                    lock.withLock {
                        // The account's own order wins: what was watched last, here or anywhere, leads. Only a video played
                        // here a moment ago that the history has not listed yet stays ahead, and one finished here stays
                        // gone while the history catches up.
                        val now = clock.nowMillis()
                        val recent = mutable.value.filter { it.historyGroup == LOCAL_MARK && it.id !in seen && now - (playedHereAt[it.id] ?: 0L) < HISTORY_LAG_MS }
                        mutable.value = (recent + found.filter { f -> f.id !in finishedHere }).take(WANTED)
                    }
                    if (markLoaded && account == id) loadedFlow.value = true
                }
                var token: String? = null
                var pages = 0
                do {
                    val page = provider.history(call, token)
                    val beforeCount = found.size
                    page.items.filterIsInstance<VideoItem>().forEach { v -> if (seen.add(v.id)) unfinishedOf(v)?.let(found::add) }
                    token = page.continuation
                    pages++
                    if (pages == 1) publish(markLoaded = true)
                    else if (found.size > beforeCount) publish(markLoaded = false)
                } while (token != null && found.size < WANTED && pages < MAX_PAGES)
                if (account != id) return@launch
                loadedAt = clock.nowMillis()
                android.util.Log.i("YouTubeResume", "history read: pages=$pages unfinished=${found.size}, first=${found.firstOrNull()?.let { "${it.id}@${it.resumeSeconds}s/${it.watchedPercent}%" }}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("YouTubeResume", "history read failed: ${e.javaClass.simpleName}")
            } finally {
                if (account == id) loadedFlow.value = true
            }
        }
    }

    /** Where the account left [videoId], when it is among its unfinished videos. */
    fun positionMs(videoId: String): Long? = mutable.value.firstOrNull { it.id == videoId }?.let(::positionOf)

    /** Playback here moved [video] to [positionMs]: it leads the list, or leaves it once finished. */
    fun record(video: VideoItem, positionMs: Long, durationMs: Long) {
        if (account == null || video.isShort || video.isLive || durationMs <= 0) return
        val finished = positionMs >= durationMs - FINISHED_TAIL_MS || positionMs * 100 / durationMs >= FINISHED_PERCENT
        val started = positionMs >= MIN_RESUME_MS
        if (finished) finishedHere.add(video.id) else if (started) finishedHere.remove(video.id)
        playedHereAt[video.id] = clock.nowMillis()
        scope.launch {
            lock.withLock {
                val rest = mutable.value.filterNot { it.id == video.id }
                mutable.value = if (finished || !started) rest else listOf(
                    video.copy(
                        durationSeconds = video.durationSeconds ?: (durationMs / 1000).toInt(),
                        resumeSeconds = (positionMs / 1000).toInt(),
                        watchedPercent = (positionMs * 100 / durationMs).toInt().coerceIn(1, 99),
                        historyGroup = LOCAL_MARK,
                    ),
                ) + rest
            }
        }
    }

    private fun unfinishedOf(v: VideoItem): VideoItem? {
        if (v.isShort || v.isLive) return null
        val percent = v.watchedPercent ?: return null
        if (percent >= FINISHED_PERCENT) return null
        val seconds = v.resumeSeconds ?: v.durationSeconds?.let { it * percent / 100 }?.takeIf { percent > 0 }
        if (seconds == null || seconds * 1000L < MIN_RESUME_MS) return null
        return v.copy(resumeSeconds = seconds, historyGroup = null)
    }

    private fun positionOf(v: VideoItem): Long? = v.resumeSeconds?.let { it * 1000L }?.takeIf { it >= MIN_RESUME_MS }

    private companion object {
        const val STALE_MS = 60_000L
        const val WANTED = 20
        const val MAX_PAGES = 3
        const val MIN_RESUME_MS = 5_000L
        const val FINISHED_TAIL_MS = 15_000L
        const val FINISHED_PERCENT = 95
        const val LOCAL_MARK = "played-here"
        const val HISTORY_LAG_MS = 3 * 60_000L
    }
}
