package vibe.tube.feature.watch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.Avatar
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.Sizing
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeMotion
import vibe.tube.youtube.model.LiveChatBadge
import vibe.tube.youtube.model.LiveChatFilter
import vibe.tube.youtube.model.LiveChatMessage

@Composable
internal fun LiveChatPreviewCard(
    liveChat: LiveChatUiState,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
) {
    val latest = liveChat.messages.lastOrNull()
    Surface(
        onClick = onOpen,
        shape = MaterialTheme.shapes.largeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(stringResource(R.string.live_chat_short_title), style = MaterialTheme.typography.titleSmall)
                LiveChatBadgeChip()
            }
            when {
                latest != null -> Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    Avatar(latest.authorAvatar, Sizing.avatarSmall + 6.dp, channelId = latest.authorChannelId)
                    val summary = if (latest.text.isNotBlank()) "${latest.authorName}: ${latest.text}" else latest.authorName
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                liveChat.error -> Text(
                    stringResource(R.string.live_chat_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                liveChat.loading -> Box(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth(0.4f))
                }
                else -> Text(
                    stringResource(R.string.live_chat_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun LiveChatPanel(
    visible: Boolean,
    liveChat: LiveChatUiState,
    onClose: () -> Unit,
    onSelectFilter: (LiveChatFilter) -> Unit,
    onRetry: () -> Unit,
    onPollingActive: (Boolean) -> Unit,
) {
    LaunchedEffect(visible) {
        onPollingActive(visible)
    }
    BackHandler(enabled = visible) { onClose() }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(VibeMotion.spatial()) { it } + fadeIn(VibeMotion.effects()),
        exit = slideOutVertically(VibeMotion.spatial()) { it } + fadeOut(VibeMotion.effects()),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = SHEET_RADIUS, topEnd = SHEET_RADIUS),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            LiveChatContent(
                liveChat = liveChat,
                onClose = onClose,
                onSelectFilter = onSelectFilter,
                onRetry = onRetry,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            )
        }
    }
}

@Composable
internal fun LiveChatSideContent(
    liveChat: LiveChatUiState,
    onClose: () -> Unit,
    onSelectFilter: (LiveChatFilter) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LiveChatContent(
        liveChat = liveChat,
        onClose = onClose,
        onSelectFilter = onSelectFilter,
        onRetry = onRetry,
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)),
    )
}

@Composable
private fun LiveChatContent(
    liveChat: LiveChatUiState,
    onClose: () -> Unit,
    onSelectFilter: (LiveChatFilter) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (liveChat.messages.lastIndex).coerceAtLeast(0),
    )
    val scope = rememberCoroutineScope()
    var autoFollow by remember { mutableStateOf(true) }
    var userDragging by remember { mutableStateOf(false) }

    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 2
        }
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    userDragging = true
                    autoFollow = false
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    userDragging = false
                }
            }
        }
    }

    LaunchedEffect(listState.isScrollInProgress, atBottom, userDragging) {
        if (!listState.isScrollInProgress && !userDragging && atBottom) {
            autoFollow = true
        }
    }

    val lastMessageId = liveChat.messages.lastOrNull()?.id
    LaunchedEffect(lastMessageId, liveChat.messages.size, autoFollow) {
        if (autoFollow && liveChat.messages.isNotEmpty()) {
            val target = liveChat.messages.lastIndex
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (lastVisible < 0 || target - lastVisible > 12) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.gutter, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    stringResource(R.string.live_chat_short_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                LiveChatBadgeChip()
            }
            IconButton(onClick = onClose) {
                VIconImage(VIcon.Close, stringResource(R.string.live_chat_close))
            }
        }
        if (liveChat.filters.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                items(liveChat.filters, key = { it.token }, contentType = { "live_chat_filter" }) { filter ->
                    val corner by androidx.compose.animation.core.animateDpAsState(
                        targetValue = if (filter.selected) 20.dp else 8.dp,
                        animationSpec = VibeMotion.fastSpatial(),
                        label = "liveChatFilterCorner",
                    )
                    FilterChip(
                        selected = filter.selected,
                        onClick = {
                            autoFollow = true
                            onSelectFilter(filter)
                        },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(corner),
                        label = {
                            Text(
                                filter.title,
                                style = if (filter.selected) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge,
                            )
                        },
                    )
                }
            }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                liveChat.loading && liveChat.messages.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.ContainedLoadingIndicator()
                }
                liveChat.error && liveChat.messages.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        stringResource(R.string.live_chat_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = onRetry) {
                        Text(stringResource(R.string.live_chat_retry))
                    }
                }
                liveChat.messages.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(Spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.live_chat_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    cacheWindow = LiveChatCacheWindow,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    items(liveChat.messages, key = { it.id }, contentType = { "live_chat_message" }) { msg ->
                        LiveChatMessageRow(msg)
                    }
                }
            }

            if (!autoFollow && !atBottom && liveChat.messages.isNotEmpty()) {
                Surface(
                    onClick = {
                        autoFollow = true
                        scope.launch { listState.animateScrollToItem(liveChat.messages.lastIndex) }
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = Spacing.md),
                ) {
                    Text(
                        stringResource(R.string.live_chat_jump_latest),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChatMessageRow(msg: LiveChatMessage) {
    val containerColor = when {
        msg.superChatAmount != null -> msg.accentColor?.let { Color(it).copy(alpha = 0.22f) }
            ?: MaterialTheme.colorScheme.tertiaryContainer
        msg.isMembership -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    val hasHighlight = msg.superChatAmount != null || msg.isMembership
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (hasHighlight) Spacing.md else 0.dp, vertical = if (hasHighlight) Spacing.sm else 2.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Avatar(msg.authorAvatar, Sizing.avatarSmall + 4.dp, channelId = msg.authorChannelId)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    val authorColor = when {
                        LiveChatBadge.Owner in msg.badges -> MaterialTheme.colorScheme.primary
                        LiveChatBadge.Moderator in msg.badges -> MaterialTheme.colorScheme.secondary
                        LiveChatBadge.Member in msg.badges -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = msg.authorName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = authorColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    badgeLabel(msg.badges)?.let { label ->
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = authorColor,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                    msg.superChatAmount?.let { amount ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = amount,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    msg.timestampText?.takeIf { it.isNotBlank() }?.let { ts ->
                        Text(
                            text = ts,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (msg.text.isNotBlank()) {
                    CommentBody(AnnotatedString(msg.text), msg.emojis, Modifier.fillMaxWidth())
                }
            }
        }
    }
    if (hasHighlight) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = containerColor,
            modifier = Modifier.fillMaxWidth(),
        ) { content() }
    } else {
        content()
    }
}

@Composable
private fun badgeLabel(badges: List<LiveChatBadge>): String? = when {
    LiveChatBadge.Owner in badges -> stringResource(R.string.live_chat_badge_owner)
    LiveChatBadge.Moderator in badges -> stringResource(R.string.live_chat_badge_mod)
    LiveChatBadge.Member in badges -> stringResource(R.string.live_chat_badge_member)
    else -> null
}

@Composable
private fun LiveChatBadgeChip() {
    Surface(
        shape = androidx.compose.foundation.shape.CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = stringResource(R.string.live_chat_chip_live),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private val LiveChatCacheWindow = LazyLayoutCacheWindow(aheadFraction = 1.5f, behindFraction = 0.75f)
