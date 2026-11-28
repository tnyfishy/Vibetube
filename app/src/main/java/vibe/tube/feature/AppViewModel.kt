package vibe.tube.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.account.AuthState
import vibe.tube.account.SessionManager
import vibe.tube.data.repo.AccountActions
import vibe.tube.data.settings.AppSettings
import vibe.tube.data.settings.SettingsRepository
import vibe.tube.feature.common.UiEvents
import vibe.tube.player.PlayerController
import vibe.tube.player.PlayerEngine
import vibe.tube.youtube.model.VideoItem
import javax.inject.Inject

@HiltViewModel
class AppViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val session: SessionManager,
    private val actions: AccountActions,
    val events: UiEvents,
    val playerController: PlayerController,
    val engine: PlayerEngine,
    val shortsPlayer: vibe.tube.player.ShortsPlayer,
    private val downloads: vibe.tube.download.DownloadManager,
    private val history: vibe.tube.data.repo.LocalHistoryRepository,
    val commentTranslator: vibe.tube.data.translate.CommentTranslator,
    summaries: vibe.tube.data.ai.VideoSummaryRepository,
) : ViewModel() {

    init {
        playerController.captionAi = summaries::translateCaptions
        playerController.captionAiReady = { summaries.keyConfigured.value }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val watchProgress: StateFlow<Map<String, Int>> = session.context
        .map { it?.scopeKey ?: vibe.tube.data.repo.FeedController.GUEST_SCOPE }
        .distinctUntilChanged()
        .flatMapLatest { scope ->
            val source = history.recentPlayback(scope, 400).map { list ->
                list.mapNotNull { e ->
                    val d = e.durationSeconds
                    if (d == null || d <= 0 || e.completed) null
                    else (((e.positionMs / 1000f) / d * 100).toInt().coerceIn(0, 100) / 2 * 2).takeIf { it > 0 }?.let { e.videoId to it }
                }.toMap()
            }.distinctUntilChanged()
            kotlinx.coroutines.flow.flow {
                emit(source.first())
                emitAll(source.drop(1).sample(10_000))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, settingsRepository.latest.value)
    val authState: StateFlow<AuthState> = session.authState
    val avatarUrl: StateFlow<String?> = session.sessions.map { sessions ->
        session.currentSession()?.let { it.activeIdentity?.avatarUrl ?: it.avatarUrl }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val activeSession = session

    fun hideChannel(video: VideoItem) {
        val id = video.channelId ?: return
        val name = video.channelName?.takeIf { it.isNotBlank() } ?: id
        viewModelScope.launch {
            settingsRepository.update { it.copy(hiddenChannels = it.hiddenChannels.filterNot { e -> e.substringBefore('|') == id }.toSet() + "$id|$name") }
            events.post(
                vibe.tube.feature.common.UiMessage(
                    R.string.msg_channel_hidden,
                    listOf(name),
                    R.string.action_undo,
                ) { showChannelAgain(id) },
            )
        }
    }

    private fun showChannelAgain(id: String) {
        viewModelScope.launch {
            settingsRepository.update { it.copy(hiddenChannels = it.hiddenChannels.filterNot { e -> e.substringBefore('|') == id }.toSet()) }
        }
    }

    val downloadJobs: StateFlow<List<vibe.tube.download.DownloadJob>> = downloads.jobs
    fun toggleDownloadPause(id: Long) = downloads.togglePause(id)
    fun cancelDownload(id: Long) {
        downloads.cancel(id)
        events.hideDownloadToast(id)
    }

    fun download(video: VideoItem, choice: vibe.tube.download.DownloadPlanner.Choice, short: Boolean = video.isShort) {
        downloads.enqueue(video, choice, short)
    }

    suspend fun downloadOptions(videoId: String): Result<vibe.tube.download.DownloadPlanner.Options> =
        runCatching { downloads.loadOptions(videoId) }

    fun likePost(post: vibe.tube.youtube.model.PostItem, like: Boolean, onResult: (Boolean) -> Unit) {
        if (session.authState.value !is vibe.tube.account.AuthState.Verified) {
            events.post(R.string.msg_login_required)
            onResult(false)
            return
        }
        val token = if (like) post.likeAction else post.unlikeAction
        if (token == null) {
            events.post(R.string.msg_action_not_reflected)
            onResult(false)
            return
        }
        viewModelScope.launch {
            runCatching { actions.performCommentAction(vibe.tube.youtube.model.CommentAction(token)) }
                .onSuccess { onResult(true) }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; events.postError(e); onResult(false) }
        }
    }

    fun watchLater(video: VideoItem) {
        viewModelScope.launch {
            runCatching { actions.addToPlaylist("WL", video.id) }
                .onSuccess {
                    events.post(
                        vibe.tube.feature.common.UiMessage(
                            resId = R.string.msg_added_to_watch_later,
                            actionResId = R.string.action_undo,
                        ) { undoWatchLater(video.id) },
                    )
                }
                .onFailure(events::postError)
        }
    }

    private fun undoWatchLater(videoId: String) {
        viewModelScope.launch {
            runCatching { actions.removeFromPlaylist("WL", videoId, null) }
                .onSuccess { events.post(R.string.msg_removed_from_watch_later) }
                .onFailure(events::postError)
        }
    }
}
