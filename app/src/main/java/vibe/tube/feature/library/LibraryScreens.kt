package vibe.tube.feature.library

import androidx.compose.foundation.layout.Arrangement
import vibe.tube.ui.components.bouncyClickable
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.data.db.PlaybackHistoryEntity
import vibe.tube.feature.home.AccountHistoryViewModel
import vibe.tube.feature.home.FeedItemContent
import vibe.tube.feature.home.UserPlaylistsViewModel
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.Banner
import vibe.tube.ui.components.FeedContent
import vibe.tube.ui.components.LocalVideoActions
import vibe.tube.ui.components.MenuEntry
import vibe.tube.ui.components.StateMessage
import vibe.tube.ui.components.looksLikeShort
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.VideoRow
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.VideoItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenHistory: () -> Unit,
    onOpenLocalHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenLiked: () -> Unit,
    onOpenWatchLater: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onLogin: () -> Unit,
    isGuest: Boolean,
    contentPadding: PaddingValues,
    historyViewModel: MergedHistoryViewModel = hiltViewModel(),
) {
    val history by historyViewModel.entries.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val cs = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.nav_library)) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = inner.calculateTopPadding() + Spacing.sm,
                bottom = contentPadding.calculateBottomPadding() + Spacing.lg,
                start = Spacing.gutter,
                end = Spacing.gutter,
            ),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (isGuest) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Banner(
                        text = stringResource(R.string.library_guest_banner),
                        icon = VIcon.Person,
                        actionLabel = stringResource(R.string.action_sign_in),
                        onAction = onLogin,
                    )
                }
            }
            
            item(key = "history", span = { GridItemSpan(maxLineSpan) }) {
                HistoryStrip(history, onSeeAll = onOpenLocalHistory)
            }
            item { LibraryCard(VIcon.PlaylistPlay, R.string.library_playlists, onOpenPlaylists, enabled = !isGuest, badgeContainer = cs.primaryContainer, badgeContent = cs.onPrimaryContainer) }
            item { LibraryCard(VIcon.ThumbUp, R.string.library_liked, onOpenLiked, enabled = !isGuest, badgeContainer = cs.tertiaryContainer, badgeContent = cs.onTertiaryContainer) }
            item { LibraryCard(VIcon.Schedule, R.string.library_watch_later, onOpenWatchLater, enabled = !isGuest, badgeContainer = cs.secondaryContainer, badgeContent = cs.onSecondaryContainer) }
            item { LibraryCard(VIcon.Download, R.string.library_downloads, onOpenDownloads, enabled = true, badgeContainer = cs.primaryContainer, badgeContent = cs.onPrimaryContainer) }
        }
    }
}

@Composable
private fun HistoryStrip(entries: List<HistoryEntry>, onSeeAll: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.library_history), style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
            if (entries.isNotEmpty()) {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = onSeeAll) { Text(stringResource(R.string.library_see_all)) }
            }
        }
        if (entries.isEmpty()) {
            Text(
                stringResource(R.string.local_history_empty_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm),
            )
        } else {
            
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.layout { measurable, constraints ->
                    val extra = Spacing.gutter.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * extra, maxWidth = constraints.maxWidth + 2 * extra))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
                },
                contentPadding = PaddingValues(horizontal = Spacing.gutter),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                items(entries.take(HISTORY_STRIP_LIMIT), key = { it.video.id }, contentType = { "history_strip_card" }) { entry -> HistoryCard(entry.video) }
            }
        }
    }
}

private const val HISTORY_STRIP_LIMIT = 20

@Composable
private fun HistoryCard(video: VideoItem) {
    val actions = LocalVideoActions.current
    val bounds = remember { vibe.tube.ui.components.ThumbnailBounds() }
    Column(
        Modifier
            .width(176.dp)
            .bouncyClickable(vibe.tube.ui.theme.VibeShape.card) { vibe.tube.ui.components.PlayerLaunch.clear(); actions.play(video, listOf(video)) },
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        vibe.tube.ui.components.VideoThumbnail(video, Modifier.fillMaxWidth().onPlaced { bounds.coordinates = it })
        val roomy = androidx.compose.ui.text.style.LineHeightStyle(
            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
            androidx.compose.ui.text.style.LineHeightStyle.Trim.None,
        )
        Text(
            video.title,
            style = MaterialTheme.typography.labelLarge.copy(lineHeight = 21.sp, lineHeightStyle = roomy),
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        video.channelName?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp, lineHeightStyle = roomy),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun LibraryCard(
    icon: Int,
    title: Int,
    onClick: () -> Unit,
    enabled: Boolean,
    badgeContainer: Color,
    badgeContent: Color,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Surface(
                shape = CircleShape,
                color = if (enabled) badgeContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    VIconImage(
                        icon,
                        null,
                        Modifier.size(22.dp),
                        tint = if (enabled) badgeContent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    )
                }
            }
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMediumEmphasized,
                minLines = 2,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}


@Composable
private fun HistoryTabs(selected: Int, onSelect: (Int) -> Unit) {
    androidx.compose.material3.PrimaryTabRow(selectedTabIndex = selected, containerColor = androidx.compose.ui.graphics.Color.Transparent) {
        androidx.compose.material3.Tab(selected == 0, { onSelect(0) }, text = { Text(stringResource(R.string.history_tab_videos)) })
        androidx.compose.material3.Tab(selected == 1, { onSelect(1) }, text = { Text(stringResource(R.string.history_tab_shorts)) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalHistoryScreen(onBack: () -> Unit, viewModel: MergedHistoryViewModel = hiltViewModel()) {
    val allEntries by viewModel.entries.collectAsStateWithLifecycle()
    val accountState by viewModel.accountState.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var selectedDay by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedDate = selectedDay?.let(java.time.LocalDate::ofEpochDay)
    val display = rememberHistoryDisplay(allEntries, selectedDate, tab == 1)
    val count = display.items.size
    var confirmClear by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(tab, selectedDay) { listState.scrollToItem(0) }
    androidx.compose.runtime.LaunchedEffect(listState, selectedDay) {
        androidx.compose.runtime.snapshotFlow {
            val info = listState.layoutInfo
            info.totalItemsCount > 0 && info.visibleItemsInfo.isNotEmpty() &&
                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }.collect { if (it && selectedDay == null) viewModel.loadMore() }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                MediumFlexibleTopAppBar(
                    title = { Text(stringResource(R.string.library_history)) },
                    navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                    actions = {
                        if (allEntries.any { it.onDevice }) {
                            TooltipIconButton(VIcon.DeleteSweep, stringResource(R.string.action_clear_device_history), { confirmClear = true })
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )
                HistoryTabs(tab) { tab = it }
                HistoryDateFilter(count, selectedDate) { selectedDay = it?.toEpochDay() }
                HistoryDateSearch(selectedDate, accountState, viewModel::loadMore, viewModel::refresh,
                    viewModel::loadMoreWhile, display.source !== allEntries)
            }
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            if (display.items.isEmpty()) {
                StateMessage(VIcon.History,
                    stringResource(if (selectedDate == null) R.string.local_history_empty_title
                        else if (accountState.phase != vibe.tube.data.repo.FeedPhase.Idle || display.source !== allEntries) R.string.history_date_searching
                        else R.string.history_date_empty),
                    if (selectedDate != null && (accountState.phase != vibe.tube.data.repo.FeedPhase.Idle || display.source !== allEntries)) null
                    else stringResource(if (selectedDate == null) R.string.local_history_empty_body else R.string.history_date_empty_body))
            } else {
                LazyColumn(state = listState, modifier = historyResultsFade(selectedDay, tab, display.videos.firstOrNull()?.id),
                    contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.sm)) {
                    items(display.items, key = { it.entry.video.id }, contentType = { "history-video" }) { row ->
                        val entry = row.entry
                        Column {
                            row.heading?.let { Text(it, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = Spacing.md)) }
                            VideoRow(
                                video = entry.video.copy(isShort = entry.video.looksLikeShort()),
                                queue = listOf(entry.video),
                                animateLaunch = false,
                                extraMenu = if (entry.onDevice) {
                                    listOf(MenuEntry(stringResource(R.string.action_remove_from_device_history), VIcon.Delete, { viewModel.remove(entry.video.id) }))
                                } else emptyList(),
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.dialog_clear_device_history_title)) },
            text = { Text(stringResource(R.string.dialog_clear_device_history_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = false; viewModel.clearAll() }) { Text(stringResource(R.string.action_clear)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YoutubeHistoryScreen(onBack: () -> Unit, onLogin: () -> Unit, viewModel: AccountHistoryViewModel = hiltViewModel()) {
    val state by viewModel.controller.state.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var selectedDay by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedDate = selectedDay?.let(java.time.LocalDate::ofEpochDay)
    val remoteEntries = remember(state.items) { state.items.filterIsInstance<VideoItem>().map {
        HistoryEntry(it, onDevice = false, dateLabel = it.historyGroup)
    } }
    val display = rememberHistoryDisplay(remoteEntries, selectedDate, tab == 1)
    val headingsById = remember(display.items) { display.items.associate { it.entry.video.id to it.heading } }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    androidx.compose.runtime.LaunchedEffect(tab, selectedDay) { gridState.scrollToItem(0) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                MediumFlexibleTopAppBar(
                    title = { Text(stringResource(R.string.library_youtube_history)) },
                    navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                    scrollBehavior = scrollBehavior,
                )
                HistoryTabs(tab) { tab = it }
                HistoryDateFilter(display.items.size, selectedDate) { selectedDay = it?.toEpochDay() }
                HistoryDateSearch(selectedDate, state, viewModel::loadMore, viewModel::refresh,
                    viewModel.controller::loadMoreWhile, display.source !== remoteEntries)
            }
        },
    ) { inner ->
        FeedContent(
            state = state.copy(items = display.videos),
            modifier = historyResultsFade(selectedDay, tab, display.videos.firstOrNull()?.id),
            gridState = gridState,
            hideShorts = false,
            onRefresh = viewModel::refresh,
            onLoadMore = { if (selectedDate == null) viewModel.loadMore() },
            onLogin = onLogin,
            contentPadding = inner,
            singleColumn = true,
            emptyTitle = stringResource(if (selectedDate == null) R.string.youtube_history_empty_title else R.string.history_date_empty),
            emptyBody = stringResource(if (selectedDate == null) R.string.youtube_history_empty_body else R.string.history_date_empty_body),
        ) { item, queue ->
            if (item is VideoItem) Column {
                headingsById[item.id]?.let { Text(it, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = Spacing.md)) }
                VideoRow(item.copy(isShort = item.looksLikeShort()), queue, animateLaunch = false)
            } else FeedItemContent(item, queue)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    onBack: () -> Unit,
    onLogin: () -> Unit,
    viewModel: UserPlaylistsViewModel = hiltViewModel(),
    createViewModel: PlaylistManageViewModel = hiltViewModel(),
) {
    val state by viewModel.controller.state.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.library_playlists)) },
                navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            MediumExtendedFloatingActionButton(
                onClick = { creating = true },
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                icon = { VIconImage(VIcon.Add, null) },
                text = { Text(stringResource(R.string.playlist_create), style = MaterialTheme.typography.titleSmallEmphasized) },
            )
        },
    ) { inner ->
        FeedContent(
            state = state,
            hideShorts = false,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onLogin = onLogin,
            contentPadding = inner,
            emptyTitle = stringResource(R.string.playlists_empty_title),
            emptyBody = stringResource(R.string.playlists_empty_body),
        ) { item, queue -> FeedItemContent(item, queue) }
    }
    if (creating) {
        CreatePlaylistDialog(
            onDismiss = { creating = false },
            onCreate = { title, privacy ->
                creating = false
                createViewModel.create(title, privacy) { viewModel.refresh() }
            },
        )
    }
}
