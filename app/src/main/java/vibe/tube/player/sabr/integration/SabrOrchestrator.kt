package vibe.tube.player.sabr.integration

import android.util.Log
import vibe.tube.player.sabr.core.SabrEvent
import vibe.tube.player.sabr.core.SabrStreamController
import vibe.tube.player.sabr.proto.FormatInitializationMetadata
import vibe.tube.youtube.potoken.PoTokenMinter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class SabrOrchestrator(
    private val controller: SabrStreamController,
    private val poTokens: PoTokenMinter? = null,
    private val reloadResolver: (suspend (SabrEvent.ReloadRequired) -> SabrStreamInfo?)? = null,
) {
    companion object {
        private const val TAG = "SabrOrchestrator"
        private const val MAX_FOLLOW_UP_ERRORS = 5
        private const val POLL_INTERVAL_MS = 250L
        private const val DEFAULT_MAX_REQUEST_GAP_MS = 8_000L
        private const val MIN_HEARTBEAT_GAP_MS = 4_000L
        private const val HEALTHY_BUFFER_BACKOFF_MS = 1_500L
        private const val MAX_HEALTHY_BUFFER_BACKOFF_MS = 4_000L
        private const val HEALTHY_BUFFER_MS = 5_000L
        private const val MIN_TARGET_READAHEAD_MS = 5_000L
        private const val URL_EXPIRY_MARGIN_MS = 60_000L
        private const val MAX_PLAYER_RESPONSE_RELOADS = 2
        private const val MAX_PENDING_AUDIO_SEGMENTS = 4
    }

    val audioBuffer = SabrSegmentBuffer()
    val videoBuffer = SabrSegmentBuffer()

    /**
     * Timeline anchor (ms) of the first media segment delivered by a resumed/seeked SABR session.
     * Container timestamps are shifted by `-baseOffsetMs` so ExoPlayer plays immediately from `0`,
     * and the UI/playhead adds `baseOffsetMs` back.
     */
    @Volatile
    var baseOffsetMs: Long = controller.sessionState.playheadPositionMs.coerceAtLeast(0L)
        private set

    private var baseOffsetAnchored: Boolean = controller.sessionState.playheadPositionMs <= 0L
    private val pendingAudioSegments = mutableListOf<Pair<Long, ByteArray>>()

    private var scope: CoroutineScope? = null
    private var eventCollectorJob: Job? = null
    private var segmentFetchJob: Job? = null

    @Volatile
    private var poTokenRefreshJob: Deferred<PoTokenRefreshResult>? = null

    @Volatile
    private var poTokenRefreshUrgent = false

    @Volatile
    private var playerResponseReloadJob: Deferred<Boolean>? = null
    private var playerResponseReloads = 0
    private var consecutiveErrors = 0

    @Volatile
    var isRunning = false
        private set

    @Volatile
    var audioInitReceived = false
        private set

    @Volatile
    var videoInitReceived = false
        private set

    var onFormatInitialized: ((FormatInitializationMetadata) -> Unit)? = null
    var onError: ((Int, String, Boolean) -> Unit)? = null
    var onEndOfTrack: (() -> Unit)? = null
    var onBaseOffsetAnchored: ((Long) -> Unit)? = null

    fun start() {
        if (isRunning) return
        isRunning = true
        consecutiveErrors = 0
        audioInitReceived = false
        videoInitReceived = false
        baseOffsetMs = controller.sessionState.playheadPositionMs.coerceAtLeast(0L)
        baseOffsetAnchored = controller.sessionState.playheadPositionMs <= 0L
        pendingAudioSegments.clear()
        audioBuffer.reset()
        videoBuffer.reset()

        val newScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        scope = newScope

        eventCollectorJob =
            newScope.launch {
                controller.events.collect { event ->
                    handleEvent(event)
                }
            }

        newScope.launch(Dispatchers.IO) {
            controller.startSession()
            startFollowUpLoop()
        }
    }

    fun stop() {
        isRunning = false
        eventCollectorJob?.cancel()
        segmentFetchJob?.cancel()
        poTokenRefreshJob?.cancel()
        playerResponseReloadJob?.cancel()
        controller.abort()
        audioBuffer.signalEndOfStream()
        videoBuffer.signalEndOfStream()
        scope?.cancel()
        scope = null
    }

    fun release() {
        stop()
        controller.release()
        audioBuffer.close()
        videoBuffer.close()
    }

    fun updatePlayhead(positionMs: Long) {
        controller.updatePlayheadPosition(positionMs)
    }


    private fun handleEvent(event: SabrEvent) {
        when (event) {
            is SabrEvent.FormatInitialized -> {
                val metadata = event.metadata
                val initData = metadata.initData
                if (initData.isNotEmpty()) {
                    if (metadata.isAudio) {
                        audioBuffer.appendSegment(initData)
                        audioInitReceived = true
                        Log.d(TAG, "Audio init received: ${metadata.mimeType} ${metadata.codecs}, ${initData.size}B")
                    } else if (metadata.isVideo) {
                        videoBuffer.appendSegment(initData)
                        videoInitReceived = true
                        Log.d(
                            TAG,
                            "Video init received: ${metadata.mimeType} ${metadata.codecs}, ${metadata.width}x${metadata.height}, ${initData.size}B",
                        )
                    }
                }
                onFormatInitialized?.invoke(metadata)
            }

            is SabrEvent.SegmentReady -> {
                val segment = event.segment
                consecutiveErrors = 0
                if (segment.isAudio) {
                    if (segment.isInitSegment || baseOffsetAnchored) {
                        audioBuffer.appendSegment(segment.data)
                    } else if (controller.sessionState.enabledTrackTypes == 1) {
                        anchorAndFlushPendingAudio(segment.timeRangeStartMs)
                        audioBuffer.appendSegment(segment.data)
                    } else {
                        pendingAudioSegments += segment.timeRangeStartMs to segment.data
                        if (pendingAudioSegments.size >= MAX_PENDING_AUDIO_SEGMENTS) {
                            val playhead = controller.sessionState.playheadPositionMs.coerceAtLeast(0L)
                            val fallbackAnchor = pendingAudioSegments
                                .map { it.first }
                                .filter { it in 1L..playhead }
                                .maxOrNull()
                                ?: playhead.takeIf { it > 0L }
                                ?: pendingAudioSegments.first().first
                            anchorAndFlushPendingAudio(fallbackAnchor)
                        }
                    }
                } else {
                    if (controller.sessionState.enabledTrackTypes == 1) {
                        return
                    }
                    if (!segment.isInitSegment && !baseOffsetAnchored) {
                        anchorAndFlushPendingAudio(segment.timeRangeStartMs)
                    }
                    videoBuffer.appendSegment(segment.data)
                }
            }

            is SabrEvent.EndOfTrack -> {
                Log.d(TAG, "End of track")
                isRunning = false
                if (!baseOffsetAnchored && pendingAudioSegments.isNotEmpty()) {
                    anchorAndFlushPendingAudio(pendingAudioSegments.first().first)
                }
                audioBuffer.signalEndOfStream()
                videoBuffer.signalEndOfStream()
                onEndOfTrack?.invoke()
            }

            is SabrEvent.Error -> {
                Log.e(TAG, "SABR error: code=${event.code}, msg=${event.message}, recoverable=${event.recoverable}")
                consecutiveErrors++
                if (!event.recoverable || consecutiveErrors >= MAX_FOLLOW_UP_ERRORS) {
                    onError?.invoke(event.code, event.message, false)
                } else {
                    onError?.invoke(event.code, event.message, true)
                }
            }

            is SabrEvent.Redirect -> {
                Log.d(TAG, "Redirected to new URL")
            }

            is SabrEvent.BackoffRequired -> {
                Log.d(TAG, "Backoff: ${event.delayMs}ms")
            }

            is SabrEvent.ReloadRequired -> {
                Log.w(TAG, "Reload required: ${event.reason}")
                startPlayerResponseReload(event)
            }

            is SabrEvent.SeekDirective -> {
                Log.d(TAG, "Server seek directive: ${event.targetMs}ms")
            }

            is SabrEvent.AttestationNeeded -> {
                if (event.required) {
                    refreshPoToken(urgent = true)
                } else {
                    // A pending verdict alongside media is normal, so this must not be treated as a
                    // fault on its own. Recovering from a verdict that never resolves requires
                    // rotating the visitor identity (a re-minted token keeps the same visitorData and
                    // draws the same verdict), which is not implemented yet.
                    Log.d(TAG, "PoToken attestation is pending; waiting for the server verdict")
                }
            }
        }
    }

    private fun refreshPoToken(urgent: Boolean) {
        val existing = poTokenRefreshJob
        if (existing != null && existing.isActive) {
            // An attestation-required refresh must not be satisfied by a non-urgent mint
            // already in flight — that one can return the same cached (rejected) token.
            if (!urgent || poTokenRefreshUrgent) return
            existing.cancel()
            poTokenRefreshJob = null
        }
        poTokenRefreshUrgent = urgent
        poTokenRefreshJob =
            scope?.async(Dispatchers.IO) {
                val videoId = controller.sessionState.videoId
                val streamingToken =
                    try {
                        val minter = poTokens
                        if (minter == null || controller.sessionState.visitorId.isBlank()) {
                            null
                        } else {
                            // An urgent refresh follows a verdict against the token in hand: attest afresh.
                            if (urgent) minter.invalidate()
                            // Bound to the visitor the session was opened for, as the session token is.
                            minter.mint(vibe.tube.youtube.potoken.BotGuardCodec.visitorId(controller.sessionState.visitorId) ?: videoId)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "PoToken refresh threw: ${e.message}")
                        null
                    }
                if (!streamingToken.isNullOrEmpty()) {
                    controller.sessionState.poToken = streamingToken
                    Log.w(TAG, "PoToken refreshed for $videoId (urgent=$urgent)")
                    PoTokenRefreshResult(success = true, required = urgent)
                } else if (urgent) {
                    onError?.invoke(-5, "PoToken refresh failed while attestation required", false)
                    PoTokenRefreshResult(success = false, required = true)
                } else {
                    PoTokenRefreshResult(success = false, required = false)
                }
            }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startPlayerResponseReload(event: SabrEvent.ReloadRequired) {
        if (playerResponseReloadJob?.isActive == true) return
        val resolver = reloadResolver
        // A protection verdict against the token is not cured by asking for the same player response again.
        val protectionVerdict = event.reloadToken == null && event.reason.startsWith("Stream protection")
        if (resolver == null || protectionVerdict || playerResponseReloads >= MAX_PLAYER_RESPONSE_RELOADS) {
            Log.e(TAG, "SABR reload budget spent ($playerResponseReloads/$MAX_PLAYER_RESPONSE_RELOADS) — giving up")
            isRunning = false
            audioBuffer.signalEndOfStream()
            videoBuffer.signalEndOfStream()
            onError?.invoke(-2, event.reason, false)
            return
        }

        playerResponseReloads++
        playerResponseReloadJob =
            scope?.async(Dispatchers.IO) {
                val fresh =
                    try {
                        resolver(event)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Player response reload failed", e)
                        null
                    } ?: run {
                        Log.e(TAG, "SABR reload could not resolve a fresh player response")
                        return@async false
                    }

                controller.sessionState.applyPlayerResponseReload(
                    streamingUrl = fresh.streamingUrl,
                    ustreamerConfig = fresh.ustreamerConfig,
                    poToken = fresh.poToken,
                    visitorId = fresh.visitorId,
                    cpn = fresh.cpn,
                    audioItag = fresh.audioItag,
                    audioLmt = fresh.audioLmt,
                    videoItag = fresh.videoItag,
                    videoLmt = fresh.videoLmt,
                    audioTrackId = fresh.audioTrackId,
                    audioXtags = fresh.audioXtags,
                    videoXtags = fresh.videoXtags,
                )
                Log.w(
                    TAG,
                    "Reload formats: audio=${fresh.audioItag}/${fresh.audioLmt} " +
                        "video=${fresh.videoItag}/${fresh.videoLmt} track='${fresh.audioTrackId}' " +
                        "audioXtags='${fresh.audioXtags}'",
                )
                // Clear the controller's wedge counter/reload latch now that the fresh session is
                // installed, so medialess responses seen during the reload window don't immediately
                // re-trip the non-recoverable wedge on the resumed session.
                controller.onPlayerResponseReloaded()
                Log.w(
                    TAG,
                    "Player response reloaded in place at ${controller.sessionState.playheadPositionMs}ms " +
                        "(attempt $playerResponseReloads/$MAX_PLAYER_RESPONSE_RELOADS)",
                )
                true
            }
    }

    private fun anchorAndFlushPendingAudio(anchorMs: Long) {
        val requestedStartMs = controller.sessionState.playheadPositionMs.coerceAtLeast(0L)
        baseOffsetMs = when {
            anchorMs > 0L -> anchorMs
            requestedStartMs > 0L -> baseOffsetMs.coerceAtLeast(requestedStartMs)
            else -> 0L
        }
        baseOffsetAnchored = true
        if (pendingAudioSegments.isNotEmpty()) {
            for ((_, bytes) in pendingAudioSegments) {
                audioBuffer.appendSegment(bytes)
            }
            pendingAudioSegments.clear()
        }
        Log.d(TAG, "SABR timeline anchored at ${baseOffsetMs}ms")
        onBaseOffsetAnchored?.invoke(baseOffsetMs)
    }

    private suspend fun startFollowUpLoop() {
        var lastRequestAtMs = System.currentTimeMillis()
        var firstIteration = true
        var pacedMedialessStreak = 0
        while (isRunning && consecutiveErrors < MAX_FOLLOW_UP_ERRORS) {
            val needImmediateFollowUp = firstIteration && bufferedAheadMs(controller.sessionState) <= 0L
            firstIteration = false
            if (!needImmediateFollowUp) delay(POLL_INTERVAL_MS)
            if (!isRunning) break

            val reloadJob = playerResponseReloadJob
            if (reloadJob != null) {
                val reloaded =
                    try {
                        reloadJob.await()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Player response reload wait failed", e)
                        false
                    }
                if (playerResponseReloadJob === reloadJob) playerResponseReloadJob = null
                if (!reloaded) {
                    isRunning = false
                    audioBuffer.signalEndOfStream()
                    videoBuffer.signalEndOfStream()
                    onError?.invoke(-2, "Unable to reload SABR player response", false)
                    break
                }
                continue
            }

            // Pace requests by the server's readahead targets instead of hammering:
            // request only when the buffered lead over the playhead drops below target,
            // with a periodic heartbeat so the server can send policy/END_OF_TRACK parts.
            val state = controller.sessionState
            val now = System.currentTimeMillis()

            // GVS URLs die at their expire= timestamp (~6h); re-extract before mid-play 403s
            val expiresAtMs = state.urlExpiresAtMs()
            if (expiresAtMs > 0 && now >= expiresAtMs - URL_EXPIRY_MARGIN_MS) {
                Log.w(TAG, "SABR URL expiring (${(expiresAtMs - now) / 1000}s left) — requesting re-extraction")
                onError?.invoke(-4, "SABR streaming URL expiring", false)
                break
            }

            val maxGapMs =
                (state.maxTimeSinceLastRequestMs.takeIf { it > 0 } ?: DEFAULT_MAX_REQUEST_GAP_MS)
                    .coerceAtLeast(MIN_HEARTBEAT_GAP_MS)
            val heartbeatDue = now - lastRequestAtMs >= maxGapMs
            val bufferedMs = bufferedAheadMs(state)
            if (!heartbeatDue && bufferedMs >= targetReadaheadMs(state)) {
                continue
            }

            val refreshJob = poTokenRefreshJob
            if (refreshJob != null) {
                val refreshResult =
                    try {
                        refreshJob.await()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // Distinguish our own cancellation from a superseded refresh job:
                        // an urgent re-attest cancels the non-urgent mint it replaces.
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (poTokenRefreshJob === refreshJob) poTokenRefreshJob = null
                        continue
                    } catch (e: Exception) {
                        Log.w(TAG, "PoToken refresh wait failed", e)
                        PoTokenRefreshResult(success = false, required = true)
                    }
                if (poTokenRefreshJob === refreshJob) poTokenRefreshJob = null
                if (!refreshResult.success && refreshResult.required) {
                    break
                }
            }

            try {
                controller.requestNextSegments()
                lastRequestAtMs = System.currentTimeMillis()
                if (controller.lastResponseHadMedia) {
                    pacedMedialessStreak = 0
                } else if (bufferedAheadMs(state) >= HEALTHY_BUFFER_MS) {
                    // Server paced an empty response while we already hold healthy readahead: back off instead of polling rapidly.
                    pacedMedialessStreak = (pacedMedialessStreak + 1).coerceAtMost(4)
                    val paceDelay = (HEALTHY_BUFFER_BACKOFF_MS * pacedMedialessStreak)
                        .coerceAtMost(MAX_HEALTHY_BUFFER_BACKOFF_MS)
                    delay(paceDelay)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Follow-up request failed", e)
                consecutiveErrors++
                if (consecutiveErrors >= MAX_FOLLOW_UP_ERRORS) {
                    onError?.invoke(-1, "Too many consecutive errors", false)
                    break
                }
                delay(1000L * consecutiveErrors)
            }
        }
    }

    private fun bufferedAheadMs(state: vibe.tube.player.sabr.core.SabrSessionState): Long {
        val audioEndMs =
            state.audioBufferedRanges.maxOfOrNull { it.startTimeMs + it.durationMs }
                ?: return 0L
        // Audio-only mode: video lead is frozen by design — pace by audio alone
        if (state.enabledTrackTypes == 1) return audioEndMs - state.playheadPositionMs
        val videoEndMs =
            state.videoBufferedRanges.maxOfOrNull { it.startTimeMs + it.durationMs }
                ?: return 0L
        return minOf(audioEndMs, videoEndMs) - state.playheadPositionMs
    }

    private fun targetReadaheadMs(state: vibe.tube.player.sabr.core.SabrSessionState): Long =
        minOf(state.targetAudioReadaheadMs, state.targetVideoReadaheadMs)
            .coerceAtLeast(MIN_TARGET_READAHEAD_MS)

    private data class PoTokenRefreshResult(
        val success: Boolean,
        val required: Boolean,
    )
}
