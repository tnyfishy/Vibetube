package vibe.tube.data.repo

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import vibe.tube.youtube.ProviderCall
import vibe.tube.youtube.YouTubeProvider
import vibe.tube.youtube.model.*

/**
 * Up next follows YouTube's own related list in its own order, as Flow does: it already spans the video's topic, its
 * channel and the viewer's wider interests. A title search used to lead it, which filled the list with re-uploads and
 * near copies of the same video; now only a small discovery lane from the home feed is woven in, near duplicates are
 * dropped, and one channel never takes several places in a row.
 */
class UpNextRecommendations(private val provider: YouTubeProvider) {
    suspend fun enrich(call: ProviderCall, info: WatchInfo): List<FeedItem> {
        val discovery = safely { provider.home(call, null).items }
        return mix(info.videoId, info.related, discovery, info.title)
    }

    private suspend fun safely(block: suspend () -> List<FeedItem>): List<FeedItem> = try {
        withTimeoutOrNull(8_000) { block() }.orEmpty()
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyList() }

    companion object {
        /** One discovery pick after every this many related videos. */
        private const val DISCOVERY_EVERY = 4
        private const val DISCOVERY_MAX = 6
        /** A channel takes at most this many places in a row. */
        private const val SAME_CHANNEL_RUN = 2

        internal fun topicQuery(title: String): String = title
            .replace(Regex("\\b(official|music video|lyrics?|visualizer|audio|mv|4k|8k|hd|full)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim().take(100).trim()

        private fun words(title: String): Set<String> =
            topicQuery(title).lowercase().split(' ').filter { it.length > 1 }.toSet()

        /** Two titles that share nearly all their words: the same video uploaded again, or a lyric/cover/remix copy. */
        internal fun nearDuplicate(a: Set<String>, b: Set<String>): Boolean {
            if (a.size < 2 || b.size < 2) return false
            val shared = a.intersect(b).size
            return shared.toFloat() / minOf(a.size, b.size) >= 0.8f
        }

        internal fun mix(currentId: String, related: List<FeedItem>, discovery: List<FeedItem>, currentTitle: String = ""): List<FeedItem> {
            fun videos(items: List<FeedItem>) = items.filterIsInstance<VideoItem>().filter {
                it.id != currentId && !it.isShort && it.availability == VideoAvailability.Available
            }
            val original = videos(related)
            val originalIds = original.mapTo(HashSet()) { it.id }
            val explore = videos(discovery).filter { it.id !in originalIds }.take(DISCOVERY_MAX)
            val woven = buildList {
                var e = 0
                original.forEachIndexed { i, video ->
                    add(video)
                    if ((i + 1) % DISCOVERY_EVERY == 0) explore.getOrNull(e++)?.let(::add)
                }
                addAll(explore.drop(e))
            }.distinctBy { it.id }
            // Near copies of the video playing, or of one already listed, give nothing new.
            val seen = mutableListOf(words(currentTitle))
            val distinct = woven.filter { video ->
                val w = words(video.title)
                if (seen.any { nearDuplicate(it, w) }) false else { seen += w; true }
            }.toMutableList()
            val result = mutableListOf<FeedItem>()
            while (distinct.isNotEmpty()) {
                val run = result.takeLast(SAME_CHANNEL_RUN).filterIsInstance<VideoItem>().map { it.channelId }
                val crowded = run.size == SAME_CHANNEL_RUN && run.distinct().size == 1 && run.first() != null
                val next = if (!crowded) 0 else distinct.indexOfFirst { it.channelId != run.first() }.takeIf { it >= 0 } ?: 0
                result += distinct.removeAt(next)
            }
            return result + related.filterNot { it is VideoItem }.distinctBy { it.id }
        }

        /**
         * What autoplay plays next: YouTube's pick, unless it is a video this session just played, a near copy of the one
         * ending, or yet another from a channel that has held the last few videos; then the first related video that is not.
         */
        internal fun autoplay(
            current: WatchInfo,
            recentIds: Collection<String>,
            recentChannels: List<String?>,
        ): VideoItem? {
            val currentWords = words(current.title)
            val candidates = current.related.filterIsInstance<VideoItem>().filter {
                it.id != current.videoId && !it.isShort && !it.isLive && it.availability == VideoAvailability.Available &&
                    it.id !in recentIds && !nearDuplicate(currentWords, words(it.title))
            }
            val channelRun = (recentChannels + current.channel?.id).takeLast(3)
            val stuckOn = channelRun.firstOrNull()?.takeIf { c -> channelRun.size == 3 && channelRun.all { it == c } }
            fun fits(v: VideoItem) = stuckOn == null || v.channelId != stuckOn
            val youtubePick = candidates.firstOrNull { it.id == current.autoplayVideoId }
            return youtubePick?.takeIf(::fits) ?: candidates.firstOrNull(::fits) ?: youtubePick ?: candidates.firstOrNull()
        }
    }
}
