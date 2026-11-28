package vibe.tube.feature.post

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vibe.tube.account.AuthState
import vibe.tube.account.SessionManager
import vibe.tube.data.repo.AccountActions
import vibe.tube.feature.common.UiEvents
import vibe.tube.feature.nav.PostRoute
import vibe.tube.feature.shorts.ShortComments
import vibe.tube.youtube.YouTubeProvider
import vibe.tube.youtube.model.PostDetail
import javax.inject.Inject

data class PostUiState(val detail: PostDetail? = null, val loading: Boolean = true, val error: Throwable? = null)

/** One community post, opened from a channel's Posts tab or a notification, with its comments. */
@HiltViewModel
class PostViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val provider: YouTubeProvider,
    private val actions: AccountActions,
    session: SessionManager,
    events: UiEvents,
) : ViewModel() {
    private val route = savedState.toRoute<PostRoute>()
    private val mutable = MutableStateFlow(PostUiState())
    val state: StateFlow<PostUiState> = mutable.asStateFlow()
    val authState: StateFlow<AuthState> = session.authState
    val comments = ShortComments(viewModelScope, provider, actions, events, fetch = provider::postComments)

    init { load() }

    fun load() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val detail = provider.post(actions.publicCall(), route.id, route.params)
                mutable.update { PostUiState(detail = detail, loading = false) }
                comments.open(detail.post.id, detail.commentsToken, emptyList(), detail.post.commentCountText, authKey = authState.value.toString())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { PostUiState(loading = false, error = e) }
            }
        }
    }
}
