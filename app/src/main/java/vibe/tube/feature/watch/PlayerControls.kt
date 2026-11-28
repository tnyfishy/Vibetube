@file:OptIn(UnstableApi::class)

package vibe.tube.feature.watch

import vibe.tube.ui.theme.Sizing

import androidx.compose.foundation.layout.windowInsetsPadding

import androidx.compose.foundation.layout.union

import androidx.compose.foundation.layout.only

import androidx.compose.foundation.layout.navigationBars

import androidx.compose.foundation.layout.displayCutout

import androidx.compose.foundation.layout.WindowInsetsSides

import androidx.compose.foundation.layout.WindowInsets

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import vibe.tube.R
import vibe.tube.core.PlaybackFailure
import vibe.tube.player.PlayerPhase
import vibe.tube.player.PlayerUiState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.MediaOverlayColors
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeMotion
import java.util.Locale

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

@Composable
fun failureText(failure: PlaybackFailure): Pair<String, String> {
    val (title, body) = when (failure) {
        PlaybackFailure.LoginRequired -> R.string.play_err_login_title to R.string.play_err_login_body
        PlaybackFailure.BotCheck -> R.string.play_err_bot_title to R.string.play_err_bot_body
        PlaybackFailure.AgeRestricted -> R.string.play_err_age_title to R.string.play_err_age_body
        PlaybackFailure.RegionBlocked -> R.string.play_err_region_title to R.string.play_err_region_body
        PlaybackFailure.Private -> R.string.play_err_private_title to R.string.play_err_private_body
        PlaybackFailure.MembersOnly -> R.string.play_err_members_title to R.string.play_err_members_body
        PlaybackFailure.Removed -> R.string.play_err_removed_title to R.string.play_err_removed_body
        PlaybackFailure.Unavailable -> R.string.play_err_unavailable_title to R.string.play_err_unavailable_body
        PlaybackFailure.Upcoming -> R.string.play_err_upcoming_title to R.string.play_err_upcoming_body
        PlaybackFailure.LiveUnsupported -> R.string.play_err_live_title to R.string.play_err_live_body
        PlaybackFailure.DrmUnsupported -> R.string.play_err_drm_title to R.string.play_err_drm_body
        PlaybackFailure.NoCompatibleStream -> R.string.play_err_nostream_title to R.string.play_err_nostream_body
        PlaybackFailure.CipherUnsupported -> R.string.play_err_cipher_title to R.string.play_err_cipher_body
        PlaybackFailure.Expired -> R.string.play_err_expired_title to R.string.play_err_expired_body
        PlaybackFailure.Network -> R.string.play_err_network_title to R.string.play_err_network_body
    }
    return stringResource(title) to stringResource(body)
}

@Composable
fun VideoSurface(
    player: Player,
    state: PlayerUiState,
    showControls: Boolean,
    onCollapse: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOptions: () -> Unit,
    onPip: (() -> Unit)?,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekBy: (Long) -> Long,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
    chapters: List<vibe.tube.player.Chapter> = emptyList(),
    onChapters: () -> Unit = {},
    onSelectQuality: (Int?) -> Unit = {},
    onSpeedOptions: () -> Unit = {},
    captionCues: List<vibe.tube.player.CaptionCue> = emptyList(),
    captionsAvailable: Boolean = false,
    captionsOn: Boolean = false,
    onToggleCaptions: () -> Unit = {},
    liveChatAvailable: Boolean = false,
    liveChatOpen: Boolean = false,
    onToggleLiveChat: () -> Unit = {},
    onUnlock: () -> Unit = {},
    channelHandle: String? = null,
    poster: @Composable () -> Unit = {},
) {
    var castOpen by remember { mutableStateOf(false) }
    if (castOpen) CastDialog(state.current?.id, state.current?.title.orEmpty(), { if (state.isPlaying) onTogglePlay() }) { castOpen = false }
    val surfaceBounds = LocalPlayerBounds.current
    var unlockVisible by remember { mutableStateOf(false) }
    var lockTap by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(state.screenLocked, lockTap) {
        if (state.screenLocked && unlockVisible) { delay(3_000); unlockVisible = false }
    }
    androidx.activity.compose.BackHandler(enabled = state.screenLocked) { onUnlock() }
    var controlsVisible by remember { mutableStateOf(true) }
    var interactions by remember { mutableFloatStateOf(0f) }
    val seekSeconds = LocalSeekSeconds.current
    val sideGestures = state.fullscreen && LocalFullscreenGestures.current
    val swipeToggle = LocalFullscreenSwipeToggle.current
    val fullscreenZones = state.fullscreen && (sideGestures || swipeToggle)
    var flashSide by remember { mutableStateOf(0) }
    var flashTotal by remember { mutableStateOf(0) }
    var flashKey by remember { mutableStateOf(0) }
    var flashVisible by remember { mutableStateOf(false) }
    var lastFlashAt by remember { mutableStateOf(0L) }
    val latestSeekBy by androidx.compose.runtime.rememberUpdatedState(onSeekBy)
    val latestSeekSeconds by androidx.compose.runtime.rememberUpdatedState(seekSeconds)
    LaunchedEffect(flashKey) {
        if (flashKey > 0) {
            flashVisible = true
            delay(SEEK_CHAIN_MS)
            flashVisible = false
        }
    }
    LaunchedEffect(controlsVisible, state.isPlaying, interactions) {
        if (controlsVisible && state.isPlaying) {
            delay(3_000)
            controlsVisible = false
        }
    }
    Box(
        modifier = modifier
            .onGloballyPositioned { surfaceBounds.coordinates = it; surfaceBounds.measured = it.boundsInWindow() }
            .background(MediaOverlayColors.videoBackground)
            .then(if (state.fullscreen || state.screenLocked) Modifier else dragModifier)
            .pointerInput(state.screenLocked) {
                if (state.screenLocked) return@pointerInput
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                fun seekAt(x: Float) {
                    val side = if (x < size.width / 2) -1 else 1
                    val now = android.os.SystemClock.uptimeMillis()
                    val continuing = flashVisible && side == flashSide && now - lastFlashAt < SEEK_CHAIN_MS
                    val applied = latestSeekBy(side * latestSeekSeconds * 1000L)
                    val seconds = kotlin.math.abs(applied).let { (it / 1000f).roundToInt() }
                    if (seconds == 0 && !continuing) return
                    flashTotal = if (continuing) flashTotal + seconds else seconds
                    flashSide = side
                    lastFlashAt = now
                    flashKey += 1
                    // Seeking leaves the controls as they were: hidden ones stay hidden while the video plays on,
                    // shown ones stay up a little longer.
                    if (controlsVisible) interactions += 1f
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    waitForUpOrCancellation() ?: return@awaitEachGesture
                    // While a double-tap seek is still on screen, each further tap seeks again rather than toggling the controls.
                    if (flashVisible && android.os.SystemClock.uptimeMillis() - lastFlashAt < SEEK_CHAIN_MS) {
                        seekAt(down.position.x)
                        return@awaitEachGesture
                    }
                    val second = withTimeoutOrNull(doubleTapTimeout) { awaitFirstDown(requireUnconsumed = false) }
                    if (second == null) {
                        controlsVisible = !controlsVisible
                        return@awaitEachGesture
                    }
                    seekAt(second.position.x)
                    waitForUpOrCancellation()
                }
            },
    ) {
        val sharedVideo = LocalPlayerVideo.current
        if (sharedVideo != null) sharedVideo(player, Modifier.fillMaxSize(), state.fullscreen && state.ambientFullscreen) else PlayerVideoView(player, Modifier.fillMaxSize(), state.fullscreen && state.ambientFullscreen)
        poster()
        val listening = state.current?.takeIf { LocalListenOnly.current && !state.isLive || state.audioOnly }
        // The mini player is too small for the label: its own buttons sit where the label would.
        if (listening != null) ListenOnlyPoster(listening, Modifier.fillMaxSize(), label = (state.expanded || state.fullscreen) && !controlsVisible)
        if (fullscreenZones && !state.screenLocked) FullscreenGestureZones(brightnessVolume = sideGestures, centerDrag = if (swipeToggle) dragModifier else null)
        val flashBias by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (flashSide < 0) -0.5f else 0.5f,
            animationSpec = tween(if (flashVisible) 160 else 0),
            label = "seekCardSide",
        )
        AnimatedVisibility(
            visible = flashVisible,
            enter = fadeIn(tween(80)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.align(BiasAlignment(flashBias, 0f)),
        ) {
            val appear = remember { androidx.compose.animation.core.Animatable(0.88f) }
            LaunchedEffect(Unit) {
                appear.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 520f))
            }
            
            val numberStyle = (if (state.fullscreen) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall)
                .copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum")
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .graphicsLayer { scaleX = appear.value; scaleY = appear.value }
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(if (state.fullscreen) 28.dp else 18.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = if (state.fullscreen) 22.dp else 12.dp, vertical = if (state.fullscreen) 14.dp else 7.dp),
            ) {
                VIconImage(if (flashSide < 0) VIcon.FastRewind else VIcon.FastForward, null, Modifier.size(if (state.fullscreen) 54.dp else 30.dp), tint = androidx.compose.ui.graphics.Color.White)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clipToBounds(), contentAlignment = Alignment.CenterEnd) {
                        androidx.compose.animation.AnimatedContent(
                            targetState = flashTotal,
                            transitionSpec = {
                                (androidx.compose.animation.slideInVertically(tween(180)) { it } + fadeIn(tween(180))) togetherWith
                                    (androidx.compose.animation.slideOutVertically(tween(180)) { -it } + fadeOut(tween(120))) using
                                    androidx.compose.animation.SizeTransform(clip = false)
                            },
                            contentAlignment = Alignment.CenterEnd,
                            label = "seekCardNumber",
                        ) { total ->
                            Text(total.toString(), style = numberStyle, color = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                    Spacer(Modifier.width(if (state.fullscreen) 5.dp else 3.dp))
                    Text(
                        stringResource(R.string.player_seek_unit),
                        style = numberStyle,
                        color = androidx.compose.ui.graphics.Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        val busy = state.phase.isBusy
        if (busy && state.error == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularWavyProgressIndicator(
                    modifier = Modifier.size(52.dp),
                    color = androidx.compose.ui.graphics.Color.White,
                    trackColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.25f),
                )
                

            }
        }
        val error = state.error
        if (state.phase == PlayerPhase.Error && error != null && showControls) {
            val (title, body) = failureText(error.failure)
            Column(
                Modifier
                    .fillMaxSize()
                    .background(MediaOverlayColors.scrim)
                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterVertically),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MediaOverlayColors.onScrim, textAlign = TextAlign.Center)
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MediaOverlayColors.onScrim,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Button(shapes = ButtonDefaults.shapes(), onClick = { if (error.failure == PlaybackFailure.LoginRequired) onLogin() else onRetry() }) {
                    Text(
                        stringResource(
                            if (error.failure == PlaybackFailure.LoginRequired) R.string.action_sign_in else R.string.action_retry,
                        ),
                    )
                }
            }
        }
        if (!state.inPip && !state.screenLocked) {
            val shown = !state.screenLocked && showControls && controlsVisible && state.phase != PlayerPhase.Error
            val controlsAlpha = androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (shown) 1f else 0f,
                animationSpec = tween(if (shown) 150 else 200),
                label = "controlsAlpha",
            )
            // Persistent hairline progress indicator at the bottom edge when controls fade out.
            if (showControls && !state.isLive && state.phase != PlayerPhase.Error && state.durationMs > 0L) {
                val hairlineColor = MaterialTheme.colorScheme.primary.let { pr ->
                    val grey = pr.red == pr.green && pr.green == pr.blue
                    if (grey || MaterialTheme.colorScheme.surface.luminance() > 0.5f) vibe.tube.ui.components.WordmarkRed else pr
                }
                val durationF = state.durationMs.coerceAtLeast(1L).toFloat()
                val playedF = (state.positionMs / durationF).coerceIn(0f, 1f)
                val bufferedF = (state.bufferedMs / durationF).coerceIn(playedF, 1f)
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .graphicsLayer { alpha = (1f - controlsAlpha.value * 1.4f).coerceIn(0f, 1f) }
                        .drawBehind {
                            drawRect(Color.White.copy(alpha = 0.18f))
                            if (bufferedF > playedF) {
                                drawRect(
                                    Color.White.copy(alpha = 0.34f),
                                    size = androidx.compose.ui.geometry.Size(size.width * bufferedF, size.height),
                                )
                            }
                            drawRect(
                                hairlineColor,
                                size = androidx.compose.ui.geometry.Size(size.width * playedF, size.height),
                            )
                        },
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) { if (controlsAlpha.value > 0.001f) placeable.place(0, 0) }
                    }
                    .graphicsLayer {
                        alpha = controlsAlpha.value
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                    },
            ) {
                Controls(
                    state, onCollapse, onToggleFullscreen, onOptions, onPip, onTogglePlay, onNext, onPrevious, onSeek,
                    onInteract = { interactions += 1f },
                    controlsVisible = shown,
                    chapters = chapters,
                    onChapters = onChapters,
                    onSelectQuality = onSelectQuality,
                    onSpeedOptions = onSpeedOptions,
                    captionsAvailable = captionsAvailable,
                    captionsOn = captionsOn,
                    onToggleCaptions = onToggleCaptions,
                    liveChatAvailable = liveChatAvailable,
                    liveChatOpen = liveChatOpen,
                    onToggleLiveChat = onToggleLiveChat,
                    onCast = { castOpen = true },
                    onLock = onUnlock,
                    skipFlash = flashVisible,
                    channelHandle = channelHandle,
                    player = player,
                )
            }
        }
        if (showControls && captionsOn && captionCues.isNotEmpty() && !state.inPip) {
            CaptionOverlay(captionCues, player, raised = controlsVisible)
        }
        if (state.screenLocked && !state.inPip) {
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { unlockVisible = true; lockTap++ }, contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(visible = unlockVisible, enter = fadeIn(), exit = fadeOut()) {
                    Button(shapes = ButtonDefaults.shapes(), onClick = { unlockVisible = false; onUnlock() }) {
                        VIconImage(VIcon.Lock, null)
                        Text(stringResource(R.string.player_unlock), Modifier.padding(start = 8.dp))
                    }
                }
            }
        }

    }
}


private val ControlsEdge = 20.dp

val LocalSeekSeconds = androidx.compose.runtime.compositionLocalOf { 10 }

/** AI subtitles are on: subtitles in another language are translated into the viewer's as the video plays. */
val LocalCaptionAi = androidx.compose.runtime.compositionLocalOf { true }

/** Bilingual AI subtitles are on: shows both translated and original lines together. */
val LocalCaptionBilingual = androidx.compose.runtime.compositionLocalOf { false }

/** Audio only is on: the player shows the thumbnail over a video that is not loaded. */
val LocalListenOnly = androidx.compose.runtime.compositionLocalOf { false }

/** What the player shows while only the sound plays: the video's thumbnail, with a small sign that it is audio only. */
@Composable
internal fun ListenOnlyPoster(video: vibe.tube.youtube.model.VideoItem, modifier: Modifier = Modifier, label: Boolean = true) {
    Box(modifier.background(androidx.compose.ui.graphics.Color.Black)) {
        vibe.tube.ui.components.RemoteImage(
            urls = vibe.tube.ui.components.thumbnailCandidates(video),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
        val labelAlpha by androidx.compose.animation.core.animateFloatAsState(if (label) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "listenLabel")
        if (labelAlpha > 0f) androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.CircleShape,
            color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f),
            contentColor = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).graphicsLayer { alpha = labelAlpha },
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                vibe.tube.ui.components.VIconImage(vibe.tube.ui.VIcon.Headphones, null, Modifier.size(16.dp))
                Text(stringResource(R.string.action_listen_only), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private const val SEEK_CHAIN_MS = 900L

private fun speedLabel(v: Float): String = String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.') + "x"

/**
 * The speed playing now, always in sight at the top of the player; a tap opens the full speed page of the player
 * options. Off 1x the pill fills with the primary colour so a changed speed is never missed.
 */
@Composable
private fun SpeedButton(speed: Float, onClick: () -> Unit) {
    val changed = kotlin.math.abs(speed - 1f) > 0.005f
    val container by androidx.compose.animation.animateColorAsState(
        if (changed) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f),
        MaterialTheme.motionScheme.fastEffectsSpec(), label = "speedContainer",
    )
    val content by androidx.compose.animation.animateColorAsState(
        if (changed) MaterialTheme.colorScheme.onPrimary else MediaOverlayColors.onScrim,
        MaterialTheme.motionScheme.fastEffectsSpec(), label = "speedContent",
    )
    Box(Modifier.height(Sizing.minTouchTarget).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Surface(
            onClick = onClick,
            shape = androidx.compose.foundation.shape.CircleShape,
            color = container,
            contentColor = content,
            modifier = Modifier.height(28.dp),
        ) {
            androidx.compose.animation.AnimatedContent(
                speedLabel(speed),
                Modifier.padding(horizontal = 8.dp).wrapContentHeight(Alignment.CenterVertically),
                transitionSpec = { (fadeIn(tween(150)) togetherWith fadeOut(tween(90))) },
                label = "speedLabel",
            ) { label ->
                Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum"), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Controls(
    state: PlayerUiState,
    onCollapse: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOptions: () -> Unit,
    onPip: (() -> Unit)?,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onInteract: () -> Unit,
    controlsVisible: Boolean = true,
    chapters: List<vibe.tube.player.Chapter> = emptyList(),
    onChapters: () -> Unit = {},
    onSelectQuality: (Int?) -> Unit = {},
    onSpeedOptions: () -> Unit = {},
    onCast: () -> Unit = {},
    captionsAvailable: Boolean = false,
    captionsOn: Boolean = false,
    onToggleCaptions: () -> Unit = {},
    liveChatAvailable: Boolean = false,
    liveChatOpen: Boolean = false,
    onToggleLiveChat: () -> Unit = {},
    onLock: () -> Unit = {},
    skipFlash: Boolean = false,
    channelHandle: String? = null,
    player: androidx.media3.common.Player,
) {
    val controlDensity = androidx.compose.ui.platform.LocalDensity.current
    val controlDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    val safeInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)
    val balancedInset = with(controlDensity) { maxOf(safeInsets.getLeft(controlDensity, controlDirection), safeInsets.getRight(controlDensity, controlDirection)).toDp() }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var fineScrubbing by remember { mutableStateOf(false) }
    val duration = state.durationMs.coerceAtLeast(1)
    val fraction = if (dragging) dragValue else (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val bufferedFraction = (state.bufferedMs.toFloat() / duration).coerceIn(fraction, 1f)
    val latestDuration by androidx.compose.runtime.rememberUpdatedState(duration)
    val latestSeek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    val latestInteract by androidx.compose.runtime.rememberUpdatedState(onInteract)
    val latestChapters by androidx.compose.runtime.rememberUpdatedState(chapters)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val busy = state.phase.isBusy
    val playAlpha by androidx.compose.animation.core.animateFloatAsState(if (busy) 0f else 1f, tween(160), label = "playAlpha")
    val sideAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (skipFlash) 0f else 1f,
        animationSpec = if (skipFlash) tween(90) else tween(420, delayMillis = 140),
        label = "sideAlpha",
    )
    val scrimBrush = remember {
        androidx.compose.ui.graphics.Brush.verticalGradient(
            0.0f to Color.Black.copy(alpha = 0.64f),
            0.28f to Color.Black.copy(alpha = 0.22f),
            0.62f to Color.Black.copy(alpha = 0.24f),
            1.0f to Color.Black.copy(alpha = 0.80f),
        )
    }
    Box(Modifier.fillMaxSize().background(scrimBrush)) {
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopCenter)
                .then(if (state.fullscreen) Modifier.padding(horizontal = balancedInset).windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top)) else Modifier)
                .padding(horizontal = Spacing.xs, vertical = if (state.fullscreen) Spacing.xs else 0.dp),
            verticalAlignment = if (state.fullscreen) Alignment.Top else Alignment.CenterVertically,
        ) {
            TooltipIconButton(VIcon.KeyboardArrowDown, stringResource(R.string.action_minimize), onCollapse, tint = MediaOverlayColors.onScrim)
            if (state.fullscreen) {
                Column(Modifier.weight(1f).padding(horizontal = Spacing.xs)) {
                    Text(
                        state.current?.title.orEmpty(),
                        modifier = Modifier.height(Sizing.minTouchTarget).wrapContentHeight(Alignment.CenterVertically),
                        style = MaterialTheme.typography.titleMedium,
                        color = MediaOverlayColors.onScrim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val channel = channelHandle?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { "@${it.removePrefix("@")}" }
                        ?: state.current?.channelName
                    if (!channel.isNullOrBlank()) Text(
                        channel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MediaOverlayColors.onScrim.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else Spacer(Modifier.weight(1f))
            if (state.fullscreen) TooltipIconButton(VIcon.Lock, stringResource(R.string.player_lock), { onInteract(); onLock() }, tint = MediaOverlayColors.onScrim, animateIcon = true)
            if (state.fullscreen && liveChatAvailable) {
                TooltipIconButton(
                    VIcon.Comment,
                    stringResource(R.string.live_chat_title),
                    { onInteract(); onToggleLiveChat() },
                    tint = if (liveChatOpen) MaterialTheme.colorScheme.primary else MediaOverlayColors.onScrim,
                )
            }
            if (!state.isLive) SpeedButton(state.speed) { onInteract(); onSpeedOptions() }
            TooltipIconButton(VIcon.Cast, "Cast", { onInteract(); onCast() }, tint = MediaOverlayColors.onScrim)
            if (captionsAvailable) {
                vibe.tube.ui.components.StateIconButton(vibe.tube.ui.components.StateIcons.Subtitles, captionsOn,
                    { onInteract(); onToggleCaptions() }, tint = MediaOverlayColors.onScrim)
            }
            if (onPip != null) {
                TooltipIconButton(VIcon.PictureInPicture, stringResource(R.string.action_pip), onPip, tint = MediaOverlayColors.onScrim)
            }
            TooltipIconButton(VIcon.Settings, stringResource(R.string.player_options), { onInteract(); onOptions() }, tint = MediaOverlayColors.onScrim)
        }
        val centerAlpha by androidx.compose.animation.core.animateFloatAsState(if (dragging) 0f else 1f, androidx.compose.animation.core.tween(150), label = "centerAlpha")
        Row(
            Modifier.align(Alignment.Center).graphicsLayer { alpha = centerAlpha },
            horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.graphicsLayer { alpha = sideAlpha }) {
                TooltipIconButton(VIcon.SkipPrevious, stringResource(R.string.action_previous), { if (sideAlpha > 0.5f) { onInteract(); onPrevious() } }, tint = MediaOverlayColors.onScrim)
            }
            val playPress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val playProgress by vibe.tube.ui.components.rememberPressProgress(playPress, enabled = !busy)
            val playScale = 1f - 0.14f * playProgress
            val playCorner = 32.dp - 12.dp * playProgress
            val playLabel = stringResource(if (state.isPlaying) R.string.action_pause else R.string.action_play)
            val latestToggle by androidx.compose.runtime.rememberUpdatedState(onTogglePlay)
            val latestInteractPlay by androidx.compose.runtime.rememberUpdatedState(onInteract)
            Box(
                Modifier
                    .size(64.dp)
                    
                    .graphicsLayer { scaleX = playScale; scaleY = playScale; alpha = playAlpha * sideAlpha }
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(playCorner))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(
                        interactionSource = playPress,
                        indication = null,
                        enabled = !busy,
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = playLabel,
                    ) { latestInteractPlay(); latestToggle() }
                    .semantics {
                        role = androidx.compose.ui.semantics.Role.Button
                        contentDescription = playLabel
                    },
                contentAlignment = Alignment.Center,
            ) {
                vibe.tube.ui.components.SwappingIcon(
                    if (state.isPlaying) VIcon.Pause else VIcon.PlayArrowFilled,
                    null,
                    Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Box(Modifier.graphicsLayer { alpha = sideAlpha }) {
                TooltipIconButton(VIcon.SkipNext, stringResource(R.string.action_next), { if (sideAlpha > 0.5f) { onInteract(); onNext() } }, tint = MediaOverlayColors.onScrim)
            }
        }
        

        val horizontalEdge = if (state.fullscreen) ControlsEdge else 12.dp
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(if (state.fullscreen) Modifier.padding(horizontal = balancedInset).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier)
                .padding(start = horizontalEdge, end = horizontalEdge, bottom = if (state.fullscreen) 6.dp else 0.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = if (state.fullscreen) vibe.tube.ui.components.WavyInset else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                if (state.isLive) {
                    Text(stringResource(R.string.badge_live), color = MediaOverlayColors.onScrim, style = MaterialTheme.typography.labelLarge)
                } else {
                    val shownMs = if (dragging) (dragValue * duration).toLong() else state.positionMs
                    Text(
                        "${formatTime(shownMs)} / ${formatTime(state.durationMs)}",
                        color = MediaOverlayColors.onScrim,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    )
                    val chapterIndex = vibe.tube.player.Chapters.currentIndex(chapters, shownMs)
                    if (chapterIndex >= 0) {
                        Box(
                            Modifier
                                .padding(horizontal = Spacing.sm)
                                .size(3.dp)
                                .background(MediaOverlayColors.onScrim.copy(alpha = 0.8f), androidx.compose.foundation.shape.CircleShape),
                        )
                        Row(
                            Modifier
                                .weight(1f, fill = false)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { onInteract(); onChapters() }
                                .padding(horizontal = Spacing.sm, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                chapters[chapterIndex].title,
                                color = MediaOverlayColors.onScrim,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            VIconImage(VIcon.ArrowForward, null, Modifier.size(14.dp), tint = MediaOverlayColors.onScrim)
                        }
                    }
                }
                }
            Row(verticalAlignment = Alignment.CenterVertically) {
                var qualityOpen by remember { mutableStateOf(false) }
                LaunchedEffect(qualityOpen) {
                    while (qualityOpen) { onInteract(); kotlinx.coroutines.delay(1000) }
                }
                // Audio only fetches no video, so there is no resolution to pick: the button fades and folds away.
                val listening = (LocalListenOnly.current && !state.isLive) || state.audioOnly
                LaunchedEffect(listening) { if (listening) qualityOpen = false }
                // The pill keeps what it showed while it leaves (switching the source clears the resolution), and the
                // springs never overshoot, so it fades and folds away in one smooth movement.
                var shownQuality by remember { mutableStateOf(state.selectedHeight to state.activeHeight) }
                if (!listening) shownQuality = state.selectedHeight to state.activeHeight
                androidx.compose.animation.AnimatedVisibility(
                    visible = !listening,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 80)) +
                        androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 500f), initialScale = 0.85f) +
                        androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 500f), expandFrom = Alignment.End),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                        androidx.compose.animation.scaleOut(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 500f), targetScale = 0.85f) +
                        androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 380f), shrinkTowards = Alignment.End),
                ) {
                Box {
                    QualityPill(shownQuality.first, shownQuality.second) { onInteract(); qualityOpen = true }
                    androidx.compose.material3.DropdownMenu(expanded = qualityOpen, onDismissRequest = { qualityOpen = false }, shape = vibe.tube.ui.theme.VibeShape.menu) {
                        @Composable
                        fun QualityItem(label: String, chosen: Boolean, onClick: () -> Unit) = androidx.compose.material3.DropdownMenuItem(
                            text = { Text(label, fontWeight = if (chosen) androidx.compose.ui.text.font.FontWeight.Bold else null) },
                            onClick = { qualityOpen = false; onClick() },
                            trailingIcon = if (chosen) { { VIconImage(VIcon.Check, null, Modifier.size(18.dp)) } } else null,
                        )
                        QualityItem(
                            state.activeHeight?.takeIf { state.selectedHeight == null }?.let { stringResource(R.string.quality_auto_active, it) }
                                ?: stringResource(R.string.quality_auto),
                            state.selectedHeight == null,
                        ) { onSelectQuality(null) }
                        state.qualities.forEach { height -> QualityItem(qualityLabel(height), state.selectedHeight == height) { onSelectQuality(height) } }
                    }
                }
                }
                vibe.tube.ui.components.StateIconButton(vibe.tube.ui.components.StateIcons.Fullscreen, state.fullscreen,
                    { onInteract(); onToggleFullscreen() }, tint = MediaOverlayColors.onScrim)
            }
            }
            if (!state.isLive) {
                val label = stringResource(R.string.player_seek_bar)
                val motion = MaterialTheme.motionScheme
                val density = androidx.compose.ui.platform.LocalDensity.current
                val insetPx = with(density) { vibe.tube.ui.components.WavyInset.toPx() }
                val fineThresholdPx = with(density) { 42.dp.toPx() }
                val isListening = (LocalListenOnly.current && !state.isLive) || state.audioOnly
                val reducedMotion = vibe.tube.ui.theme.LocalReducedMotion.current
                val waveAllowed = vibe.tube.ui.components.LocalWaveTravel.current && !reducedMotion
                val waveActive = waveAllowed && controlsVisible && state.isPlaying && !dragging
                val dragProgress by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (dragging) 1f else 0f,
                    animationSpec = motion.fastSpatialSpec(),
                    label = "scrubMorph",
                )
                val waveAmp by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (waveActive) (if (isListening) 2.2f else 1.4f) else 0f,
                    animationSpec = motion.fastEffectsSpec(),
                    label = "scrubWaveAmp",
                )
                val wavePhase = if (waveActive) {
                    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "scrubWave")
                    infinite.animateFloat(
                        initialValue = 0f,
                        targetValue = (2.0 * kotlin.math.PI).toFloat(),
                        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                            animation = tween(1_150, easing = androidx.compose.animation.core.LinearEasing),
                        ),
                        label = "scrubWavePhase",
                    )
                } else null
                val progressColor = MaterialTheme.colorScheme.primary.let { pr ->
                    val grey = pr.red == pr.green && pr.green == pr.blue
                    if (grey || MaterialTheme.colorScheme.surface.luminance() > 0.5f) vibe.tube.ui.components.WordmarkRed else pr
                }
                val trackColor = MediaOverlayColors.onScrim.copy(alpha = 0.26f)
                val bufferColor = MediaOverlayColors.onScrim.copy(alpha = 0.50f)
                val scrubberHeight = if (state.fullscreen) 40.dp else 34.dp
                val centerBias = if (state.fullscreen) 0.50f else 0.62f
                val activeChapterIndex = remember(chapters, fraction, duration) {
                    vibe.tube.player.Chapters.currentIndex(chapters, (fraction * duration).toLong())
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (state.fullscreen) Spacing.xs else 0.dp)
                        .height(scrubberHeight)
                        .semantics { contentDescription = label }
                        .pointerInput(player, insetPx, fineThresholdPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val usableW = (size.width - 2f * insetPx).coerceAtLeast(1f)
                                fun at(x: Float) = ((x - insetPx) / usableW).coerceIn(0f, 1f)
                                val mediaId = player.currentMediaItem?.mediaId
                                val canLivePreviewSeek = player.isCurrentMediaItemSeekable &&
                                    player.currentMediaItem?.localConfiguration?.uri?.scheme != "sabr"
                                val resume = player.playWhenReady
                                player.pause()
                                dragging = true
                                fineScrubbing = false
                                dragValue = at(down.position.x)
                                var scrubAnchorX = down.position.x
                                var scrubAnchorVal = dragValue
                                var lastChapter = vibe.tube.player.Chapters.currentIndex(latestChapters, (dragValue * latestDuration).toLong())
                                var lastPreview = 0L
                                try {
                                    if (canLivePreviewSeek) player.seekTo((dragValue * latestDuration).toLong())
                                    latestInteract()
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) { change.consume(); break }
                                        val lifted = (down.position.y - change.position.y) > fineThresholdPx
                                        if (lifted != fineScrubbing) {
                                            fineScrubbing = lifted
                                            scrubAnchorX = change.position.x
                                            scrubAnchorVal = dragValue
                                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        }
                                        val gain = if (fineScrubbing) 0.25f else 1f
                                        dragValue = (scrubAnchorVal + ((change.position.x - scrubAnchorX) / usableW) * gain).coerceIn(0f, 1f)
                                        val nextChapter = vibe.tube.player.Chapters.currentIndex(latestChapters, (dragValue * latestDuration).toLong())
                                        if (latestChapters.size > 1 && nextChapter != lastChapter && nextChapter >= 0) {
                                            lastChapter = nextChapter
                                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        }
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        if (canLivePreviewSeek && now - lastPreview >= 90L && player.currentMediaItem?.mediaId == mediaId) {
                                            player.seekTo((dragValue * latestDuration).toLong())
                                            lastPreview = now
                                        }
                                        change.consume()
                                        latestInteract()
                                    }
                                } finally {
                                    if (player.currentMediaItem?.mediaId == mediaId) {
                                        latestSeek((dragValue * latestDuration).toLong())
                                        player.playWhenReady = resume
                                    }
                                    dragging = false
                                    fineScrubbing = false
                                }
                            }
                        },
                ) {
                    if (dragging) {
                        val dragMs = (dragValue * duration).toLong()
                        val dragChapter = chapters.getOrNull(vibe.tube.player.Chapters.currentIndex(chapters, dragMs))?.title
                        val gapPx = with(density) { 10.dp.roundToPx() }
                        Box(Modifier.matchParentSize().layout { measurable, constraints ->
                            val p = measurable.measure(androidx.compose.ui.unit.Constraints())
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                val thumb = insetPx + (constraints.maxWidth - 2 * insetPx) * fraction
                                val x = (thumb - p.width / 2f).toInt().coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0))
                                p.place(x, -p.height - gapPx)
                            }
                        }) {
                            SeekPreview(
                                storyboard = state.storyboard,
                                positionMs = dragMs,
                                durationMs = state.durationMs,
                                chapterTitle = dragChapter,
                                fineScrubbing = fineScrubbing,
                            )
                        }
                    }
                    val hasGaps = chapters.size > 1
                    val wavePath = remember { androidx.compose.ui.graphics.Path() }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (hasGaps) Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen } else Modifier),
                    ) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            val left = insetPx
                            val right = size.width - insetPx
                            val usable = (right - left).coerceAtLeast(1f)
                            val x = left + usable * fraction.coerceIn(0f, 1f)
                            val bufX = left + usable * bufferedFraction.coerceIn(fraction, 1f)
                            val center = size.height * centerBias
                            val dragP = dragProgress.coerceIn(0f, 1.15f)
                            val strokeW = (3.5.dp + 3.5.dp * dragP).toPx()
                            val handleGap = (3.5.dp + 1.5.dp * dragP).toPx()
                            val handleW = (3.5.dp + 0.5.dp * dragP).toPx()
                            val handleH = (16.dp + 6.dp * dragP).toPx()
                            val trackClearance = handleGap + handleW / 2f + strokeW / 2f

                            // 1) Inactive background track (after handle gap)
                            val inactiveStart = (x + trackClearance).coerceAtMost(right)
                            if (right > inactiveStart) {
                                drawLine(
                                    trackColor,
                                    androidx.compose.ui.geometry.Offset(inactiveStart, center),
                                    androidx.compose.ui.geometry.Offset(right, center),
                                    strokeW,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }
                            // 2) Buffered segment (between handle gap and buffered edge)
                            if (bufX > inactiveStart) {
                                drawLine(
                                    bufferColor,
                                    androidx.compose.ui.geometry.Offset(inactiveStart, center),
                                    androidx.compose.ui.geometry.Offset(bufX, center),
                                    strokeW,
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                )
                            }
                            // 3) Active played track (smooth M3E wavy when playing, crisp straight bar when paused/scrubbing)
                            val activeEnd = (x - trackClearance).coerceAtLeast(left)
                            if (activeEnd > left) {
                                val ampPx = waveAmp.dp.toPx()
                                if (ampPx > 0.15f && activeEnd - left > 12.dp.toPx()) {
                                    val phase = wavePhase?.value ?: 0f
                                    val wavelength = 22.dp.toPx()
                                    val step = 3.dp.toPx()
                                    wavePath.rewind()
                                    var px = left
                                    var first = true
                                    while (px <= activeEnd) {
                                        val edgeFade = ((px - left) / 10.dp.toPx()).coerceIn(0f, 1f) *
                                            ((activeEnd - px) / 10.dp.toPx()).coerceIn(0f, 1f)
                                        val py = center + kotlin.math.sin(((px - left) / wavelength) * 2.0 * kotlin.math.PI - phase).toFloat() * ampPx * edgeFade
                                        if (first) { wavePath.moveTo(px, py); first = false } else wavePath.lineTo(px, py)
                                        px += step
                                    }
                                    wavePath.lineTo(activeEnd, center)
                                    drawPath(
                                        wavePath,
                                        color = progressColor,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                            width = strokeW,
                                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                                        ),
                                    )
                                } else {
                                    drawLine(
                                        progressColor,
                                        androidx.compose.ui.geometry.Offset(left, center),
                                        androidx.compose.ui.geometry.Offset(activeEnd, center),
                                        strokeW,
                                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                    )
                                }
                            }
                            // 4) Active chapter emphasis while scrubbing
                            if (dragging && chapters.size > 1 && activeChapterIndex >= 0) {
                                val chapStart = left + usable * (chapters[activeChapterIndex].startMs.toFloat() / duration).coerceIn(0f, 1f)
                                val chapEndMs = chapters.getOrNull(activeChapterIndex + 1)?.startMs ?: duration
                                val chapEnd = left + usable * (chapEndMs.toFloat() / duration).coerceIn(0f, 1f)
                                val segRight = activeEnd.coerceAtMost(chapEnd)
                                if (segRight > chapStart) {
                                    drawLine(
                                        progressColor,
                                        androidx.compose.ui.geometry.Offset(chapStart, center),
                                        androidx.compose.ui.geometry.Offset(segRight, center),
                                        strokeW + 2.dp.toPx(),
                                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                    )
                                }
                            }
                            // 5) M3 Expressive separated vertical handle
                            val handleRadius = androidx.compose.ui.geometry.CornerRadius(handleW / 2f)
                            drawRoundRect(
                                color = if (dragging) Color.White else progressColor,
                                topLeft = androidx.compose.ui.geometry.Offset(x - handleW / 2f, center - handleH / 2f),
                                size = androidx.compose.ui.geometry.Size(handleW, handleH),
                                cornerRadius = handleRadius,
                            )
                            if (dragging) {
                                drawRoundRect(
                                    color = progressColor,
                                    topLeft = androidx.compose.ui.geometry.Offset(x - handleW / 2f, center - handleH / 2f),
                                    size = androidx.compose.ui.geometry.Size(handleW, handleH),
                                    cornerRadius = handleRadius,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()),
                                )
                            }
                        }
                        if (chapters.size > 1) {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                val usable = (size.width - 2 * insetPx).coerceAtLeast(1f)
                                val gap = 3.dp.toPx()
                                val thumbX = insetPx + usable * fraction
                                val center = size.height * centerBias
                                chapters.drop(1).forEach { chapter ->
                                    val cx = insetPx + usable * (chapter.startMs.toFloat() / duration).coerceIn(0f, 1f)
                                    if (cx <= insetPx + gap || cx >= size.width - insetPx - gap) return@forEach
                                    if (kotlin.math.abs(cx - thumbX) < 8.dp.toPx()) return@forEach
                                    drawRect(
                                        color = Color.Black,
                                        topLeft = androidx.compose.ui.geometry.Offset(cx - gap / 2f, center - 8.dp.toPx()),
                                        size = androidx.compose.ui.geometry.Size(gap, 16.dp.toPx()),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.Clear,
                                    )
                                }
                            }
                        }
                    }
                }
            }

        }
    }
}

internal val LocalFullscreenVideoOffset = androidx.compose.runtime.staticCompositionLocalOf<() -> Float> { { 0f } }

internal val LocalPlayerVideo = androidx.compose.runtime.staticCompositionLocalOf<(@Composable (Player, Modifier, Boolean) -> Unit)?> { null }

@Composable
internal fun PlayerVideoHost(content: @Composable () -> Unit) {
    val video = remember { androidx.compose.runtime.movableContentOf<Player, Modifier, Boolean> { player, modifier, ambient -> PlayerVideoView(player, modifier, ambient) } }
    val bounds = remember { PlayerBounds() }
    androidx.compose.runtime.CompositionLocalProvider(LocalPlayerVideo provides video, LocalPlayerBounds provides bounds, content = content)
}

@Composable
private fun PlayerVideoView(player: Player, modifier: Modifier, ambient: Boolean) {
    var hostedView by remember { mutableStateOf<PlayerView?>(null) }
    val videoOffset = LocalFullscreenVideoOffset.current
    Box(modifier) {
        hostedView?.let { view ->
            val frame = vibe.tube.feature.watch.ambient.rememberAmbientFrame(view, ambient) { player.isPlaying }
            if (ambient) vibe.tube.feature.watch.ambient.VideoAmbientBackground(frame.frame,
                player.videoSize.let { if (it.height > 0) it.width.toFloat() * it.pixelWidthHeightRatio / it.height else null }, Modifier.fillMaxSize())
        }
        AndroidView(factory = { ctx ->
            (android.view.LayoutInflater.from(ctx).inflate(R.layout.vibe_player_view, null) as PlayerView).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                setKeepContentOnPlayerReset(true)
                hostedView = this
            }
        }, update = { view -> if (view.player !== player) view.player = player },
            onRelease = { view -> view.player = null; hostedView = null }, modifier = Modifier.fillMaxSize().graphicsLayer { translationY = videoOffset() })
    }
}

internal fun qualityLabel(height: Int): String = when {
    height >= 2160 -> "4K"
    height >= 1440 -> "2K"
    else -> "${height}p"
}

/**
 * The quality button names the resolution on screen: a filled pill when a quality is pinned, an outlined one marked
 * "Auto" while the player picks, so which of the two is in force reads at a glance.
 */
@Composable
private fun QualityPill(selected: Int?, active: Int?, onClick: () -> Unit) {
    val description = stringResource(R.string.player_quality)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(50)
    val shown = selected ?: active
    val pinned = selected != null
    val hd = (shown ?: 0) >= 720
    Row(
        Modifier
            .padding(horizontal = Spacing.xs)
            .height(28.dp)
            .clip(shape)
            .then(
                if (pinned) Modifier.background(MediaOverlayColors.onScrim, shape)
                else Modifier.border(1.5.dp, MediaOverlayColors.onScrim.copy(alpha = 0.85f), shape),
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val ink = if (pinned) androidx.compose.ui.graphics.Color.Black else MediaOverlayColors.onScrim
        // "AUTO" and the resolution are capitals and digits in two sizes, each centred in the row by its line box. The
        // smaller word's capitals then sit a little low (measured on device: about 0.22 sp per sp of size difference),
        // so it is lifted by that much to share the resolution's middle.
        val small = MaterialTheme.typography.labelSmall
        val large = MaterialTheme.typography.labelLarge
        val autoShift = with(androidx.compose.ui.platform.LocalDensity.current) { -androidx.compose.ui.unit.TextUnit((large.fontSize.value - small.fontSize.value) * 0.22f, androidx.compose.ui.unit.TextUnitType.Sp).toDp() }
        if (!pinned) Text(
            stringResource(R.string.quality_auto_short),
            style = small,
            color = ink.copy(alpha = 0.75f),
            modifier = Modifier.offset { androidx.compose.ui.unit.IntOffset(0, autoShift.roundToPx()) },
        )
        Text(
            shown?.let(::qualityLabel) ?: stringResource(R.string.quality_auto),
            style = large,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = ink,
        )
        if (hd && shown != null && shown < 1440) Text(
            "HD",
            Modifier.background(vibe.tube.ui.components.WordmarkRed, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = androidx.compose.ui.graphics.Color.White,
        )
    }
}
