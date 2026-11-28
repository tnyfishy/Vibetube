package vibe.tube.feature.library

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.preferredFrameRate
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import vibe.tube.R
import vibe.tube.data.repo.FeedPhase
import vibe.tube.data.repo.FeedSource
import vibe.tube.data.repo.FeedState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.model.FeedItem
import vibe.tube.ui.components.VibeLinearProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryDateFilter(count: Int, selected: LocalDate?, onSelect: (LocalDate?) -> Unit) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val dateLabel = remember(selected) { selected?.format(DateTimeFormatter.ofPattern("dd/MM/uuuu")) }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            androidx.compose.ui.res.pluralStringResource(R.plurals.video_count, count, count),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = selected != null,
            onClick = { showPicker = true },
            label = { Text(dateLabel
                ?: stringResource(R.string.history_filter_date_short)) },
            leadingIcon = { VIconImage(VIcon.Tune, null, Modifier.size(18.dp)) },
        )
        if (selected != null) {
            TooltipIconButton(VIcon.Close, stringResource(R.string.history_clear_date_filter), { onSelect(null) }, iconSize = 18.dp)
        }
    }
    if (showPicker) {
        val today = LocalDate.now()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = HistoryDates.pickerMillis(selected ?: today),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = !HistoryDates.pickerDate(utcTimeMillis).isAfter(today)
                override fun isSelectableYear(year: Int) = year <= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                    picker.selectedDateMillis?.let { onSelect(HistoryDates.pickerDate(it)) }
                    showPicker = false
                }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
        ) {
            DatePicker(state = picker, title = {
                Text(stringResource(R.string.history_filter_date), Modifier.padding(start = Spacing.lg, top = Spacing.lg))
            })
        }
    }
}

// Fetch through the chosen day, including a following page so a day split across pages is complete.
private data class HistoryBoundary(val selected: LocalDate?, val items: List<FeedItem>, val needsMore: Boolean)

@Composable
internal fun HistoryDateSearch(selected: LocalDate?, state: FeedState, onLoadMore: () -> Unit, onRefresh: () -> Unit,
    onSearchMore: ((List<FeedItem>) -> Boolean) -> Unit, filtering: Boolean = false): Boolean {
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val zone = java.time.ZoneId.systemDefault()
    val index = remember(today, zone, locale) { HistoryDateIndex(today, zone, locale) }
    val currentSelected by rememberUpdatedState(selected)
    val owner = LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.RESUMED) && LocalWindowInfo.current.isWindowFocused
    val canSearch by rememberUpdatedState(foreground)
    val boundary by produceState<HistoryBoundary?>(null, state.items, selected, today, locale) {
        value = withContext(Dispatchers.Default) {
            HistoryBoundary(selected, state.items, selected != null && needsOlderHistoryPages(selected, state.items, index))
        }
    }
    val ready = boundary?.items === state.items && boundary?.selected == selected
    val needsMore = selected != null && state.continuation != null && (!ready || boundary?.needsMore == true)
    val failed = state.failure != null || state.loadMoreFailed
    LaunchedEffect(selected, state, ready, locale, today, foreground) {
        if (foreground && ready && needsMore && !failed && state.phase == FeedPhase.Idle && state.source == FeedSource.Network) {
            onSearchMore { items -> canSearch && owner.lifecycle.currentStateFlow.value.isAtLeast(Lifecycle.State.RESUMED) &&
                currentSelected == selected && needsOlderHistoryPages(selected, items, index) }
        }
    }
    val searching = foreground && (filtering || (selected != null && (state.phase != FeedPhase.Idle || (needsMore && !failed && state.source == FeedSource.Network))))
    val opacity by animateFloatAsState(if (searching) 1f else 0f, vibe.tube.ui.theme.VibeMotion.fastEffects(), label = "history-progress")
    // Keep a fixed slot so loading and the gaps between pages never shift the list.
    Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
        if (searching || opacity > 0f) VibeLinearProgress(Modifier.fillMaxWidth().preferredFrameRate(30f).graphicsLayer { alpha = opacity })
    }
    if (selected != null && failed && !state.guest) TextButton(onClick = { if (state.loadMoreFailed) onLoadMore() else onRefresh() }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) {
        Text(stringResource(R.string.history_date_retry))
    }
    return searching
}
