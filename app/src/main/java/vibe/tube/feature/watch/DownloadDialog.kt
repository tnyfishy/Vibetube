package vibe.tube.feature.watch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vibe.tube.R
import vibe.tube.download.DownloadKind
import vibe.tube.download.DownloadPlanner
import vibe.tube.ui.components.ConnectedChoiceGroup
import vibe.tube.ui.components.vibeSegmentedColors
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.VideoItem
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DownloadDialog(
    video: VideoItem,
    onDismiss: () -> Unit,
    loadOptions: suspend () -> Result<DownloadPlanner.Options>,
    onChoose: (DownloadPlanner.Choice) -> Unit,
    videoOnly: Boolean = false,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    val options by produceState<Result<DownloadPlanner.Options>?>(null, attempt) {
        value = null
        value = loadOptions()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_title), style = MaterialTheme.typography.headlineSmallEmphasized) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(video.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val loaded = options
                when {
                    loaded == null -> Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            ContainedLoadingIndicator()
                            Text(stringResource(R.string.download_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    loaded.isFailure -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Text(stringResource(R.string.download_options_failed), style = MaterialTheme.typography.bodyMedium)
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) }
                    }
                    else -> {
                        val data = loaded.getOrThrow()
                        if (!videoOnly) {
                            ConnectedChoiceGroup(
                                options = listOf(0, 1),
                                selected = tab,
                                onSelect = { tab = it },
                                label = { idx -> stringResource(if (idx == 0) R.string.download_tab_video else R.string.download_tab_audio) },
                            )
                        }
                        LazyColumn(
                            Modifier.heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                        ) {
                            if (tab == 0 || videoOnly) {
                                itemsIndexed(data.videos, key = { _, it -> "${it.height}-${it.fps}" }, contentType = { _, _ -> "download_video_opt" }) { index, option ->
                                    OptionRow(
                                        title = option.label,
                                        detail = listOfNotNull(option.container, option.sizeBytes?.let(::formatSize)).joinToString(" · "),
                                        index = index,
                                        count = data.videos.size,
                                    ) { onChoose(DownloadPlanner.Choice(DownloadKind.Video, option.height, option.fps)) }
                                }
                            } else {
                                itemsIndexed(data.audios, key = { _, it -> it.itag }, contentType = { _, _ -> "download_audio_opt" }) { index, option ->
                                    OptionRow(
                                        title = "${option.bitrateKbps} kbps · ${option.codec}",
                                        detail = listOfNotNull(option.container, option.trackName, option.sizeBytes?.let(::formatSize)).joinToString(" · "),
                                        index = index,
                                        count = data.audios.size,
                                    ) { onChoose(DownloadPlanner.Choice(DownloadKind.Audio, audioItag = option.itag)) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun OptionRow(title: String, detail: String, index: Int, count: Int, onClick: () -> Unit) {
    SegmentedListItem(
        onClick = onClick,
        shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = count),
        colors = vibeSegmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        trailingContent = { Text(detail, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024L * 1024L) return String.format(Locale.US, "%d KB", maxOf(1L, (bytes + 512) / 1024))
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) String.format(Locale.US, "%.1f GB", mb / 1024) else String.format(Locale.US, "%.0f MB", mb)
}
