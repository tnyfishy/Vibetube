package vibe.tube.feature.watch.ambient

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

private const val SAMPLE_W = 96
private const val SAMPLE_H = 54
private const val DISPLAY_W = 32
private const val DISPLAY_H = 18


private const val DECIMATION = 3

private const val CAPTURE_MS_ASYNC = 80L
private const val CAPTURE_MS_BLOCKING = 160L
private const val IDLE_MS = 200L


private const val SMOOTH_TICK_MS = 32L
private const val SMOOTH_IDLE_TICK_MS = 64L
private const val SMOOTH_TAU_MS = 100f


private const val CONVERGENCE_EPS = 0.0015f

private const val BLUR_RADIUS_PX = 2
private const val BLUR_PASSES = 3

private const val AMBIENT_GAIN = 0.56f


internal const val FRAME_CHANGE_THRESHOLD = 4


internal const val CHANGE_SAMPLE_STEP = 7


private const val MAX_BACKOFF_MULTIPLIER = 8L

private const val CAPTURE_OK = 0
private const val CAPTURE_RETRY = 1
private const val CAPTURE_UNSUPPORTED = 2

private const val LINEAR_LUT_SIZE = 4096


private val SRGB_TO_LINEAR =
    FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }


private val LINEAR_TO_SRGB =
    IntArray(LINEAR_LUT_SIZE + 1) { i ->
        val c = i / LINEAR_LUT_SIZE.toFloat()
        val s = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
        (s * 255f + 0.5f).toInt().coerceIn(0, 255)
    }


internal class AmbientPipeline(
    private val pixelDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val sample = Bitmap.createBitmap(SAMPLE_W, SAMPLE_H, Bitmap.Config.ARGB_8888)
    private val samplePixels = IntArray(SAMPLE_W * SAMPLE_H)
    private val previousPixels = IntArray(SAMPLE_W * SAMPLE_H)
    private val handler = Handler(Looper.getMainLooper())

    private val cells = DISPLAY_W * DISPLAY_H
    private val targetGrid = FloatArray(cells * 3)
    private val currentGrid = FloatArray(cells * 3)
    private val scratchGrid = FloatArray(cells * 3)
    private val stagingGrid = FloatArray(cells * 3)
    private val outPixels = IntArray(cells)

    private val buffers =
        arrayOf(
            Bitmap.createBitmap(DISPLAY_W, DISPLAY_H, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(DISPLAY_W, DISPLAY_H, Bitmap.Config.ARGB_8888),
        )
    private var bufferIndex = 0

    private var hasPreviousSample = false
    private var hasTarget = false
    private var seeded = false
    private var supported = true
    private var consecutiveFailures = 0

    /** Set after a seek: the next frame is read even while paused, and blended in like any other. */
    @Volatile var refreshRequested = false

    suspend fun runCapture(
        playerView: PlayerView,
        isPlaying: () -> Boolean,
    ) {
        while (currentCoroutineContext().isActive && supported) {
            val surface = playerView.videoSurfaceView
            val playing = isPlaying()
            var cadence = IDLE_MS
            if ((playing || !hasTarget || refreshRequested) && playerView.player?.playbackState == androidx.media3.common.Player.STATE_READY && surface != null && surface.width > 0 && surface.height > 0) {
                val base = if (surface is TextureView) CAPTURE_MS_BLOCKING else CAPTURE_MS_ASYNC
                when (captureSurface(surface, sample, handler)) {
                    CAPTURE_OK -> {
                        consecutiveFailures = 0
                        refreshRequested = false
                        cadence = base


                        val accepted = withContext(pixelDispatcher) { computeTarget() }
                        if (accepted) {
                            stagingGrid.copyInto(targetGrid)
                            hasTarget = true
                        }
                    }

                    CAPTURE_UNSUPPORTED -> {
                        supported = false
                    }

                    else -> {
                        consecutiveFailures++
                        val multiplier =
                            (1L shl consecutiveFailures.coerceAtMost(3))
                                .coerceAtMost(MAX_BACKOFF_MULTIPLIER)
                        cadence = base * multiplier
                    }
                }
            }
            delay(cadence)
        }
    }

    
    private fun computeTarget(): Boolean {
        sample.getPixels(samplePixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
        val changed =
            !hasPreviousSample ||
                meanAbsDiff(samplePixels, previousPixels) >= FRAME_CHANGE_THRESHOLD
        if (!changed) return false


        samplePixels.copyInto(previousPixels)
        hasPreviousSample = true

        decimateToLinear(samplePixels, stagingGrid)
        boxBlurLinear(stagingGrid, scratchGrid, DISPLAY_W, DISPLAY_H, BLUR_RADIUS_PX, BLUR_PASSES)
        return true
    }

    suspend fun runSmoothing(emit: (AmbientFrameState) -> Unit) {
        var last = SystemClock.elapsedRealtime()
        while (currentCoroutineContext().isActive) {
            if (!hasTarget) {
                delay(SMOOTH_IDLE_TICK_MS)
                last = SystemClock.elapsedRealtime()
                continue
            }
            if (!seeded) {
                targetGrid.copyInto(currentGrid)
                seeded = true
                emit(publish())
                delay(SMOOTH_TICK_MS)
                last = SystemClock.elapsedRealtime()
                continue
            }

            val now = SystemClock.elapsedRealtime()
            val dt = (now - last).coerceIn(1L, 500L)
            last = now
            val alpha = 1f - exp(-dt.toFloat() / SMOOTH_TAU_MS)

            if (step(currentGrid, targetGrid, alpha)) {
                emit(publish())
                delay(SMOOTH_TICK_MS)
            } else {
                delay(SMOOTH_IDLE_TICK_MS)
                last = SystemClock.elapsedRealtime()
            }
        }
    }

    
    internal suspend fun publish(): AmbientFrameState {
        val frame = withContext(pixelDispatcher) { encodeFrame() }
        return AmbientFrameState(frame = frame, supported = supported)
    }

    
    private fun encodeFrame(): ImageBitmap {
        encodeToPixels(currentGrid, outPixels)
        bufferIndex = bufferIndex xor 1
        val bitmap = buffers[bufferIndex]
        bitmap.setPixels(outPixels, 0, DISPLAY_W, 0, 0, DISPLAY_W, DISPLAY_H)
        return bitmap.asImageBitmap()
    }
}


internal fun step(
    current: FloatArray,
    target: FloatArray,
    alpha: Float,
): Boolean {
    var moved = false
    for (i in current.indices) {
        val delta = target[i] - current[i]
        if (abs(delta) > CONVERGENCE_EPS) {
            current[i] += delta * alpha
            moved = true
        } else {
            current[i] = target[i]
        }
    }
    return moved
}


private fun decimateToLinear(
    src: IntArray,
    dst: FloatArray,
) {
    val n = (DECIMATION * DECIMATION).toFloat()
    var o = 0
    for (y in 0 until DISPLAY_H) {
        for (x in 0 until DISPLAY_W) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (dy in 0 until DECIMATION) {
                var idx = (y * DECIMATION + dy) * SAMPLE_W + x * DECIMATION
                for (dx in 0 until DECIMATION) {
                    val c = src[idx++]
                    r += SRGB_TO_LINEAR[(c shr 16) and 0xFF]
                    g += SRGB_TO_LINEAR[(c shr 8) and 0xFF]
                    b += SRGB_TO_LINEAR[c and 0xFF]
                }
            }
            dst[o++] = r / n
            dst[o++] = g / n
            dst[o++] = b / n
        }
    }
}

internal fun boxBlurLinear(
    buf: FloatArray,
    scratch: FloatArray,
    w: Int,
    h: Int,
    radius: Int,
    passes: Int,
) {
    if (radius <= 0 || w <= 0 || h <= 0) return
    repeat(passes) {
        blurAxisLinear(buf, scratch, w, h, radius, horizontal = true)
        blurAxisLinear(scratch, buf, w, h, radius, horizontal = false)
    }
}

private fun blurAxisLinear(
    src: FloatArray,
    dst: FloatArray,
    w: Int,
    h: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val lines = if (horizontal) h else w
    val span = if (horizontal) w else h
    for (line in 0 until lines) {
        for (i in 0 until span) {
            var r = 0f
            var g = 0f
            var b = 0f
            var n = 0
            for (k in -radius..radius) {
                val j = (i + k).coerceIn(0, span - 1)
                val o = (if (horizontal) line * w + j else j * w + line) * 3
                r += src[o]
                g += src[o + 1]
                b += src[o + 2]
                n++
            }
            val o = (if (horizontal) line * w + i else i * w + line) * 3
            dst[o] = r / n
            dst[o + 1] = g / n
            dst[o + 2] = b / n
        }
    }
}

private fun encodeToPixels(
    grid: FloatArray,
    out: IntArray,
) {
    for (i in out.indices) {
        val o = i * 3
        out[i] = (0xFF shl 24) or
            (linearToSrgb(grid[o] * AMBIENT_GAIN) shl 16) or
            (linearToSrgb(grid[o + 1] * AMBIENT_GAIN) shl 8) or
            linearToSrgb(grid[o + 2] * AMBIENT_GAIN)
    }
}


internal fun linearToSrgb(v: Float): Int = LINEAR_TO_SRGB[(v.coerceIn(0f, 1f) * LINEAR_LUT_SIZE + 0.5f).toInt()]

internal fun srgbToLinear(byteValue: Int): Float = SRGB_TO_LINEAR[byteValue.coerceIn(0, 255)]


internal fun meanAbsDiff(
    current: IntArray,
    previous: IntArray,
): Int {
    var sum = 0L
    var count = 0
    var i = 0
    while (i < current.size) {
        val a = current[i]
        val b = previous[i]
        sum += abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
        sum += abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
        sum += abs((a and 0xFF) - (b and 0xFF))
        count += 3
        i += CHANGE_SAMPLE_STEP
    }
    return if (count == 0) 0 else (sum / count).toInt()
}

private suspend fun captureSurface(
    surface: View,
    dst: Bitmap,
    handler: Handler,
): Int =
    suspendCancellableCoroutine { cont ->
        try {
            when {
                surface is TextureView -> {
                    if (surface.isAvailable) {
                        surface.getBitmap(dst)
                        cont.resume(CAPTURE_OK)
                    } else {
                        cont.resume(CAPTURE_RETRY)
                    }
                }

                surface is SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> {
                    val holderSurface = surface.holder?.surface
                    if (holderSurface != null && holderSurface.isValid) {
                        PixelCopy.request(
                            surface,
                            dst,
                            { result ->
                                cont.resume(
                                    when (result) {
                                        PixelCopy.SUCCESS -> CAPTURE_OK
                        PixelCopy.ERROR_SOURCE_INVALID -> CAPTURE_RETRY
                                        else -> CAPTURE_RETRY
                                    },
                                )
                            },
                            handler,
                        )
                    } else {
                        cont.resume(CAPTURE_RETRY)
                    }
                }

                else -> {
                    cont.resume(CAPTURE_RETRY)
                }
            }
        } catch (t: Throwable) {
            cont.resume(CAPTURE_RETRY)
        }
    }
