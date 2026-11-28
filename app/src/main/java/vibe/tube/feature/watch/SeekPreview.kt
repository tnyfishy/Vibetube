package vibe.tube.feature.watch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.request.allowHardware
import vibe.tube.R
import vibe.tube.youtube.player.Storyboard

/**
 * Floating seek preview riding above the scrubber while dragging: shows the storyboard frame (when available)
 * together with a tabular timestamp pill, active chapter title, and a fine-scrubbing indicator.
 */
@Composable
internal fun SeekPreview(
    storyboard: Storyboard?,
    positionMs: Long,
    durationMs: Long,
    chapterTitle: String? = null,
    fineScrubbing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val level = remember(storyboard) { storyboard?.level(maxWidth = with(density) { PreviewWidth.roundToPx() }) }
    val frame = if (storyboard != null && level != null) storyboard.frameAt(level, positionMs, durationMs) else null
    val shown = remember(storyboard) { mutableStateOf<Pair<ImageBitmap, Storyboard.Frame>?>(null) }
    val sheet by produceState<ImageBitmap?>(null, frame?.url) {
        val url = frame?.url ?: return@produceState
        val result = coil3.SingletonImageLoader.get(context).execute(
            coil3.request.ImageRequest.Builder(context).data(url).allowHardware(false).build(),
        )
        value = (result as? coil3.request.SuccessResult)?.image?.let { (it as? coil3.BitmapImage)?.bitmap?.asImageBitmap() }
    }
    val bmp = sheet
    if (bmp != null && frame != null) shown.value = bmp to frame

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (level != null && frame != null) {
            Canvas(
                Modifier
                    .shadow(8.dp, PreviewShape, clip = false)
                    .width(PreviewWidth)
                    .aspectRatio(level.width.toFloat() / level.height)
                    .clip(PreviewShape)
                    .background(Color.Black)
                    .border(1.5.dp, Color.White.copy(alpha = 0.92f), PreviewShape),
            ) {
                val (bitmap, at) = shown.value ?: return@Canvas
                if (at.x + at.width > bitmap.width || at.y + at.height > bitmap.height) return@Canvas
                drawImage(
                    bitmap,
                    srcOffset = IntOffset(at.x, at.y),
                    srcSize = IntSize(at.width, at.height),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                )
            }
        }
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.80f),
            contentColor = Color.White,
            modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    formatTime(positionMs),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                )
                if (fineScrubbing) {
                    Text(
                        stringResource(R.string.player_fine_scrub),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        maxLines = 1,
                    )
                }
            }
        }
        if (!chapterTitle.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.Black.copy(alpha = 0.72f),
                contentColor = Color.White,
            ) {
                Text(
                    chapterTitle,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 176.dp).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

internal val PreviewWidth = 156.dp
private val PreviewShape = RoundedCornerShape(14.dp)
