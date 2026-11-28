package vibe.tube.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import vibe.tube.R
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.VideoCard
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.theme.Spacing

@Composable
internal fun ContinueWatching(entries: List<vibe.tube.youtube.model.VideoItem>, onHistory: () -> Unit) {
    if (entries.isEmpty()) return
    val videos = entries.take(10)
    Column(Modifier.fillMaxWidth().padding(top = 0.dp, bottom = Spacing.xs)) {
        Row(Modifier.fillMaxWidth().padding(start = Spacing.sm, end = 0.dp, top = Spacing.xs, bottom = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Surface(
                color = if (vibe.tube.ui.theme.LocalClassicPalette.current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = if (vibe.tube.ui.theme.LocalClassicPalette.current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onTertiaryContainer,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val iconSize = with(androidx.compose.ui.platform.LocalDensity.current) { MaterialTheme.typography.titleSmall.fontSize.toDp() }
                    VIconImage(VIcon.History, null, Modifier.size(iconSize))
                    Text(stringResource(R.string.continue_watching), style = MaterialTheme.typography.titleSmallEmphasized)
                }
            }
            Spacer(Modifier.weight(1f))
            TooltipIconButton(VIcon.ChevronRight, stringResource(R.string.library_history), onHistory)
        }
        // The feed grid pads its sides by the gutter; the row grows back over it so cards scroll to the screen edge instead of being cut at the gutter.
        LazyRow(
            modifier = Modifier.layout { measurable, constraints ->
                val bleed = Spacing.gutter.roundToPx()
                val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + bleed * 2))
                layout(constraints.maxWidth, placeable.height) { placeable.place(-bleed, 0) }
            },
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            contentPadding = PaddingValues(horizontal = Spacing.gutter + Spacing.xs),
        ) {
            items(videos, key = { it.id }, contentType = { "continue_video" }) { video ->
                // M3 optical roundness: outer largeIncreased (20dp) − 8dp padding = medium (12dp) inner thumbnail.
                ElevatedCard(Modifier.width(260.dp), shape = MaterialTheme.shapes.largeIncreased) {
                    VideoCard(video, videos, Modifier.padding(Spacing.sm), uniformTitle = true, thumbnailShape = MaterialTheme.shapes.medium)
                }
            }
            item(key = "history") {
                Column(Modifier.width(96.dp).height(180.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    TooltipIconButton(VIcon.ArrowForward, stringResource(R.string.library_history), onHistory)
                    Text(stringResource(R.string.library_history), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
