package vibe.tube.feature.search

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import vibe.tube.ui.components.pressScale

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.State
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import vibe.tube.ui.components.HeaderSurface
import vibe.tube.ui.components.LocalMiniPlayerPadding
import vibe.tube.ui.components.searchBounds
import vibe.tube.ui.components.searchOpenMs
import vibe.tube.ui.components.staggeredReveal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.feature.home.FeedItemContent
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.ConnectedChoiceGroup
import vibe.tube.ui.components.FeedContent
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.VideoRow
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.SearchKind
import vibe.tube.youtube.model.SearchSort
import vibe.tube.youtube.model.VideoItem
import vibe.tube.ui.components.ShortsShelf

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onLogin: () -> Unit,
    visibilityScope: AnimatedVisibilityScope? = null,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { viewModel.refreshFeaturedSubscription() }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val featured by viewModel.featuredChannel.collectAsStateWithLifecycle()
    val featuredVideos by viewModel.featuredVideos.collectAsStateWithLifecycle()
    val featuredBusy by viewModel.featuredBusy.collectAsStateWithLifecycle()
    val featuredSubscription by viewModel.featuredSubscription.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val hideShorts by viewModel.hideShorts.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var sortMenu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val showingResults = ui.submitted != null && results != null
    val headerFadePx = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    val headerProgress: () -> Float = {
        val (index, offset) = if (showingResults) gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
            else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        if (index > 0) 1f else offset / headerFadePx
    }
    val scrolled by remember(showingResults) {
        derivedStateOf {
            if (showingResults) gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
            else listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }

    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(ui.submitted) {
        if (ui.submitted != null) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    LaunchedEffect(Unit) {
        if (ui.submitted == null) {
            delay(searchOpenMs(110).toLong())
            runCatching { focus.requestFocus() }
        }
    }

    // One progress drives the whole page: the field grows out of the search that was tapped while the page fades in
    // over the one behind it, and shrinks back into it on the way out (a predictive back gesture scrubs it).
    val transition = visibilityScope?.transition
    val reduced = vibe.tube.ui.theme.LocalReducedMotion.current
    val reveal: State<Float> = if (transition != null && !reduced) {
        transition.animateFloat(transitionSpec = { if (targetState == EnterExitState.Visible) SearchOpenSpring else SearchCloseSpring }, label = "searchReveal") { if (it == EnterExitState.Visible) 1f else 0f }
    } else {
        remember { mutableStateOf(1f) }
    }
    val origin = remember { vibe.tube.ui.components.SearchOrigin.bounds }
    // While this page is composed its travelling magnifier replaces the tapped one, so the two never show at once.
    androidx.compose.runtime.DisposableEffect(Unit) {
        vibe.tube.ui.components.SearchOrigin.covered = true
        onDispose { vibe.tube.ui.components.SearchOrigin.covered = false }
    }
    val surfaceColor = MaterialTheme.colorScheme.surface
    Box(Modifier.fillMaxSize().drawBehind { drawRect(surfaceColor, alpha = reveal.value.coerceIn(0f, 1f)) }) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Box {
            HeaderSurface(scrolled, containerAlpha = { reveal.value }, scrollProgress = headerProgress) {
                SearchCapsule(
                    query = ui.input,
                    onQueryChange = viewModel::onInput,
                    onSearch = viewModel::submit,
                    onBack = onBack,
                    focus = focus,
                    reveal = { reveal.value },
                    origin = origin,
                    closing = { transition?.targetState == EnterExitState.PostExit },
                    modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.xs, bottom = Spacing.xs),
                )
                if (ui.submitted != null) {
                    LazyRow(
                        // The filters leave with the page: on the way back they fade before the field shrinks home.
                        modifier = Modifier.padding(bottom = Spacing.sm).graphicsLayer { alpha = ((reveal.value - 0.45f) / 0.55f).coerceIn(0f, 1f) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Spacing.gutter),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        item {
                            ConnectedChoiceGroup(
                                options = SearchKind.entries.toList(),
                                selected = ui.kind,
                                onSelect = viewModel::setKind,
                                label = { kind ->
                                    stringResource(
                                        when (kind) {
                                            SearchKind.All -> R.string.search_filter_all
                                            SearchKind.Video -> R.string.search_filter_video
                                            SearchKind.Shorts -> R.string.channel_tab_shorts
                                            SearchKind.Channel -> R.string.search_filter_channel
                                            SearchKind.Playlist -> R.string.search_filter_playlist
                                        },
                                    )
                                },
                            )
                        }
                        if (ui.kind == SearchKind.All || ui.kind == SearchKind.Video) {
                            item {
                                Box {
                                    FilterChip(
                                        selected = ui.sort != SearchSort.Relevance,
                                        onClick = { sortMenu = true },
                                        label = { Text(stringResource(sortLabel(ui.sort))) },
                                        trailingIcon = { VIconImage(VIcon.ExpandMore, null) },
                                    )
                                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }, shape = vibe.tube.ui.theme.VibeShape.menu) {
                                        SearchSort.entries.forEach { sort ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(sortLabel(sort))) },
                                                onClick = { sortMenu = false; viewModel.setSort(sort) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        },
    ) { inner ->
        val state = results
        Box(Modifier.fillMaxSize().graphicsLayer {
            val t = reveal.value
            alpha = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
            translationY = (1f - t.coerceIn(0f, 1f)) * 24.dp.toPx()
        }) {
        if (ui.submitted != null && state != null) {
            
            LaunchedEffect(state.items, ui.kind, ui.submitted) {
                if (ui.kind == SearchKind.All) {
                    pickFeaturedChannel(ui.submitted.orEmpty(), state.items.filterIsInstance<vibe.tube.youtube.model.ChannelItem>())?.let(viewModel::offerFeatured)
                }
            }
            val arranged = remember(state) { state.copy(items = prioritiseChannelVideos(state.items)) }
            val shortsGrid = ui.kind == SearchKind.Shorts
            val allShorts = remember(arranged) { arranged.items.filterIsInstance<VideoItem>().filter { it.isShort } }
            FeedContent(
                state = if (shortsGrid) arranged.copy(items = allShorts) else arranged,
                hideShorts = hideShorts,
                itemFilter = { item -> item.id != featured?.id && (shortsGrid || !(item is VideoItem && item.isShort)) },
                onRefresh = viewModel::refresh,
                onLoadMore = viewModel::loadMore,
                onLogin = onLogin,
                gridState = gridState,
                contentPadding = inner,
                singleColumn = !shortsGrid,
                fixedColumns = if (shortsGrid) 2 else null,
                header = {
                    featured?.let { channel ->
                        item(key = "featured-channel", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            FeaturedChannelCard(
                                channel = channel,
                                subscription = featuredSubscription,
                                videos = featuredVideos,
                                busy = featuredBusy,
                                onSubscribe = { viewModel.toggleFeatured(onLogin) },
                                onNotify = viewModel::setFeaturedNotify,
                            )
                        }
                    }
                    if (ui.kind == SearchKind.All && allShorts.isNotEmpty()) item(key = "search-shorts-shelf", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        ShortsShelf(allShorts, Modifier.padding(top = Spacing.xs, bottom = Spacing.xl))
                    }
                },
                emptyTitle = stringResource(R.string.search_empty_title),
                emptyBody = stringResource(R.string.search_empty_body),
            ) { item, queue ->
                
                if (shortsGrid && item is VideoItem) vibe.tube.ui.components.ShortSearchCard(item)
                else if (item is VideoItem && item.isShort) ShortsShelf(allShorts) else FeedItemContent(item, queue)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(inner),
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = Spacing.lg,
                    end = Spacing.lg,
                    top = Spacing.xs,
                    bottom = LocalMiniPlayerPadding.current + Spacing.lg,
                ),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                if (ui.input.trim().length >= 2 && suggestions.isNotEmpty()) {
                    itemsIndexed(suggestions, key = { _, it -> "s:$it" }, contentType = { _, _ -> "suggestion" }) { index, suggestion ->
                        SegmentedListItem(
                            onClick = { viewModel.submit(suggestion) },
                            shapes = vibe.tube.ui.components.vibeSegmentedShapes(index, suggestions.size),
                            colors = vibe.tube.ui.components.vibeSegmentedColors(),
                            modifier = Modifier.revealFirst(index + 1),
                            leadingContent = { VIconImage(VIcon.Search, null) },
                        ) {
                            Text(suggestion)
                        }
                    }
                } else if (recent.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = Spacing.xs).revealFirst(1),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.search_recent),
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = true }) { Text(stringResource(R.string.action_clear)) }
                        }
                    }
                    itemsIndexed(recent, key = { _, it -> "r:$it" }, contentType = { _, _ -> "recent_query" }) { index, query ->
                        SegmentedListItem(
                            onClick = { viewModel.submit(query) },
                            shapes = vibe.tube.ui.components.vibeSegmentedShapes(index, recent.size),
                            colors = vibe.tube.ui.components.vibeSegmentedColors(),
                            modifier = Modifier.revealFirst(index + 2),
                            leadingContent = { VIconImage(VIcon.History, null) },
                            trailingContent = {
                                TooltipIconButton(VIcon.Close, stringResource(R.string.action_remove), { viewModel.removeRecent(query) })
                            },
                        ) {
                            Text(query)
                        }
                    }
                }
            }
        }
        }
    }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.dialog_clear_search_title)) },
            text = { Text(stringResource(R.string.dialog_clear_search_body)) },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = false; viewModel.clearRecent() }) { Text(stringResource(R.string.action_clear)) } },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
// Suggestions follow the field in quickly: a short lead-in, a tight stagger and a brief fade.
private fun Modifier.revealFirst(index: Int): Modifier = if (index <= 12) staggeredReveal(index, baseDelayMs = 60, stepMs = 22, durationMs = 220) else this

private fun sortLabel(sort: SearchSort): Int = when (sort) {
    SearchSort.Relevance -> R.string.search_sort_relevance
    SearchSort.UploadDate -> R.string.search_sort_date
    SearchSort.ViewCount -> R.string.search_sort_views
    SearchSort.Rating -> R.string.search_sort_rating
}

private fun ageMinutes(text: String?): Long {
    if (text == null) return Long.MAX_VALUE
    val n = Regex("""\d+""").find(text)?.value?.toLongOrNull() ?: return Long.MAX_VALUE
    val t = text.lowercase()
    val unit = when {
        "giây" in t || "second" in t -> 0L
        "phút" in t || "minute" in t -> 1L
        "giờ" in t || "hour" in t -> 60L
        "ngày" in t || "day" in t -> 60L * 24
        "tuần" in t || "week" in t -> 60L * 24 * 7
        "tháng" in t || "month" in t -> 60L * 24 * 30
        "năm" in t || "year" in t -> 60L * 24 * 365
        else -> return Long.MAX_VALUE
    }
    return n * unit
}

private fun prioritiseChannelVideos(items: List<vibe.tube.youtube.model.FeedItem>): List<vibe.tube.youtube.model.FeedItem> {
    val channels = items.filterIsInstance<vibe.tube.youtube.model.ChannelItem>()
    if (channels.isEmpty()) return items
    val moved = HashSet<String>()
    val groups = channels.associate { channel ->
        channel.id to items.filterIsInstance<VideoItem>()
            .filter { it.channelId == channel.id && !it.isShort && !it.isLive }
            .sortedBy { ageMinutes(it.publishedText) }
            .also { list -> list.forEach { moved += it.id } }
    }
    val out = ArrayList<vibe.tube.youtube.model.FeedItem>(items.size)
    for (item in items) {
        when {
            item is VideoItem && item.id in moved -> Unit
            else -> {
                out += item
                if (item is vibe.tube.youtube.model.ChannelItem) groups[item.id]?.let(out::addAll)
            }
        }
    }
    return out
}

// M3 Expressive spatial springs: opening settles with a touch of bounce, closing tucks straight back without one.
private val SearchOpenSpring = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.82f, stiffness = 560f, visibilityThreshold = 0.001f)
private val SearchCloseSpring = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = 700f, visibilityThreshold = 0.002f)


@Composable
internal fun SearchBackGlyph(progress: () -> Float, tint: androidx.compose.ui.graphics.Color, description: String, modifier: Modifier = Modifier) {
    // The magnifier fades out as the back arrow fades in over it, each turning slightly, so one hands over to the other.
    Box(modifier.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        VIconImage(
            VIcon.Search, null,
            Modifier.matchParentSize().graphicsLayer {
                val out = ((progress() - 0.15f) / 0.45f).coerceIn(0f, 1f)
                alpha = 1f - out
                rotationZ = -30f * out
                val s = 1f - 0.2f * out
                scaleX = s; scaleY = s
            },
            tint = tint,
        )
        VIconImage(
            VIcon.ArrowBack, null,
            Modifier.matchParentSize().graphicsLayer {
                val inn = ((progress() - 0.3f) / 0.45f).coerceIn(0f, 1f)
                alpha = inn
                rotationZ = 30f * (1f - inn)
                val s = 0.8f + 0.2f * inn
                scaleX = s; scaleY = s
            },
            tint = tint,
        )
    }
}

@Composable
internal fun SearchCapsule(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onBack: () -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    reveal: () -> Float = { 1f },
    origin: androidx.compose.ui.geometry.Rect? = null,
    /** The page is leaving: the field's fill fades out as it shrinks back into the tapped search. */
    closing: () -> Boolean = { false },
) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    var place by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // The field's outline at progress t: the tapped search's circle at 0, the whole capsule at 1.
    fun outline(t: Float): androidx.compose.ui.geometry.Rect {
        val full = androidx.compose.ui.geometry.Rect(0f, 0f, place.width, place.height)
        val from = origin?.translate(-place.left, -place.top)
            ?: androidx.compose.ui.geometry.Rect(full.right - full.height, 0f, full.right, full.bottom)
        return androidx.compose.ui.geometry.lerp(from, full, t)
    }
    Box(
        modifier = modifier.height(48.dp)
            .onGloballyPositioned { place = it.boundsInRoot() }
            .drawBehind {
                val t = reveal()
                val r = outline(t)
                // Shrinking back into the tapped search, the fill fades out instead of vanishing with the page.
                drawRoundRect(fill, alpha = if (closing()) (t / 0.35f).coerceIn(0f, 1f) else 1f, topLeft = r.topLeft, size = r.size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(kotlin.math.min(r.width, r.height) / 2f))
            },
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {

            val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Box(
                Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        // The glyph travels from the centre of the tapped search to its place at the start of the field.
                        val t = reveal()
                        val from = outline(0f).center
                        translationX = (from.x - size.width / 2f) * (1f - t)
                        translationY = (from.y - size.height / 2f) * (1f - t)
                    }
                    .clickable(
                        interactionSource = press,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.action_back),
                    ) {
                        onBack()
                    },
                contentAlignment = Alignment.Center,
            ) {
                SearchBackGlyph(
                    progress = { reveal() },
                    tint = tint,
                    modifier = Modifier
                        .size(vibe.tube.ui.components.HeaderGlyphSize)
                        .pressScale(press, 0.86f),
                    description = stringResource(R.string.action_back),
                )
            }
            val latestQuery by androidx.compose.runtime.rememberUpdatedState(query)
            val latestOnQueryChange by androidx.compose.runtime.rememberUpdatedState(onQueryChange)
            val queryState = androidx.compose.foundation.text.input.rememberTextFieldState(initialText = query)
            LaunchedEffect(query) {
                if (queryState.text.toString() != query) {
                    queryState.edit { replace(0, length, query) }
                }
            }
            LaunchedEffect(queryState) {
                androidx.compose.runtime.snapshotFlow { queryState.text.toString() }.collect { current ->
                    if (current != latestQuery) latestOnQueryChange(current)
                }
            }
            androidx.compose.foundation.text.BasicTextField(
                state = queryState,
                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                onKeyboardAction = { onSearch(queryState.text.toString()) },
                modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { if (it.isFocused) onFocus() }
                    .graphicsLayer { alpha = ((reveal() - 0.72f) / 0.28f).coerceIn(0f, 1f) },
                decorator = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (queryState.text.isEmpty()) {
                            Text(stringResource(R.string.search_placeholder), style = MaterialTheme.typography.bodyLarge, color = tint, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Box(Modifier.graphicsLayer { alpha = ((reveal() - 0.6f) / 0.4f).coerceIn(0f, 1f) }) {
                    TooltipIconButton(VIcon.Close, stringResource(R.string.action_clear), { onQueryChange("") })
                }
            }
        }
    }
}
