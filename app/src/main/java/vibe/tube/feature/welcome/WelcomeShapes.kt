@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package vibe.tube.feature.welcome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Cubic
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.MutableCubic
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Writes normalized (0..1) cubics into [path], scaled to [size]. */
internal fun cubicsToPath(cubics: List<Cubic>, size: Size, path: Path = Path()): Path {
    path.rewind()
    if (cubics.isEmpty()) return path
    val w = size.width
    val h = size.height
    path.moveTo(cubics[0].anchor0X * w, cubics[0].anchor0Y * h)
    cubics.forEach { c ->
        path.cubicTo(
            c.control0X * w, c.control0Y * h,
            c.control1X * w, c.control1Y * h,
            c.anchor1X * w, c.anchor1Y * h,
        )
    }
    path.close()
    return path
}

internal fun RoundedPolygon.toComposePath(size: Size, path: Path = Path()) = cubicsToPath(cubics, size, path)

/** Zero-allocation morph path writer reusing [scratch] and [path] across frames for 120Hz swipes. */
internal fun Morph.toComposePath(
    progress: Float,
    size: Size,
    path: Path = Path(),
    scratch: MutableCubic = MutableCubic(),
): Path {
    path.rewind()
    val w = size.width
    val h = size.height
    var first = true
    forEachCubic(progress, scratch) { c ->
        if (first) {
            path.moveTo(c.anchor0X * w, c.anchor0Y * h)
            first = false
        }
        path.cubicTo(
            c.control0X * w, c.control0Y * h,
            c.control1X * w, c.control1Y * h,
            c.anchor1X * w, c.anchor1Y * h,
        )
    }
    if (!first) path.close()
    return path
}

@Composable
private fun rememberPhase(periodMs: Int, label: String): () -> Float {
    if (vibe.tube.ui.theme.LocalReducedMotion.current) return { 0f }
    val clock = rememberInfiniteTransition(label = label)
    val value = clock.animateFloat(
        0f,
        (2 * PI).toFloat(),
        infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart),
        label = "${label}Phase",
    )
    return { value.value }
}

/**
 * Ambient organic corner blobs that shift tonal colour cleanly across pages.
 * Zero shader or object allocations per frame.
 */
@Composable
internal fun WelcomeShapes(
    position: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val phase = rememberPhase(18_000, "organicWelcome")
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme.primary, scheme.tertiary, scheme.secondary) {
        listOf(scheme.primary, scheme.tertiary, scheme.secondary)
    }
    Box(
        modifier.fillMaxSize().drawWithCache {
            val path = Path()
            val n = 16
            val angles = FloatArray(n) { (it * 2 * PI / n).toFloat() }
            val xs = FloatArray(n)
            val ys = FloatArray(n)
            fun contour(centerX: Float, centerY: Float, radius: Float, p: Float) {
                for (i in 0 until n) {
                    val a = angles[i]
                    val r = radius * (1f + .10f * sin(3 * a + p) + .055f * cos(2 * a - p))
                    xs[i] = centerX + r * cos(a)
                    ys[i] = centerY + r * sin(a)
                }
                path.rewind()
                path.moveTo((xs[n - 1] + xs[0]) / 2, (ys[n - 1] + ys[0]) / 2)
                for (i in 0 until n) {
                    val next = (i + 1) % n
                    path.quadraticTo(xs[i], ys[i], (xs[i] + xs[next]) / 2, (ys[i] + ys[next]) / 2)
                }
                path.close()
            }
            onDrawBehind {
                val p = phase()
                val pos = position().coerceAtLeast(0f)
                val idx = floor(pos).toInt()
                val frac = (pos - idx).coerceIn(0f, 1f)
                val accentA = lerp(palette[idx % palette.size], palette[(idx + 1) % palette.size], frac)
                val accentB = lerp(palette[(idx + 1) % palette.size], palette[(idx + 2) % palette.size], frac)

                val radius = size.minDimension * .30f
                contour(size.width * .04f, size.height * .08f, radius, p)
                drawPath(path, accentA.copy(alpha = .11f))
                contour(size.width * .96f, size.height * .92f, radius * 1.06f, -p)
                drawPath(path, accentB.copy(alpha = .09f))
            }
        },
    )
}

private class Floater(
    val polygon: RoundedPolygon,
    val x: Float,
    val y: Float,
    val sizeDp: Float,
    val depth: Float,
    val spin: Float,
    val tone: Int,
    val filled: Boolean,
)

/**
 * Small expressive shapes in the outer margins swaying softly with parallax as [position] changes.
 */
@Composable
internal fun FloatingShapes(position: () -> Float, modifier: Modifier = Modifier, visibility: () -> Float = { 1f }) {
    val phase = rememberPhase(22_000, "floaters")
    val scheme = MaterialTheme.colorScheme
    val tones = remember(scheme.primary, scheme.tertiary, scheme.secondary) {
        listOf(scheme.primary, scheme.tertiary, scheme.secondary)
    }
    val floaters = remember {
        listOf(
            Floater(MaterialShapes.Flower, .08f, .31f, 32f, 1.0f, 1f, 0, true),
            Floater(MaterialShapes.Heart, .90f, .15f, 22f, 1.2f, -.7f, 2, true),
            Floater(MaterialShapes.Pill, .92f, .31f, 28f, .7f, -1f, 2, false),
            Floater(MaterialShapes.Gem, .07f, .70f, 26f, .8f, -.8f, 1, false),
            Floater(MaterialShapes.Triangle, .93f, .69f, 24f, 1.1f, .6f, 0, true),
            Floater(MaterialShapes.SoftBurst, .50f, .81f, 22f, .9f, -1.2f, 1, false),
        )
    }
    Box(
        modifier.fillMaxSize().drawWithCache {
            val sizesPx = FloatArray(floaters.size) { floaters[it].sizeDp.dp.toPx() }
            val paths = floaters.mapIndexed { i, f -> f.polygon.normalized().toComposePath(Size(sizesPx[i], sizesPx[i])) }
            val stroke = Stroke(2.dp.toPx())
            val bob = 6.dp.toPx()
            val sway = 24.dp.toPx()
            onDrawBehind {
                val shown = visibility()
                if (shown <= .01f) return@onDrawBehind
                val pos = position()
                val t = phase()
                val deg = Math.toDegrees(t.toDouble()).toFloat()
                for (i in floaters.indices) {
                    val f = floaters[i]
                    val s = sizesPx[i]
                    val x = f.x * size.width - sin(pos * PI.toFloat() / 2f + i) * sway * f.depth
                    val y = f.y * size.height + sin(t * 2 + i * 1.3f) * bob
                    val color = tones[f.tone]
                    translate(x - s / 2f, y - s / 2f) {
                        rotate(f.spin * (deg + pos * 42f), pivot = Offset(s / 2f, s / 2f)) {
                            if (f.filled) drawPath(paths[i], color.copy(alpha = .15f * shown))
                            else drawPath(paths[i], color.copy(alpha = .28f * shown), style = stroke)
                        }
                    }
                }
            }
        },
    )
}
