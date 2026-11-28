package vibe.tube.ui.components

import androidx.compose.runtime.Composable
import coil3.request.allowHardware
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val artworkColors = android.util.LruCache<String, Int>(64)

/**
 * The colour an artwork is known by: the hue that carries most vivid, mid-tone pixels, or the plain average when the
 * image has no real colour. Read from a 64-pixel decode off the main thread and cached per URL; null until known.
 */
@Composable
fun rememberArtworkColor(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { artworkColors.get(it) }?.let { Color(it) }) }
    LaunchedEffect(url) {
        if (url == null || color != null) return@LaunchedEffect
        val request = coil3.request.ImageRequest.Builder(context).data(url).size(64)
            .allowHardware(false).build()
        val result = runCatching { coil3.SingletonImageLoader.get(context).execute(request) }.getOrNull()
        val image = (result as? coil3.request.SuccessResult)?.image ?: return@LaunchedEffect
        val argb = withContext(Dispatchers.Default) {
            val bitmap = image.toBitmapSafely() ?: return@withContext null
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            dominantColor(pixels)
        } ?: return@LaunchedEffect
        artworkColors.put(url, argb)
        color = Color(argb)
    }
    return color
}

private fun coil3.Image.toBitmapSafely(): android.graphics.Bitmap? = runCatching {
    val bitmap = (this as? coil3.BitmapImage)?.bitmap ?: return@runCatching null
    if (bitmap.config == android.graphics.Bitmap.Config.HARDWARE) bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bitmap
}.getOrNull()

/** The dominant vivid colour of [pixels] (ARGB), weighting each by its saturation and how far it is from black or white. */
fun dominantColor(pixels: IntArray): Int {
    val buckets = 24
    val weight = FloatArray(buckets)
    val sums = Array(buckets) { FloatArray(3) }
    var r0 = 0f; var g0 = 0f; var b0 = 0f; var n = 0
    val hsl = FloatArray(3)
    for (p in pixels) {
        if ((p ushr 24) < 128) continue
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        r0 += r; g0 += g; b0 += b; n++
        androidx.core.graphics.ColorUtils.RGBToHSL(r, g, b, hsl)
        val w = hsl[1] * (1f - kotlin.math.abs(2f * hsl[2] - 1f))
        if (w < 0.08f) continue
        val i = ((hsl[0] / 360f) * buckets).toInt().coerceIn(0, buckets - 1)
        weight[i] += w
        sums[i][0] += r * w; sums[i][1] += g * w; sums[i][2] += b * w
    }
    if (n == 0) return 0xFF808080.toInt()
    val best = weight.indices.maxBy { weight[it] }
    // Too little real colour: the image is greyscale, so its average stands for it.
    if (weight[best] < n * 0.02f) return android.graphics.Color.rgb((r0 / n).toInt(), (g0 / n).toInt(), (b0 / n).toInt())
    val s = sums[best]
    return android.graphics.Color.rgb((s[0] / weight[best]).toInt(), (s[1] / weight[best]).toInt(), (s[2] / weight[best]).toInt())
}
