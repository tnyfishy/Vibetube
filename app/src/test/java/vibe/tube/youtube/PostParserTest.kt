package vibe.tube.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vibe.tube.support.Fixtures
import vibe.tube.youtube.model.NotificationTarget
import vibe.tube.youtube.model.PostItem
import vibe.tube.youtube.parser.FeedParser
import vibe.tube.youtube.parser.PostParser

class PostParserTest {
    @Test fun channelPostsTabListsEveryPostWithItsAttachments() {
        val posts = FeedParser.parse(Fixtures.json("channel_posts.json")).items.filterIsInstance<PostItem>()
        assertEquals(10, posts.size)
        val withVideo = posts.first { it.id == "UgkxvMrKTpUbvqLPjv-lVi7N0wn68DV_NCBQ" }
        assertEquals("tycyv2eoOaU", withVideo.video?.id)
        assertEquals("UCX6OQ3DkcsbYNE6H8uQQuVA", withVideo.channelId)
        assertEquals("MrBeast", withVideo.channelName)
        assertEquals("793", withVideo.commentCountText)
        assertNotNull(withVideo.detailParams)
        assertTrue(withVideo.text.isNotBlank())
        assertEquals(1, posts.first { it.id == "Ugkx2lkCYp85jak0n5z7-bq_4ug2Rntk9iWT" }.images.size)
        assertEquals(10, posts.first { it.id == "UgkxB7POmB4C7U0I3kIEWRZpYfE2t-ieP9CA" }.images.size)
        assertTrue(posts.first { it.id == "UgkxZusu9I1Z-VuU5PGZNA2gclHi8V9CJVZk" }.pollChoices.size >= 2)
    }

    @Test fun postPageHoldsThePostAndItsCommentsToken() {
        val detail = PostParser.parseDetail(Fixtures.json("post_detail.json"))
        assertNotNull(detail)
        assertEquals("UgkxvMrKTpUbvqLPjv-lVi7N0wn68DV_NCBQ", detail!!.post.id)
        assertNotNull(detail.commentsToken)
    }

    @Test fun postLinksOpenThePost() {
        assertEquals(NotificationTarget.Post("UgkxvMrKTpUbvqLPjv-lVi7N0wn68DV_NCBQ"), NotificationTarget.fromUrl("https://www.youtube.com/post/UgkxvMrKTpUbvqLPjv-lVi7N0wn68DV_NCBQ"))
        assertEquals(NotificationTarget.Post("abc"), NotificationTarget.fromUrl("/post/abc"))
    }
}
