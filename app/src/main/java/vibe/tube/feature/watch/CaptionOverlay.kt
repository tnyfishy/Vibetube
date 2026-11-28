package vibe.tube.feature.watch

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import vibe.tube.data.settings.SubtitleBackground
import vibe.tube.data.settings.SubtitleColor
import vibe.tube.player.ActiveCaption
import vibe.tube.player.CaptionCue
import vibe.tube.player.captionAt

data class SubtitleStyle(
    val size: Int = 100,
    val color: SubtitleColor = SubtitleColor.White,
    val background: SubtitleBackground = SubtitleBackground.Semi,
)

val LocalSubtitleStyle = staticCompositionLocalOf { SubtitleStyle() }

@Composable
internal fun CaptionOverlay(cues: List<CaptionCue>, player: Player, raised: Boolean, modifier: Modifier = Modifier) {
    val style = LocalSubtitleStyle.current
    var caption by remember(cues) { mutableStateOf<ActiveCaption?>(null) }
    LaunchedEffect(cues, player) {
        while (cues.isNotEmpty()) {
            val next = cues.captionAt(player.currentPosition)
            if (next != caption) caption = next
            delay(if (player.isPlaying) 40L else 160L)
        }
    }
    val shown = caption ?: return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val bottom by animateDpAsState(if (raised) 68.dp else 14.dp, vibe.tube.ui.theme.VibeMotion.fastSpatial(), label = "captionLift")
        // Sized to the picture: 4% of a 16:9 player's width. A full-screen landscape player is far wider than it is
        // tall, so there the height sets the size, or a sentence would fill half the picture.
        val inline = minOf(maxWidth.value * 0.04f, maxHeight.value * 0.0711f)
        val wide = maxWidth > maxHeight && maxHeight > 300.dp
        val base = if (wide) minOf(inline, maxHeight.value * 0.048f) else inline
        val fontSize = (base * style.size / 100f).coerceIn(11f, 48f)
        val shadow = if (style.background == SubtitleBackground.None) Shadow(Color.Black, Offset.Zero, 9f) else null
        val textColor = Color(style.color.argb)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 28.dp, end = 28.dp, bottom = bottom)
                .background(Color.Black.copy(alpha = style.background.alpha), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                text = shown.primary,
                color = textColor,
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.24f).sp,
                textAlign = TextAlign.Center,
                style = TextStyle(shadow = shadow),
            )
            shown.secondary?.let { original ->
                val secondarySize = (fontSize * 0.78f).coerceIn(10f, 36f)
                Text(
                    text = original,
                    color = textColor.copy(alpha = 0.78f),
                    fontSize = secondarySize.sp,
                    lineHeight = (secondarySize * 1.2f).sp,
                    textAlign = TextAlign.Center,
                    style = TextStyle(shadow = shadow),
                )
            }
        }
    }
}
