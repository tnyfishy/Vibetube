package vibe.tube.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import vibe.tube.account.AuthState
import vibe.tube.account.SessionManager
import vibe.tube.core.Clock
import vibe.tube.data.settings.SettingsRepository
import vibe.tube.youtube.ProviderCall
import vibe.tube.youtube.YouTubeProvider
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Puts what plays into the signed-in account's YouTube watch history, as the official clients do. Signed out it does
 * nothing; a video reported a moment ago (a reload, a replayed short) is not reported again.
 */
@Singleton
class WatchHistorySync @Inject constructor(
    private val provider: YouTubeProvider,
    private val session: SessionManager,
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock: Clock = Clock.System
    private val reported = LinkedHashMap<String, Long>()

    /** A reported view and how far its watch-time reports have got. */
    private class Watch(val tracking: vibe.tube.youtube.WatchTracking, val startedAt: Long) {
        var lastSentAt = 0L
        var lastPositionSec: Double? = null
        var reports = 0
        var sending = false
    }
    private val watches = LinkedHashMap<String, Watch>()

    fun markWatched(videoId: String, short: Boolean = false) {
        if (session.authState.value !is AuthState.Verified) return
        val ctx = session.currentContext() ?: return
        val key = "${ctx.accountId}|$videoId"
        val now = clock.nowMillis()
        synchronized(reported) {
            if (reported[key]?.let { now - it < REPORT_AGAIN_AFTER_MS } == true) return
            reported[key] = now
            while (reported.size > REMEMBERED) reported.remove(reported.keys.first())
        }
        scope.launch {
            val auth = session.authFor(ctx.accountId) ?: return@launch
            try {
                val tracking = provider.markWatched(ProviderCall(settings.latest.value.contentLocale(), auth), videoId, short)
                if (tracking != null) synchronized(watches) {
                    watches[key] = Watch(tracking, clock.nowMillis())
                    while (watches.size > 20) watches.remove(watches.keys.first())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A report that did not go through may be tried again by the next play.
                synchronized(reported) { reported.remove(key) }
                android.util.Log.w("WatchHistory", "$videoId not recorded: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Reports where playback of [videoId] is, so the account's resume point follows it everywhere it is signed in. While
     * playing it reports at most every [REPORT_EVERY_MS]; a pause, a seek or the end reports at once.
     */
    fun progress(videoId: String, positionMs: Long, durationMs: Long, playing: Boolean, final: Boolean = false) {
        if (session.authState.value !is AuthState.Verified) return
        val ctx = session.currentContext() ?: return
        val key = "${ctx.accountId}|$videoId"
        val watch = synchronized(watches) { watches[key] } ?: return
        val now = clock.nowMillis()
        val position = positionMs.coerceAtLeast(0) / 1000.0
        val last = watch.lastPositionSec
        val moved = last == null || kotlin.math.abs(position - last) >= 1.0
        val jumped = last != null && (position < last - 1.0 || position > last + (now - watch.lastSentAt) / 1000.0 * 4 + 3)
        val due = if (watch.reports == 0) now - watch.startedAt >= FIRST_REPORT_MS else now - watch.lastSentAt >= REPORT_EVERY_MS
        if (!final && playing && !jumped && !due) return
        if (!final && !playing && !moved) return
        if (watch.sending && !final) return
        val start = if (last == null || jumped) position else minOf(last, position)
        val report = vibe.tube.youtube.WatchtimeReport(
            positionSec = position,
            segmentStartSec = start,
            segmentEndSec = position,
            elapsedSec = (now - watch.startedAt) / 1000.0,
            playing = playing && !final,
            final = final,
            lengthSec = durationMs.takeIf { it > 0 }?.let { it / 1000.0 },
        )
        watch.lastSentAt = now
        watch.lastPositionSec = position
        watch.reports++
        watch.sending = true
        scope.launch {
            try {
                val auth = session.authFor(ctx.accountId) ?: return@launch
                provider.reportWatchtime(ProviderCall(settings.latest.value.contentLocale(), auth), watch.tracking, report)
                android.util.Log.i("WatchHistory", "$videoId watchtime cmt=${report.positionSec.toInt()}s state=${if (report.playing) "playing" else "paused"}${if (final) " final" else ""}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("WatchHistory", "$videoId watchtime not sent: ${e.javaClass.simpleName}")
            } finally {
                watch.sending = false
            }
        }
    }

    private companion object {
        const val FIRST_REPORT_MS = 10_000L
        const val REPORT_EVERY_MS = 20_000L
        const val REPORT_AGAIN_AFTER_MS = 10 * 60_000L
        const val REMEMBERED = 500
    }
}
