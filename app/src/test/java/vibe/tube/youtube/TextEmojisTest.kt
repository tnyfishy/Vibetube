package vibe.tube.youtube

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import vibe.tube.support.Fixtures
import vibe.tube.youtube.parser.*

class TextEmojisTest {
    @Test fun pageCatalogOverridesFallbackAndFindsChannelEmojiInsideArrays() {
        val root = Json.parseToJsonElement("""{"emojis":[{"emojiId":"channel/custom","shortcuts":[":custom:",":eyes-purple-crying:"],"image":{"thumbnails":[{"url":"https://example.com/channel.png"}]}}]}""")
        assertEquals("https://example.com/channel.png", emojiCatalog(root)[":custom:"])
        assertEquals("https://example.com/channel.png", emojiCatalog(root)[":eyes-purple-crying:"])
    }
    @Test fun globalShortcodesResolveEvenOnContinuationPagesWithoutPickerMetadata() {
        val content = Json.parseToJsonElement("""{"content":"Hello :eyes-purple-crying: :eyes-purple-crying:"}""")
        val emojis = content.textEmojis(emojiCatalog(Json.parseToJsonElement("{}")))
        assertEquals(2, emojis.size)
        assertEquals(6, emojis[0].start)
        assertTrue(emojis.all { it.url.startsWith("https://yt3.ggpht.com/") })
        assertEquals(":eyes-purple-crying:", content.textOf()!!.substring(emojis[0].start, emojis[0].end))
    }

    @Test fun attributedImageRunsUseUtf16OffsetsAndRejectOutOfBoundsRanges() {
        val content = Json.parseToJsonElement("""{"content":"🎉 :custom:","imageRuns":[{"startIndex":3,"length":8,"image":{"sources":[{"url":"https://example.com/emoji.png"}]}},{"startIndex":100,"length":2,"image":{"sources":[{"url":"https://example.com/bad.png"}]}}]}""")
        val image = content.textEmojis(emptyMap()).single()
        assertEquals(3, image.start)
        assertEquals(":custom:", image.label)
    }

    @Test fun legacyEmojiRunsPreserveTextAndFollowingLinkOffsets() {
        val content = Json.parseToJsonElement("""{"runs":[{"text":"Hi "},{"emoji":{"emojiId":"channel/custom","isCustomEmoji":true,"shortcuts":[":custom:"],"image":{"thumbnails":[{"url":"https://example.com/custom.png"}]}}},{"text":" link","navigationEndpoint":{"urlEndpoint":{"url":"https://example.com"}}}]}""")
        assertEquals("Hi :custom: link", content.textOf())
        assertEquals(3, content.textEmojis(emptyMap()).single().start)
        assertEquals(11, content.textLinks().single().start)
    }

    @Test fun commentsParserCarriesEmojisOnModernCommentsAndReplies() {
        val original = Fixtures.text("comments_page.json")
        val root = Json.parseToJsonElement(original.replace("We've known each other", ":eyes-purple-crying: We've known each other"))
        // Inject into the actual modern content payload rather than a standalone helper.
        val comments = CommentsParser.parse(root).comments
        val sample = comments.first()
        val patched = Json.parseToJsonElement(original.replace(sample.text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n"), ":eyes-purple-crying:"))
        assertTrue(CommentsParser.parse(patched).comments.any { it.emojis.isNotEmpty() })
    }
}
