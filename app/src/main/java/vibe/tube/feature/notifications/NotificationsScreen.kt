package vibe.tube.feature.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.account.AuthState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.Avatar
import vibe.tube.ui.components.RemoteImage
import vibe.tube.ui.components.StateMessage
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.vibeSegmentedColors
import vibe.tube.ui.theme.Spacing
import vibe.tube.youtube.model.NotificationItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onOpen: (NotificationItem) -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    LaunchedEffect(listState, state.items.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }.collect { if (it) viewModel.loadMore() }
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.notifications_title)) },
                navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            when {
                auth is AuthState.Guest -> StateMessage(
                    VIcon.Notifications,
                    stringResource(R.string.notifications_title),
                    stringResource(R.string.notifications_login),
                    primaryLabel = stringResource(R.string.action_sign_in),
                    onPrimary = onLogin,
                )
                state.loading && state.items.isEmpty() -> androidx.compose.material3.LoadingIndicator(Modifier.align(Alignment.Center))
                state.items.isEmpty() -> StateMessage(
                    VIcon.Notifications,
                    stringResource(R.string.notifications_empty),
                    null,
                    primaryLabel = if (state.error != null) stringResource(R.string.action_retry) else null,
                    onPrimary = if (state.error != null) viewModel::refresh else null,
                )
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    itemsIndexed(state.items, key = { _, it -> it.id }, contentType = { _, _ -> "notification_item" }) { index, item ->
                        NotificationRow(item, index, state.items.size) { onOpen(item) }
                    }
                    if (state.loadingMore) {
                        item(key = "more", contentType = "loading_more") {
                            Box(Modifier.fillMaxWidth().padding(Spacing.lg), contentAlignment = Alignment.Center) { androidx.compose.material3.LoadingIndicator(Modifier.size(40.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationRow(item: NotificationItem, index: Int, count: Int, onClick: () -> Unit) {
    val container = if (!item.read) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer
    SegmentedListItem(
        onClick = onClick,
        shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = count),
        colors = vibeSegmentedColors(containerColor = container),
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (!item.read) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent),
                )
                Avatar(item.avatar, 42.dp)
            }
        },
        supportingContent = item.timeText?.let { time ->
            { Text(time, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        trailingContent = item.thumbnail?.let { thumb ->
            {
                RemoteImage(
                    thumb,
                    null,
                    Modifier.size(width = 96.dp, height = 54.dp).clip(MaterialTheme.shapes.small),
                )
            }
        },
    ) {
        Text(
            item.title,
            style = if (!item.read) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
