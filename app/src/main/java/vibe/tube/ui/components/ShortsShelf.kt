package vibe.tube.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vibe.tube.R
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeShape
import vibe.tube.youtube.model.VideoItem

private val ShortCardScrimColors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
private val ShortsRowCacheWindow = LazyLayoutCacheWindow(aheadFraction = 1.25f, behindFraction = 0.5f)

@Composable
fun ShortSearchCard(video: VideoItem, actions: VideoActions = LocalVideoActions.current) {
    val cardShape = VibeShape.card
    val urls = remember(video.id) { thumbnailCandidates(video, compact = true) }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(cardShape)
            .bouncyClickable(cardShape) { actions.play(video, listOf(video)) },
    ) {
        RemoteImage(
            urls = urls,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            Modifier.matchParentSize().drawWithCache {
                val scrim = Brush.verticalGradient(ShortCardScrimColors, startY = size.height * 0.52f)
                onDrawBehind { drawRect(scrim) }
            },
        )
        Text(
            video.title,
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(Spacing.sm),
        )
    }
}

@Composable
fun ShortsShelf(shorts: List<VideoItem>, modifier: Modifier = Modifier, actions: VideoActions = LocalVideoActions.current) {
    val rowState = rememberLazyListState()
    val cardShape = VibeShape.card
    Column(modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.padding(start = Spacing.xs, top = Spacing.xs, bottom = Spacing.sm),
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(VibeShape.expressiveBadge)
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.Center,
            ) {
                VIconImage(vibe.tube.ui.VIcon.Shorts, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(R.string.nav_shorts),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
        }
        LazyRow(
            state = rowState,
            cacheWindow = ShortsRowCacheWindow,
            contentPadding = PaddingValues(horizontal = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            itemsIndexed(shorts, key = { _, v -> v.id }, contentType = { _, _ -> "short_card" }) { index, video ->
                val urls = remember(video.id) { thumbnailCandidates(video, compact = true) }
                Box(
                    Modifier
                        .width(136.dp)
                        .aspectRatio(9f / 16f)
                        .clip(cardShape)
                        .bouncyClickable(cardShape) {
                            actions.play(video, shorts.drop(index) + shorts.take(index))
                        },
                ) {
                    RemoteImage(
                        urls = urls,
                        contentDescription = null,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                    )
                    Box(
                        Modifier.matchParentSize().drawWithCache {
                            val scrim = Brush.verticalGradient(ShortCardScrimColors, startY = size.height * 0.52f)
                            onDrawBehind { drawRect(scrim) }
                        },
                    )
                    Text(
                        video.title,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomStart).padding(Spacing.sm),
                    )
                }
            }
        }
    }
}
