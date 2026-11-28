package vibe.tube.youtube

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import vibe.tube.youtube.model.NotificationTarget
import vibe.tube.youtube.parser.FeedParser
import vibe.tube.youtube.parser.NotificationsParser

class FeedMetadataTest {
    @Test fun nativeChipKeepsItsOpaqueNavigationAndContinuation() {
        val page = FeedParser.parse(Json.parseToJsonElement("""{"header":{"chipCloudChipRenderer":{"text":{"simpleText":"Âm nhạc"},"navigationEndpoint":{"browseEndpoint":{"browseId":"FEwhat_to_watch","params":"opaque-topic"}},"isSelected":false}},"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"next-page"}}}}"""))
        assertEquals("opaque-topic", page.chips.single().params)
        assertEquals("Âm nhạc", page.chips.single().title)
        assertEquals("next-page", page.continuation)
    }
    @Test fun notificationPrefersNavigationOverThumbnailAndRetainsReplyId() {
        val page = NotificationsParser.parse(Json.parseToJsonElement("""{"notificationRenderer":{"shortMessage":{"simpleText":"Reply"},"thumbnail":{"thumbnails":[{"url":"https://image.example/avatar.jpg"}]},"navigationEndpoint":{"commandMetadata":{"webCommandMetadata":{"url":"/watch?v=abcdefghijk&lc=UgParent.reply123"}},"watchEndpoint":{"videoId":"abcdefghijk"}},"notificationId":"n"}}"""))
        val target = page.items.single().target as NotificationTarget.Video
        assertEquals("UgParent.reply123", target.commentId)
        assertEquals(target, NotificationTarget.fromUrl(target.toUrl()))
    }
    @Test fun modernChipViewModelAndShortsShelfAreParsedFromHome() {
        val page = FeedParser.parse(Json.parseToJsonElement("""{
            "header":{"chipBarViewModel":{"chips":[
                {"chipViewModel":{"text":"Tất cả","selected":true,"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"FEwhat_to_watch"}}}}},
                {"chipViewModel":{"text":"Gaming","selected":false,"onTap":{"innertubeCommand":{"continuationCommand":{"token":"chip-tok"}}}}}
            ]}},
            "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":[
                {"richSectionRenderer":{"content":{"richShelfRenderer":{"contents":[
                    {"richItemRenderer":{"content":{"shortsLockupViewModel":{
                        "onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"short123456"}}},
                        "overlayMetadata":{"primaryText":{"content":"Short title"},"secondaryText":{"content":"12 views"}}
                    }}}}
                ]}}}}
            ]}}}}]}}
        }"""))
        assertEquals(listOf("Tất cả", "Gaming"), page.chips.map { it.title })
        assertTrue(page.chips[0].selected)
        assertEquals("chip-tok", page.chips[1].continuation)
        assertTrue((page.items.single() as vibe.tube.youtube.model.VideoItem).isShort)
    }
}
