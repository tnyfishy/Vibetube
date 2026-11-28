package vibe.tube.feature.watch.ambient

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.common.Player
import androidx.media3.common.MediaItem



import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch


data class AmbientFrameState(
    val frame: ImageBitmap? = null,
    
    val supported: Boolean = true,
)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun rememberAmbientFrame(
    playerView: PlayerView,
    active: Boolean,
    isPlayingProvider: () -> Boolean = {
        playerView.player?.isPlaying == true
    },
): AmbientFrameState {
    val player = playerView.player
    var revision by remember(player) { mutableIntStateOf(0) }
    var rendered by remember(player) { mutableStateOf(player?.playbackState == Player.STATE_READY) }
    var state by remember(player, active, revision) { mutableStateOf(AmbientFrameState()) }
    val currentIsPlayingProvider by rememberUpdatedState(isPlayingProvider)
    val lifecycleOwner = LocalLifecycleOwner.current
    // The running pipeline, so a seek can ask it for a fresh frame instead of restarting it from black.
    val pipelineRef = remember(player) { arrayOfNulls<AmbientPipeline>(1) }

    DisposableEffect(player, active) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                rendered = false
                revision++
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // Seeking (scrubbing fires this many times) keeps the glow on screen and lets it blend to the new
                // frame; restarting the pipeline here dropped it to black on every seek, which made it flicker.
                pipelineRef[0]?.refreshRequested = true
            }

            override fun onRenderedFirstFrame() {
                // ExoPlayer reports a first frame again after every seek; only the video's very first one starts the
                // pipeline, later ones just ask it for a fresh frame.
                if (rendered) {
                    pipelineRef[0]?.refreshRequested = true
                    return
                }
                rendered = true
                revision++
            }
        }
        if (active) {
            rendered = player?.playbackState == Player.STATE_READY
            player?.addListener(listener)
        }
        onDispose { player?.removeListener(listener) }
    }

    LaunchedEffect(active, playerView, player, lifecycleOwner, revision, rendered) {
        if (!active || !rendered) {
            state = AmbientFrameState()
            return@LaunchedEffect
        }



        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val pipeline = AmbientPipeline()
            pipelineRef[0] = pipeline


            coroutineScope {




                launch { pipeline.runCapture(playerView, currentIsPlayingProvider) }
                launch { pipeline.runSmoothing { state = it } }
            }
        }
    }

    return state
}

private const val AMBIENT_EDGE_ALPHA = 0.58f
private const val AMBIENT_EDGE_KNEE = 0.30f

@Composable
fun VideoAmbientBackground(
    frame: ImageBitmap?,
    videoAspect: Float?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black),
    ) {
        if (frame != null) {
            Image(
                bitmap = frame,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.matchParentSize(),
            )
        }
        AmbientEdgeMask(
            videoAspect = videoAspect,
            modifier = Modifier.matchParentSize(),
        )
    }
}


@Composable
private fun AmbientEdgeMask(
    videoAspect: Float?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier.drawWithCache {
                val aspect = videoAspect ?: (16f / 9f)
                val w = size.width
                val h = size.height
                val vw = minOf(w, h * aspect)
                val vh = vw / aspect
                val left = (w - vw) / 2f
                val right = left + vw
                val top = (h - vh) / 2f
                val bottom = top + vh

                val edge = Color.Black.copy(alpha = AMBIENT_EDGE_ALPHA)
                val knee = Color.Black.copy(alpha = AMBIENT_EDGE_ALPHA * 0.5f)
                val outIn = arrayOf(0f to edge, AMBIENT_EDGE_KNEE to knee, 1f to Color.Transparent)
                val inOut = arrayOf(0f to Color.Transparent, 1f - AMBIENT_EDGE_KNEE to knee, 1f to edge)

                val leftBrush = if (left > 0f) Brush.horizontalGradient(*outIn, startX = 0f, endX = left) else null
                val rightBrush = if (right < w) Brush.horizontalGradient(*inOut, startX = right, endX = w) else null
                val topBrush = if (top > 0f) Brush.verticalGradient(*outIn, startY = 0f, endY = top) else null
                val bottomBrush = if (bottom < h) Brush.verticalGradient(*inOut, startY = bottom, endY = h) else null

                onDrawBehind {
                    leftBrush?.let { drawRect(it, size = Size(left, h)) }
                    rightBrush?.let { drawRect(it, topLeft = Offset(right, 0f), size = Size(w - right, h)) }
                    topBrush?.let { drawRect(it, size = Size(w, top)) }
                    bottomBrush?.let { drawRect(it, topLeft = Offset(0f, bottom), size = Size(w, h - bottom)) }
                }
            },
    )
}
