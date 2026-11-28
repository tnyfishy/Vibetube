package vibe.tube.feature.home

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.layout.navigationBarsPadding

import vibe.tube.youtube.model.bestFor
import androidx.compose.foundation.layout.size
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import vibe.tube.ui.components.bouncyClickable
import androidx.compose.material3.toShape
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.onGloballyPositioned
import vibe.tube.ui.components.HeaderSurface
import vibe.tube.ui.components.pressScale
import vibe.tube.ui.components.SearchHeaderRow
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipBox
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.account.AuthState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.Avatar
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.ChannelRow
import vibe.tube.ui.components.FeedContent
import vibe.tube.ui.components.PlaylistCard
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VideoCard
import vibe.tube.ui.theme.Sizing
import vibe.tube.feature.welcome.appRevealRise
import androidx.compose.animation.togetherWith
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.ChannelItem
import vibe.tube.youtube.model.PlaylistItem
import vibe.tube.youtube.model.VideoItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onSearch: () -> Unit,
    onLogin: () -> Unit,
    onAccount: () -> Unit,
    onNotifications: () -> Unit,
    avatarUrl: String?,
    contentPadding: PaddingValues,
    onHistory: () -> Unit = {},
    visibilityScope: AnimatedVisibilityScope? = null,
    viewModel: HomeViewModel = hiltViewModel(),
    badge: vibe.tube.feature.notifications.NotificationBadgeViewModel = hiltViewModel(),
) {
    val unseen by badge.unseen.collectAsStateWithLifecycle()
    val unfinished by viewModel.unfinished.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleResumeEffect(badge) {
        badge.refresh()
        onPauseOrDispose { }
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(viewModel) {
        viewModel.refreshIfStale(HOME_STALE_MS)
        viewModel.refreshContinueWatching()
        onPauseOrDispose { }
    }
    val selectedFeed by viewModel.selectedFeed.collectAsStateWithLifecycle()
    val topic by viewModel.topic.collectAsStateWithLifecycle()
    val homeChips by viewModel.homeChips.collectAsStateWithLifecycle()
    val selectedChip by viewModel.selectedChip.collectAsStateWithLifecycle()
    val state by selectedFeed.state.collectAsStateWithLifecycle()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val gridState = savedFeedGrid(selectedChip ?: topic.name)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val statusTop = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val surface = MaterialTheme.colorScheme.surface
    var headerHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(with(density) { (statusTop + 64.dp).roundToPx() }) }
    var headerOffset by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var returningToTop by remember { androidx.compose.runtime.mutableStateOf(false) }
    val headerMotionOwner = remember { intArrayOf(0) }
    val atTop: () -> Boolean = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 }
    val headerNested = remember(gridState) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (returningToTop) return androidx.compose.ui.geometry.Offset.Zero
                headerMotionOwner[0]++
                val h = headerHeightPx.toFloat()
                if (h <= 0f) return androidx.compose.ui.geometry.Offset.Zero
                headerOffset = if (atTop() && available.y > 0f) 0f else (headerOffset + available.y).coerceIn(-h, 0f)
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (returningToTop) return androidx.compose.ui.unit.Velocity.Zero

                val h = headerHeightPx.toFloat()
                val target = if (headerOffset < -h / 2f) -h else 0f
                val owner = headerMotionOwner[0]
                if (headerOffset != target && headerOffset != 0f && headerOffset != -h) {
                    androidx.compose.animation.core.animate(
                        initialValue = headerOffset,
                        targetValue = target,
                        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 700f),
                    ) { v, _ -> if (!returningToTop && owner == headerMotionOwner[0]) headerOffset = v }
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(viewModel, gridState) {
        viewModel.events.homeReselect.collectLatest {
            val top = atTop()
            headerMotionOwner[0]++
            headerOffset = 0f
            if (!top) {
                returningToTop = true
                try { gridState.animateScrollToItem(0) }
                finally { headerOffset = 0f; returningToTop = false }
            }
            if (top) viewModel.refresh()
        }
    }
    // Continue watching arrives after the feed (it is read from the account's history): when it lands above a feed that
    // was still at the top, the feed stays at the top instead of keeping its first video in view.
    val hasUnfinished = unfinished.isNotEmpty()
    androidx.compose.runtime.LaunchedEffect(hasUnfinished) {
        if (hasUnfinished && gridState.firstVisibleItemIndex == 1 && gridState.firstVisibleItemScrollOffset == 0) gridState.requestScrollToItem(0)
    }
    val homeShorts = androidx.compose.runtime.remember(state.items) { state.items.filterIsInstance<vibe.tube.youtube.model.VideoItem>().filter { it.isShort } }
    val firstShortId = homeShorts.firstOrNull()?.id
    val homeItemFilter = androidx.compose.runtime.remember(firstShortId) {
        { item: vibe.tube.youtube.model.FeedItem -> !(item is vibe.tube.youtube.model.VideoItem && item.isShort && item.id != firstShortId) }
    }
    val homeFullWidthItem = androidx.compose.runtime.remember {
        { item: vibe.tube.youtube.model.FeedItem -> item is vibe.tube.youtube.model.VideoItem && item.isShort }
    }
    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(surface)) {
        FeedContent(
            state = state,
            hideShorts = false,
            itemFilter = homeItemFilter,
            fullWidthItem = homeFullWidthItem,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onLogin = onLogin,
            modifier = Modifier.nestedScroll(headerNested).appRevealRise(28.dp, lag = 0.15f),
            gridState = gridState,
            contentPadding = PaddingValues(top = headerHeightDp, bottom = contentPadding.calculateBottomPadding()),
            guestBanner = false,
            header = {
                if (unfinished.isNotEmpty()) item(key = "continue-watching", span = { GridItemSpan(maxLineSpan) }) {
                    ContinueWatching(unfinished, onHistory)
                }
            },
        ) { item, queue ->
            if (item is vibe.tube.youtube.model.VideoItem && item.isShort) vibe.tube.ui.components.ShortsShelf(homeShorts) else FeedItemContent(item, queue)
        }
        Box(Modifier.fillMaxWidth().height(statusTop).background(surface).zIndex(2f).pointerInput(Unit) { detectTapGestures { } })
        Box(
            Modifier
                .fillMaxWidth()
                .zIndex(3f)
                .appRevealRise((-14).dp, lag = 0.05f)
                .onSizeChanged { if (it.height > 0) headerHeightPx = it.height }
                .graphicsLayer {
                    translationY = headerOffset
                }
                .background(surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = statusTop),
        ) {
            Column {
                BrowseHeader(
                    signedIn = auth !is AuthState.Guest,
                    avatarUrl = avatarUrl,
                    unseen = unseen,
                    onSearch = onSearch,
                    onLogin = onLogin,
                    onAccount = onAccount,
                    onNotifications = { badge.clear(); onNotifications() },
                )
                androidx.compose.foundation.lazy.LazyRow(
                    Modifier.padding(bottom = Spacing.sm),
                    contentPadding = PaddingValues(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (homeChips.isNotEmpty()) {
                        item(key = "native_all") {
                            ExpressiveFilterChip(
                                selected = selectedChip == null,
                                onClick = { viewModel.select(HomeTopic.All) },
                                label = stringResource(R.string.topic_all),
                            )
                        }
                        val choices = homeChips.filterNot { it.selected }
                        items(choices.size, key = { "native:" + choices[it].key }, contentType = { "topic_chip" }) { i ->
                            val chip = choices[i]
                            ExpressiveFilterChip(
                                selected = selectedChip == chip.key,
                                onClick = { viewModel.selectChip(chip) },
                                label = chip.title,
                            )
                        }
                    } else items(HomeTopic.entries.size, key = { HomeTopic.entries[it].name }, contentType = { "topic_chip" }) { index ->
                        val value = HomeTopic.entries[index]
                        ExpressiveFilterChip(
                            selected = topic == value,
                            onClick = { viewModel.select(value) },
                            label = stringResource(value.labelRes),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveFilterChip(selected: Boolean, onClick: () -> Unit, label: String) {
    // M3 Expressive selection: rounded square when unselected (8dp), full pill (20dp) + emphasized label when selected.
    val corner by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (selected) 20.dp else 8.dp,
        animationSpec = vibe.tube.ui.theme.VibeMotion.fastSpatial(),
        label = "chipCorner",
    )
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(corner),
        label = {
            Text(
                label,
                maxLines = 1,
                style = if (selected) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge,
            )
        },
    )
}

/**
 * The browse header, in the app's type: the logo and "VibeTube", then search, notifications (signed in) and the
 * round account avatar.
 */
@Composable
internal fun BrowseHeader(
    signedIn: Boolean,
    avatarUrl: String?,
    unseen: Int,
    onSearch: () -> Unit,
    onLogin: () -> Unit,
    onAccount: () -> Unit,
    onNotifications: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(R.drawable.vibe_logo), null,
            Modifier.size(BrowseLogoSize).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)),
        )
        Text(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
        val (searchOrigin, markSearchOrigin) = vibe.tube.ui.components.rememberSearchOrigin()
        TooltipIconButton(VIcon.Search, stringResource(R.string.action_search), { markSearchOrigin(); onSearch() }, modifier = searchOrigin, iconSize = HeaderIconSize)
        if (signedIn) TooltipIconButton(
            VIcon.Notifications,
            stringResource(R.string.notifications_title),
            onNotifications,
            iconSize = HeaderIconSize,
            badge = if (unseen > 0) { { CountBadge(unseen) } } else null,
        )
        Box(
            Modifier
                .size(Sizing.minTouchTarget)
                .clickable(
                    interactionSource = null,
                    indication = androidx.compose.material3.ripple(bounded = false, radius = HeaderAvatarSize / 2),
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClickLabel = stringResource(if (signedIn) R.string.nav_account else R.string.action_sign_in),
                    onClick = if (signedIn) onAccount else onLogin,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (signedIn) Avatar(avatarUrl, HeaderAvatarSize, description = stringResource(R.string.nav_account), shape = CircleShape)
            else Box(
                Modifier.size(HeaderAvatarSize).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                VIconImage(VIcon.Person, stringResource(R.string.action_sign_in), Modifier.size(HeaderIconSize - 2.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

private val BrowseLogoSize = 34.dp

internal val HeaderIconSize = vibe.tube.ui.components.HeaderGlyphSize
internal val HeaderAvatarSize = 34.dp

@Composable
private fun CountBadge(count: Int) {
    val spatial = vibe.tube.ui.theme.VibeMotion.fastSpatial<androidx.compose.ui.unit.IntOffset>()
    val effects = vibe.tube.ui.theme.VibeMotion.fastEffects<Float>()
    androidx.compose.material3.Badge {
        androidx.compose.animation.AnimatedContent(
            targetState = if (count > 99) "99+" else count.toString(),
            transitionSpec = {
                (androidx.compose.animation.slideInVertically(spatial) { it / 2 } +
                    androidx.compose.animation.fadeIn(effects)) togetherWith
                    androidx.compose.animation.fadeOut(effects) using
                    androidx.compose.animation.SizeTransform(clip = false)
            },
            label = "badgeCount",
        ) { Text(it, style = MaterialTheme.typography.labelSmallEmphasized) }
    }
}

@Composable
fun FeedItemContent(item: vibe.tube.youtube.model.FeedItem, queue: List<VideoItem>) {
    when (item) {
        is VideoItem -> VideoCard(item, queue)
        is PlaylistItem -> PlaylistCard(item)
        is ChannelItem -> ChannelRow(item)
        is vibe.tube.youtube.model.PostItem -> {
            val actions = vibe.tube.ui.components.LocalVideoActions.current
            vibe.tube.ui.components.PostCard(item, onOpen = { actions.openPost(item.id, item.detailParams) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    onSearch: () -> Unit,
    onLogin: () -> Unit,
    contentPadding: PaddingValues,
    visibilityScope: AnimatedVisibilityScope? = null,
    feedViewModel: SubscriptionsFeedViewModel = hiltViewModel(),
    channelsViewModel: SubscribedChannelsViewModel = hiltViewModel(),
) {
    var showChannels by remember { androidx.compose.runtime.mutableStateOf(false) }
    val selected by feedViewModel.selectedFeed.collectAsStateWithLifecycle()
    val feedState by selected.state.collectAsStateWithLifecycle()
    val channelsState by channelsViewModel.controller.state.collectAsStateWithLifecycle()
    val channel by feedViewModel.channel.collectAsStateWithLifecycle()
    val grid = savedFeedGrid(channel ?: "all")
    val scrolled by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 0 } }
    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0), topBar = {
        HeaderSurface(scrolled) {
            Column {
                SearchHeaderRow(title = stringResource(R.string.nav_subscriptions), onSearch = onSearch,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), visibilityScope = visibilityScope)
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.subscriptions_your_channels), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    androidx.compose.material3.TextButton(onClick = { showChannels = true }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.subscriptions_see_all)) }
                }
                androidx.compose.foundation.lazy.LazyRow(
                    contentPadding = PaddingValues(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val channels = channelsState.items.filterIsInstance<ChannelItem>().distinctBy { it.id }
                    items(channels.size, key = { channels[it].id }, contentType = { "sub_channel" }) { i ->
                        val ch = channels[i]
                        val chosen = channel == ch.id
                        val selectedAvatarShape = vibe.tube.ui.theme.VibeShape.expressiveAvatar
                        Column(Modifier.size(width = 88.dp, height = 100.dp)
                            .clip(MaterialTheme.shapes.large)
                            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .bouncyClickable(MaterialTheme.shapes.large) { feedViewModel.select(if (chosen) null else ch.id) }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Avatar(
                                ch.avatars.bestFor(128),
                                52.dp,
                                shape = if (chosen) selectedAvatarShape else CircleShape,
                                channelId = ch.id,
                            )
                            Text(
                                ch.name,
                                Modifier.padding(top = Spacing.xs),
                                style = if (chosen) MaterialTheme.typography.labelSmallEmphasized else MaterialTheme.typography.labelSmall,
                                color = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        if (i >= channels.lastIndex - 3) androidx.compose.runtime.LaunchedEffect(channels.size) { channelsViewModel.loadMore() }
                    }
                    // Unkeyed on purpose: a keyed tail item is the only thing visible before channels load, and
                    // LazyRow would keep it anchored in view, scrolling the row to the end once channels arrive.
                    item {
                        Column(Modifier.size(width = 88.dp, height = 100.dp).bouncyClickable(MaterialTheme.shapes.large) { showChannels = true }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) { VIconImage(VIcon.ArrowForward, null) }
                            Text(stringResource(R.string.subscriptions_see_all), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
                if (channel != null) {
                    val chosen = channelsState.items.filterIsInstance<ChannelItem>().firstOrNull { it.id == channel }
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
                        Text(chosen?.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        val actions = vibe.tube.ui.components.LocalVideoActions.current
                        androidx.compose.material3.TextButton(onClick = { channel?.let(actions::openChannel) }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.subscriptions_open_channel)) }
                    }
                }
            }
        }
    }) { inner ->
        FeedContent(state = feedState, hideShorts = true, onRefresh = feedViewModel::refresh,
            onLoadMore = feedViewModel::loadMore, onLogin = onLogin, gridState = grid,
            contentPadding = PaddingValues(top = inner.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
            emptyTitle = stringResource(R.string.subs_empty_title), emptyBody = stringResource(R.string.subs_empty_body),
        ) { item, queue -> FeedItemContent(item, queue) }
    }
    if (showChannels) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { showChannels = false },
            sheetState = vibe.tube.ui.components.rememberVibeBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Text(stringResource(R.string.nav_subscriptions), style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.padding(Spacing.lg))
            val directory = channelsState.items.filterIsInstance<ChannelItem>().distinctBy { it.id }
            val dirListState = androidx.compose.foundation.lazy.rememberLazyListState()
            androidx.compose.runtime.LaunchedEffect(dirListState, directory.size) {
                androidx.compose.runtime.snapshotFlow {
                    dirListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                }.distinctUntilChanged().collect { last ->
                    if (directory.isNotEmpty() && last >= directory.lastIndex - 3) {
                        channelsViewModel.loadMore()
                    }
                }
            }
            androidx.compose.foundation.lazy.LazyColumn(
                state = dirListState,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
            ) {
                items(directory.size, key = { directory[it].id }, contentType = { "sub_directory_row" }) { i ->
                    val ch = directory[i]
                    Row(Modifier.fillMaxWidth().bouncyClickable(MaterialTheme.shapes.large) { feedViewModel.select(ch.id); showChannels = false }.padding(Spacing.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Avatar(ch.avatars.bestFor(128), 52.dp, channelId = ch.id)
                        Text(ch.name, Modifier.weight(1f))
                        val actions = vibe.tube.ui.components.LocalVideoActions.current
                        TooltipIconButton(VIcon.ArrowForward, stringResource(R.string.subscriptions_open_channel), { showChannels = false; actions.openChannel(ch.id) })
                    }
                }
                if (channelsState.phase != vibe.tube.data.repo.FeedPhase.Idle) item { androidx.compose.material3.LoadingIndicator(Modifier.padding(Spacing.lg)) }
                if (channelsState.failure != null || channelsState.loadMoreFailed) item { androidx.compose.material3.TextButton(onClick = { if (directory.isEmpty()) channelsViewModel.refresh() else channelsViewModel.loadMore() }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.action_retry)) } }
                if (directory.isEmpty() && channelsState.phase == vibe.tube.data.repo.FeedPhase.Idle && channelsState.failure == null) item { Text(stringResource(R.string.subs_empty_title), Modifier.padding(Spacing.lg)) }
            }
        }
    }

}

private const val HOME_STALE_MS = 20L * 60 * 1000
