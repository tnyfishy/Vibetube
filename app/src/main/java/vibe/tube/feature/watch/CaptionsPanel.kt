package vibe.tube.feature.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.data.settings.SubtitleBackground
import vibe.tube.data.settings.SubtitleColor
import vibe.tube.player.CaptionCue
import vibe.tube.player.PlayerController
import vibe.tube.player.PlayerUiState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.Spacing
import kotlin.math.roundToInt

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CaptionsPanel(
    tr: CommentsTransition,
    state: PlayerUiState,
    captionCues: List<CaptionCue>,
    player: Player,
    controller: PlayerController,
) {
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    LaunchedEffect(captionCues.isEmpty()) {
        if (captionCues.isEmpty() && selectedTab != 0) selectedTab = 0
    }

    DockedWatchPanel(
        tr = tr,
        header = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                VIconImage(VIcon.ClosedCaption, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.player_captions), style = MaterialTheme.typography.titleMedium)
                    val activeTrack = state.captions.firstOrNull { it.id == state.selectedCaption }
                    val subtitle = when {
                        activeTrack != null && controller.captionsTranslatedByAi() ->
                            "${activeTrack.name} · Gemini 4 Hydrogen"
                        activeTrack != null -> activeTrack.name
                        else -> stringResource(R.string.player_captions_off)
                    }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TooltipIconButton(VIcon.Close, stringResource(R.string.action_close), { scope.launch { tr.hide() } })
            }
            if (captionCues.isNotEmpty()) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color.Transparent,
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.player_caption_tab_options)) },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.player_caption_tab_lines)) },
                    )
                }
            } else {
                HorizontalDivider()
            }
        },
    ) {
        if (selectedTab == 1 && captionCues.isNotEmpty()) {
            CaptionsTranscriptTab(
                cues = captionCues,
                player = player,
                onSeek = controller::seekTo,
                modifier = Modifier.weight(1f),
            )
        } else {
            CaptionsOptionsTab(
                state = state,
                controller = controller,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptionsOptionsTab(
    state: PlayerUiState,
    controller: PlayerController,
    modifier: Modifier = Modifier,
) {
    val aiEnabled = vibe.tube.ui.components.LocalAiEnabled.current
    val captionAi = LocalCaptionAi.current
    val bilingual = LocalCaptionBilingual.current
    val style = LocalSubtitleStyle.current
    var liveSize by remember(style.size) { mutableFloatStateOf(style.size.toFloat()) }
    var showAutoTranslate by remember(state.current?.id) { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (aiEnabled) {
            item(key = "ai-card") {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    androidx.compose.material3.SegmentedListItem(
                        checked = captionAi,
                        onCheckedChange = controller::setCaptionAi,
                        shapes = vibe.tube.ui.components.vibeSegmentedShapes(0, 2),
                        colors = vibe.tube.ui.components.vibeSwitchRowColors(MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.heightIn(min = 64.dp),
                        leadingContent = { VIconImage(R.drawable.ic_sparkles, null, Modifier.size(22.dp), tint = if (captionAi) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                        supportingContent = { Text(stringResource(R.string.player_caption_ai_toggle_desc), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Switch(checked = captionAi, onCheckedChange = null) },
                    ) {
                        Text(stringResource(R.string.player_caption_ai_toggle), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    androidx.compose.material3.SegmentedListItem(
                        checked = bilingual,
                        onCheckedChange = controller::setCaptionBilingual,
                        enabled = captionAi,
                        shapes = vibe.tube.ui.components.vibeSegmentedShapes(1, 2),
                        colors = vibe.tube.ui.components.vibeSwitchRowColors(MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.heightIn(min = 64.dp),
                        leadingContent = { VIconImage(VIcon.TextFields, null, Modifier.size(22.dp), tint = if (captionAi && bilingual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                        supportingContent = { Text(stringResource(R.string.player_caption_bilingual_toggle_desc), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Switch(checked = bilingual, onCheckedChange = null, enabled = captionAi) },
                    ) {
                        Text(stringResource(R.string.player_caption_bilingual_toggle), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        item(key = "tracks-title") {
            Text(
                stringResource(R.string.player_caption_tracks),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item(key = "tracks-card") {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.captions.isEmpty()) {
                    Text(
                        stringResource(R.string.player_caption_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Spacing.lg),
                    )
                } else {
                    Column {
                        TrackChoiceRow(
                            label = stringResource(R.string.player_captions_off),
                            selected = state.selectedCaption == null,
                            onClick = { controller.selectCaption(null) },
                        )
                        state.captions.forEach { track ->
                            TrackChoiceRow(
                                label = if (track.isAutoGenerated && !track.isTranslation) {
                                    stringResource(R.string.player_caption_auto, track.name)
                                } else {
                                    track.name
                                },
                                selected = state.selectedCaption == track.id,
                                onClick = { controller.selectCaption(track.id) },
                            )
                        }
                        if (state.captionTranslations.isNotEmpty() && state.captions.any { it.isTranslatable }) {
                            HorizontalDivider(Modifier.padding(horizontal = Spacing.lg))
                            ListItem(
                                onClick = { showAutoTranslate = !showAutoTranslate },
                                leadingContent = { VIconImage(VIcon.TextFields, null) },
                                trailingContent = {
                                    VIconImage(if (showAutoTranslate) VIcon.KeyboardControlKey else VIcon.ChevronRight, null)
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            ) {
                                Text(stringResource(R.string.player_caption_translate))
                            }
                            if (showAutoTranslate) {
                                val locale = java.util.Locale.getDefault()
                                val languages = remember(state.captionTranslations) {
                                    state.captionTranslations
                                        .map { it to java.util.Locale.forLanguageTag(it).getDisplayName(locale).replaceFirstChar { c -> c.titlecase() } }
                                        .sortedBy { it.second }
                                }
                                FlowRow(
                                    modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.md),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                                ) {
                                    languages.forEach { (code, name) ->
                                        FilterChip(
                                            selected = state.selectedCaption == "$code:tl",
                                            onClick = { controller.selectTranslatedCaption(code) },
                                            label = { Text(name) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "style-title") {
            Text(
                stringResource(R.string.player_caption_style),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item(key = "style-card") {
            Surface(
                shape = MaterialTheme.shapes.largeIncreased,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    val showBilingualPreview = aiEnabled && captionAi && bilingual
                    val shadow = if (style.background == SubtitleBackground.None) Shadow(Color.Black, Offset.Zero, 9f) else null
                    val previewColor = Color(style.color.argb)
                    val previewSize = (15f * liveSize / 100f).coerceIn(10f, 36f)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(if (showBilingualPreview) 104.dp else 82.dp)
                            .background(Color(0xFF141418), MaterialTheme.shapes.medium),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .padding(bottom = 10.dp, start = 14.dp, end = 14.dp)
                                .background(Color.Black.copy(alpha = style.background.alpha), MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                stringResource(R.string.caption_preview),
                                color = previewColor,
                                fontSize = previewSize.sp,
                                textAlign = TextAlign.Center,
                                style = TextStyle(shadow = shadow),
                            )
                            if (showBilingualPreview) {
                                Text(
                                    stringResource(R.string.player_caption_preview_original),
                                    color = previewColor.copy(alpha = 0.78f),
                                    fontSize = (previewSize * 0.78f).coerceIn(9f, 28f).sp,
                                    textAlign = TextAlign.Center,
                                    style = TextStyle(shadow = shadow),
                                )
                            }
                        }
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.player_caption_size), style = MaterialTheme.typography.labelMedium)
                            Text("${liveSize.roundToInt()}%", style = MaterialTheme.typography.labelMediumEmphasized, color = MaterialTheme.colorScheme.primary)
                        }
                        vibe.tube.ui.components.VibeSlider(
                            value = liveSize,
                            onValueChange = { liveSize = it },
                            onValueChangeFinished = { controller.setSubtitleStyle(size = (liveSize / 25f).roundToInt() * 25) },
                            valueRange = 50f..200f,
                            steps = 5,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.player_caption_color), style = MaterialTheme.typography.labelMedium)
                        vibe.tube.ui.components.ConnectedChoiceGroup(
                            options = SubtitleColor.entries.toList(),
                            selected = style.color,
                            onSelect = { controller.setSubtitleStyle(color = it) },
                            label = { stringResource(captionColorLabel(it)) },
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.player_caption_background), style = MaterialTheme.typography.labelMedium)
                        vibe.tube.ui.components.ConnectedChoiceGroup(
                            options = SubtitleBackground.entries.toList(),
                            selected = style.background,
                            onSelect = { controller.setSubtitleStyle(background = it) },
                            label = { stringResource(captionBgLabel(it)) },
                        )
                    }
                }
            }
        }

        item(key = "bottom-inset") {
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun TrackChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CaptionsTranscriptTab(
    cues: List<CaptionCue>,
    player: Player,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var positionMs by remember { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var followVideo by remember { mutableStateOf(true) }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            delay(if (player.isPlaying) 250L else 500L)
        }
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) followVideo = false
        }
    }

    val activeIndex = remember(cues, positionMs) {
        val exact = cues.indexOfLast { it.startMs <= positionMs && it.endMs >= positionMs }
        if (exact >= 0) exact else cues.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
    }

    LaunchedEffect(activeIndex, followVideo) {
        if (followVideo && activeIndex in cues.indices) {
            listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            itemsIndexed(cues, key = { idx, cue -> "${idx}_${cue.startMs}" }, contentType = { _, _ -> "caption_cue" }) { index, cue ->
                val active = index == activeIndex
                Surface(
                    onClick = { onSeek(cue.startMs) },
                    shape = MaterialTheme.shapes.large,
                    color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                formatCaptionTimestamp(cue.startMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                cue.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                            cue.secondaryText?.takeIf { it.isNotBlank() }?.let { orig ->
                                Text(
                                    orig,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item(key = "transcript-bottom") {
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }

        if (!followVideo && activeIndex in cues.indices) {
            Surface(
                onClick = {
                    followVideo = true
                    scope.launch { listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0)) }
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = Spacing.lg),
            ) {
                Text(
                    stringResource(R.string.player_caption_follow_video),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                )
            }
        }
    }
}

private fun captionColorLabel(color: SubtitleColor): Int = when (color) {
    SubtitleColor.White -> R.string.caption_color_white
    SubtitleColor.Yellow -> R.string.caption_color_yellow
    SubtitleColor.Cyan -> R.string.caption_color_cyan
    SubtitleColor.Green -> R.string.caption_color_green
}

private fun captionBgLabel(bg: SubtitleBackground): Int = when (bg) {
    SubtitleBackground.None -> R.string.caption_bg_none
    SubtitleBackground.Semi -> R.string.caption_bg_semi
    SubtitleBackground.Solid -> R.string.caption_bg_solid
}

private fun formatCaptionTimestamp(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSeconds / 3600L
    val m = (totalSeconds % 3600L) / 60L
    val s = totalSeconds % 60L
    return if (h > 0) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(java.util.Locale.US, "%d:%02d", m, s)
    }
}
