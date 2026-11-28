package vibe.tube.data

import org.junit.Assert.*
import org.junit.Test
import vibe.tube.data.repo.UpNextRecommendations
import vibe.tube.support.video
import vibe.tube.youtube.model.ChannelBadge
import kotlinx.coroutines.test.runTest
import vibe.tube.support.FakeProvider
import vibe.tube.support.Fixtures
import vibe.tube.youtube.ProviderCall
import vibe.tube.youtube.model.*
import vibe.tube.youtube.parser.WatchParser

class UpNextRecommendationsTest {
    @Test fun discoveryFailureStillReturnsOriginalVideos() = runTest {
        val info = WatchParser.parse(Fixtures.json("watch_next.json"), "current").copy(title = "Android battery tips", related = listOf(video("related")))
        val provider = object : FakeProvider() {
            override suspend fun home(call: ProviderCall, continuation: String?): Page<FeedItem> = throw java.io.IOException("offline")
        }
        val result = UpNextRecommendations(provider).enrich(ProviderCall(ContentLocale("vi", "VN"), null), info)
        assertEquals(listOf("related"), result.map { it.id })
    }
    @Test fun topicQueryKeepsContentAndRemovesUploadBoilerplate() {
        assertEquals("Tri Kỷ Phan Mạnh Quỳnh", UpNextRecommendations.topicQuery("Tri Kỷ - Phan Mạnh Quỳnh (4K Official MV)"))
    }

    @Test fun keepsYoutubeOrderWeavesDiscoveryAndSpreadsChannels() {
        val related = (1..8).map { video("r$it").copy(title = "Video $it about thing$it", channelId = if (it <= 4) "big" else "ch$it", channelBadge = ChannelBadge.Verified) }
        val discovery = (1..4).map { video("d$it").copy(title = "Discovery $it pick$it", channelId = "other$it") }
        val result = UpNextRecommendations.mix("current", related + video("current"), discovery + video("short").copy(isShort = true))
        assertEquals(result.size, result.distinctBy { it.id }.size)
        assertEquals("r1", result.first().id)
        assertTrue(result.take(6).any { it.id == "d1" })
        assertFalse(result.any { it.id == "current" || it.id == "short" })
        val channels = result.filterIsInstance<VideoItem>().map { it.channelId }
        assertFalse(channels.windowed(3).any { w -> w.all { it == "big" } })
    }

    @Test fun dropsNearCopiesOfTheCurrentVideo() {
        val related = listOf(
            video("copy").copy(title = "Tri Kỷ Phan Mạnh Quỳnh Lyrics"),
            video("other").copy(title = "Hành trình khám phá Hà Giang"),
        )
        val result = UpNextRecommendations.mix("current", related, emptyList(), "Tri Kỷ - Phan Mạnh Quỳnh (Official MV)")
        assertEquals(listOf("other"), result.map { it.id })
    }

    @Test fun autoplaySkipsRecentAndLeavesAChannelThatHeldTheLastVideos() {
        val info = WatchParser.parse(Fixtures.json("watch_next.json"), "current").copy(
            title = "Episode 3", autoplayVideoId = "same",
            channel = ChannelRef("big", "Big", null, null, null),
            related = listOf(
                video("played").copy(title = "Something else", channelId = "x"),
                video("same").copy(title = "Episode 4 new", channelId = "big"),
                video("fresh").copy(title = "Cooking at home", channelId = "y"),
            ),
        )
        assertEquals("same", UpNextRecommendations.autoplay(info, setOf("played"), listOf("a"))?.id)
        assertEquals("fresh", UpNextRecommendations.autoplay(info, setOf("played"), listOf("big", "big"))?.id)
    }

    @Test fun keepsOriginalRecommendationsIfSupplementalSourcesFail() {
        val related = listOf(video("one"), video("two"))
        assertEquals(related, UpNextRecommendations.mix("current", related, emptyList()))
    }
}
