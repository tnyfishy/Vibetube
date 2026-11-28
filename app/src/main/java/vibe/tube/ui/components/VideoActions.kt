package vibe.tube.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import vibe.tube.youtube.model.PlaylistItem
import vibe.tube.youtube.model.VideoItem

interface VideoActions {
    fun play(video: VideoItem, queue: List<VideoItem>)
    fun openChannel(channelId: String)
    fun openPlaylist(playlistId: String, title: String?)
    fun save(video: VideoItem)
    fun watchLater(video: VideoItem)
    fun share(video: VideoItem)
    fun login()
    fun playPlaylist(playlistId: String, shuffle: Boolean)
                                                                                                   
    fun playMix(mix: PlaylistItem) = openPlaylist(mix.id, mix.title)
    fun hideChannel(video: VideoItem)
    fun download(video: VideoItem)
    /** Opens a community post on its own page, with its comments. */
    fun openPost(postId: String, params: String?) {}
    /** Likes or unlikes [post]; [onResult] gets whether it took (false when signed out or refused). */
    fun likePost(post: vibe.tube.youtube.model.PostItem, like: Boolean, onResult: (Boolean) -> Unit) = onResult(false)
    /** Touch-down hint: start resolving and pre-connecting [video] before `onClick` fires. */
    fun preload(video: VideoItem) {}
    /** Cancels an in-flight touch-down preload if the gesture turns into a scroll/drag. */
    fun cancelPreload(videoId: String) {}
    /** Idle viewport hint: pre-resolve top visible videos when the player is idle. */
    fun preloadVisible(videos: List<VideoItem>) {}
}

object NoOpVideoActions : VideoActions {
    override fun play(video: VideoItem, queue: List<VideoItem>) = Unit
    override fun openChannel(channelId: String) = Unit
    override fun openPlaylist(playlistId: String, title: String?) = Unit
    override fun save(video: VideoItem) = Unit
    override fun watchLater(video: VideoItem) = Unit
    override fun share(video: VideoItem) = Unit
    override fun login() = Unit
    override fun playPlaylist(playlistId: String, shuffle: Boolean) = Unit
    override fun hideChannel(video: VideoItem) = Unit
    override fun download(video: VideoItem) = Unit
}

val LocalVideoActions = staticCompositionLocalOf<VideoActions> { NoOpVideoActions }

data class MenuEntry(val label: String, val icon: Int, val onClick: () -> Unit)

val LocalMiniPlayerPadding = androidx.compose.runtime.compositionLocalOf { androidx.compose.ui.unit.Dp.Hairline }

val LocalQueueMode = staticCompositionLocalOf { false }

val LocalCurrentChannelId = staticCompositionLocalOf<String?> { null }

val LocalHiddenChannels = staticCompositionLocalOf<Set<String>> { emptySet() }
