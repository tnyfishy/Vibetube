package vibe.tube.feature.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import vibe.tube.R
import vibe.tube.account.AuthState
import vibe.tube.feature.watch.CommentInputState
import vibe.tube.feature.watch.CommentItem
import vibe.tube.feature.watch.CommentsEmptyStates
import vibe.tube.feature.watch.CommentsFooter
import vibe.tube.feature.watch.CommentsHeader
import vibe.tube.feature.watch.LocalBusyComments
import vibe.tube.feature.watch.LocalCommentInput
import vibe.tube.feature.watch.LocalCommentNotice
import vibe.tube.feature.watch.LocalCommentSignedIn
import vibe.tube.feature.watch.LocalDislikeComment
import vibe.tube.feature.watch.LocalPreviewReplies
import vibe.tube.feature.watch.LocalRateComment
import vibe.tube.feature.watch.LocalReplyComment
import vibe.tube.feature.watch.clearFocusOnOutsideTap
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.CenterLoading
import vibe.tube.ui.components.LocalVideoActions
import vibe.tube.ui.components.PostCard
import vibe.tube.ui.components.StateMessage
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.theme.Spacing

/** A community post on its own page: the whole post, then its comments, which can be rated and answered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostScreen(onBack: () -> Unit, onLogin: () -> Unit, viewModel: PostViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val comments = viewModel.comments
    val commentState by comments.state.collectAsStateWithLifecycle()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val actions = LocalVideoActions.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.post_title)) },
                navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        val detail = state.detail
        when {
            detail != null -> {
                val list = rememberLazyListState()
                val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                LaunchedEffect(list, commentState.comments.size) {
                    snapshotFlow {
                        val info = list.layoutInfo
                        (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
                    }.distinctUntilChanged().filter { it }.collect { comments.loadMore() }
                }
                val input = remember(detail.post.id) { CommentInputState() }
                CompositionLocalProvider(LocalCommentInput provides input) {
                    Column(Modifier.fillMaxSize().padding(inner)) {
                        LazyColumn(
                            state = list,
                            modifier = Modifier.fillMaxWidth().weight(1f).clearFocusOnOutsideTap(focusManager),
                            contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            // A post's own page leaves the count off its comment button; the comment section knows it.
                            item(key = "post") { PostCard(detail.post.copy(commentCountText = detail.post.commentCountText ?: commentState.totalText), expanded = true) }
                            item(key = "header") {
                                CommentsHeader(
                                    commentState, auth, onSort = comments::changeSort,
                                    onPost = { text, done -> comments.postComment(text, done) }, onLogin = onLogin, showComposer = false,
                                )
                            }
                            item(key = "state") { CommentsEmptyStates(commentState, comments::retry) }
                            items(commentState.comments.size, key = { "c:${commentState.comments[it].id}" }, contentType = { "post_comment" }) { index ->
                                val comment = commentState.comments[index]
                                CompositionLocalProvider(
                                    LocalRateComment provides { c, heart -> comments.rateComment(c, heart) },
                                    LocalDislikeComment provides { c -> comments.rateComment(c, dislike = true) },
                                    LocalReplyComment provides { c, text, done -> comments.postReply(c, text, done) },
                                    LocalPreviewReplies provides comments::previewReplies,
                                    LocalCommentSignedIn provides (auth is AuthState.Verified),
                                    LocalCommentNotice provides comments::commentNotice,
                                    LocalBusyComments provides commentState.busyComments,
                                ) {
                                    CommentItem(
                                        comment = comment,
                                        replies = commentState.replies[comment.id],
                                        canReply = auth is AuthState.Verified,
                                        onToggleReplies = { comments.toggleReplies(comment) },
                                        onMoreReplies = { comments.loadMoreReplies(comment.id) },
                                        onReply = { text, done -> comments.postReply(comment, text, done) },
                                        onOpenAuthor = actions::openChannel,
                                    )
                                }
                            }
                            if (commentState.loadingMore) item(key = "more") {
                                Box(Modifier.fillMaxWidth().padding(Spacing.md), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
                            }
                            if (commentState.loadMoreError) item(key = "more-error") {
                                TextButton(shapes = ButtonDefaults.shapes(), onClick = comments::loadMore) {
                                    Text(stringResource(R.string.feed_load_more_failed))
                                }
                            }
                        }
                        CommentsFooter(commentState, auth, onPost = { text, done -> comments.postComment(text, done) }, onLogin = onLogin)
                    }
                }
            }
            state.loading -> CenterLoading(Modifier.padding(inner))
            else -> StateMessage(
                VIcon.Info, stringResource(R.string.post_unavailable), null, Modifier.padding(inner),
                primaryLabel = stringResource(R.string.action_retry), onPrimary = viewModel::load,
            )
        }
    }
}
