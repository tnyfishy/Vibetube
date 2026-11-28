package vibe.tube.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vibe.tube.support.Fixtures
import vibe.tube.youtube.model.ChannelItem
import vibe.tube.youtube.model.LikeStatus
import vibe.tube.youtube.model.PlaylistItem
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.parser.AccountParser
import vibe.tube.youtube.parser.CommentsParser
import vibe.tube.youtube.parser.FeedParser
import vibe.tube.youtube.parser.ItemParsers
import vibe.tube.youtube.parser.SuggestParser
import vibe.tube.youtube.parser.WatchParser

class ParserTest {
    @Test fun modernMemberThumbnailBadgesDoNotBecomeTheDuration() {
        val node = kotlinx.serialization.json.Json.parseToJsonElement("""{
            "contentId":"member00001","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
            "metadata":{"lockupMetadataViewModel":{"title":{"content":"Member video"}}},
            "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[
                {"thumbnailBadgeViewModel":{"text":"Hội viên","badgeStyle":"BADGE_STYLE_TYPE_MEMBERS_ONLY"}},
                {"thumbnailBadgeViewModel":{"text":"12:34"}}
            ]}}]}}
        }""")
        val video = ItemParsers.parse("lockupViewModel", node) as VideoItem
        assertTrue(video.membersOnly)
        assertEquals("12:34", video.durationText)
        val ordinary = ItemParsers.parse("lockupViewModel", kotlinx.serialization.json.Json.parseToJsonElement(
            """{"contentId":"regular0001","contentType":"LOCKUP_CONTENT_TYPE_VIDEO","metadata":{"lockupMetadataViewModel":{"title":{"content":"Hội viên"}}}}"""
        )) as VideoItem
        assertFalse("a title is not a membership badge", ordinary.membersOnly)
    }


    @Test
    fun creatorHeartsComeFromToolbarStateNotAuthorIdentity() {
        val raw = Fixtures.text("comments_page.json")
        val original = CommentsParser.parse(Fixtures.json.parseToJsonElement(raw))
        assertTrue(original.comments.isNotEmpty())
        assertTrue(original.comments.none { it.creatorHeart })
        val hearted = CommentsParser.parse(Fixtures.json.parseToJsonElement(
            raw.replace("TOOLBAR_HEART_STATE_UNHEARTED", "TOOLBAR_HEART_STATE_HEARTED")))
        assertTrue(hearted.comments.all { it.creatorHeart })
    }

    @Test
    fun searchResultsParseVideosWithMetadataAndContinuation() {
        val page = FeedParser.parse(Fixtures.json("search_videos.json"))
        val videos = page.items.filterIsInstance<VideoItem>()
        assertTrue(videos.size >= 8)
        videos.forEach {
            assertTrue(it.id.length == 11)
            assertTrue(it.title.isNotBlank())
            assertTrue(it.thumbnails.isNotEmpty())
            assertTrue(it.thumbnails.all { t -> t.url.startsWith("https://") })
        }
        val first = videos.first()
        assertNotNull(first.channelName)
        assertNotNull(first.channelId)
        assertNotNull(first.durationSeconds)
        assertNotNull(page.continuation)
        assertEquals(videos.map { it.id }.distinct().size, videos.size)
    }

    @Test
    fun lockupVideosAreParsedFromSearchResults() {
        val page = FeedParser.parse(Fixtures.json("search_videos.json"))
        val lockups = page.items.filterIsInstance<VideoItem>().filter { it.channelAvatar != null }
        assertTrue(lockups.isNotEmpty())
    }

    @Test
    fun playlistSearchProducesPlaylistItems() {
        val items = FeedParser.parse(Fixtures.json("search_playlists.json")).items
        assertTrue(items.isNotEmpty())
        items.forEach {
            it as PlaylistItem
            assertTrue(it.id.startsWith("PL") || it.id.startsWith("RD") || it.id.startsWith("OL") || it.id.length > 10)
            assertTrue(it.title.isNotBlank())
            assertNotNull(it.videoCountText)
            assertTrue(it.thumbnails.isNotEmpty())
        }
    }

    @Test
    fun channelSearchProducesChannelItems() {
        val items = FeedParser.parse(Fixtures.json("search_channels.json")).items
        assertTrue(items.isNotEmpty())
        items.forEach {
            it as ChannelItem
            assertTrue(it.id.startsWith("UC"))
            assertTrue(it.name.isNotBlank())
            assertTrue(it.avatars.all { t -> t.url.startsWith("https://") })
        }
    }

    @Test
    fun playlistPageParsesVideosAndContinuationViewModel() {
        val page = FeedParser.parse(Fixtures.json("playlist_page.json"))
        val videos = page.items.filterIsInstance<VideoItem>()
        assertEquals(8, videos.size)
        assertNotNull(page.continuation)
        assertTrue(page.continuation!!.length > 20)
    }

    @Test
    fun guestHomeHasNoItemsAndNoFallback() {
        val page = FeedParser.parse(Fixtures.json("home_guest.json"))
        assertTrue(page.items.isEmpty())
        assertNull(page.continuation)
    }

    @Test
    fun homeFeedStructureSkipsAdsAndKeepsOrder() {
        val page = FeedParser.parse(Fixtures.json("home_logged_in_structure.json"))
        assertFalse(page.items.any { it.id.startsWith("AD_SYNTH") })
        assertEquals(1, page.adsSkipped)
        assertEquals("HOME_PAGE_2_TOKEN", page.continuation)
        assertEquals(4, page.items.size)
    }

    @Test
    fun homeContinuationResponseYieldsNextToken() {
        val page = FeedParser.parse(Fixtures.json("home_logged_in_page2_structure.json"))
        assertEquals("HOME_PAGE_3_TOKEN", page.continuation)
        assertEquals(2, page.items.size)
        assertEquals(1, page.adsSkipped)
    }

    @Test
    fun adKeysAreRecognized() {
        assertTrue(ItemParsers.isAdKey("adSlotRenderer"))
        assertTrue(ItemParsers.isAdKey("promotedSparklesWebRenderer"))
        assertTrue(ItemParsers.isAdKey("inFeedAdLayoutRenderer"))
        assertFalse(ItemParsers.isAdKey("videoRenderer"))
        assertFalse(ItemParsers.isAdKey("addToPlaylistRenderer"))
        assertFalse(ItemParsers.isAdKey("loadMoreRenderer"))
    }

    @Test
    fun collaborationOwnerFallsBackToItsFirstChannel() {
        val info = WatchParser.parse(Fixtures.json("watch_next_collab.json"), "laPdumEeWDE")
        assertEquals("UC8xcqP8Q9o0xDK401prRRHg", info.channel?.id)
        assertEquals("JAKE \$ING", info.channel?.name)
        assertEquals("@jakesing_", info.channel?.handle)
        assertNotNull(info.channel?.avatar)
        val collaborators = info.channel?.collaborators.orEmpty()
        assertEquals(listOf("JAKE \$ING", "BESCENE"), collaborators.map { it.name })
        assertEquals(listOf("UC8xcqP8Q9o0xDK401prRRHg", "UCcxzVo5ZQPCFHQy_DpxFIGg"), collaborators.map { it.id })
        assertEquals("@jakesing_", collaborators.first().handle)
        assertTrue(collaborators.all { it.avatar != null && it.handle?.startsWith("@") == true && it.subscriberText != null })
    }

    @Test
    fun watchPageParsesMetadataChannelRelatedAndComments() {
        val info = WatchParser.parse(Fixtures.json("watch_next.json"), "dQw4w9WgXcQ")
        assertTrue(info.title.contains("Rick Astley"))
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", info.channel?.id)
        assertEquals(false, info.channel?.subscribed)
        assertEquals(LikeStatus.Indifferent, info.likeStatus)
        assertTrue(info.related.size >= 4)
        assertNotNull(info.relatedContinuation)
        assertNotNull(info.commentsToken)
        assertEquals(2, info.commentSorts.size)
        assertTrue(info.commentSorts.first().selected)
        assertNotNull(info.viewCountText)
        assertNotNull(info.autoplayVideoId)
    }

    @Test
    fun commentsPageParsesThreadsFromEntityMutations() {
        val page = CommentsParser.parse(Fixtures.json("comments_page.json"))
        assertEquals(4, page.comments.size)
        page.comments.forEach {
            assertTrue(it.text.isNotBlank())
            assertTrue(it.authorName.isNotBlank())
            assertFalse(it.isReply)
        }
        assertNotNull(page.comments.first().repliesToken)
        assertNotNull(page.continuation)
    }

    @Test
    fun commentRepliesAreMarkedAsReplies() {
        val page = CommentsParser.parse(Fixtures.json("comment_replies.json"))
        assertTrue(page.comments.isNotEmpty())
        assertTrue(page.comments.all { it.isReply })
        assertNotNull(page.continuation)
    }

    @Test
    fun guestAccountMenuIsReportedAsLoggedOut() {
        val root = Fixtures.json("account_menu_guest.json")
        assertEquals(true, AccountParser.isLoggedOut(root))
        assertFalse(AccountParser.parseMenu(root).loggedIn)
    }

    @Test
    fun loggedInMenuRequiresActiveAccountHeader() {
        val ok = AccountParser.parseMenu(Fixtures.json("account_menu_logged_in_structure.json"))
        assertTrue(ok.loggedIn)
        assertEquals("Test User", ok.name)
        assertEquals("@testuser", ok.handle)
        val noHeader = AccountParser.parseMenu(Fixtures.json("home_logged_in_structure.json"))
        assertFalse(noHeader.loggedIn)
    }

    @Test
    fun accountsListYieldsPrimaryAndBrandIdentity() {
        val ids = AccountParser.parseIdentities(Fixtures.json("accounts_list_structure.json"))
        assertEquals(2, ids.size)
        assertNull(ids[0].pageId)
        assertEquals("1234567890", ids[1].pageId)
        assertEquals("1234567890", ids[1].key)
    }

    @Test
    fun suggestionsParseJsonpPayload() {
        val body = """window.google.ac.h(["lofi",[["lofi hip hop",0],["lofi girl",0]],{"k":1}])"""
        assertEquals(listOf("lofi hip hop", "lofi girl"), SuggestParser.parse(body))
        assertTrue(SuggestParser.parse("garbage").isEmpty())
    }

    @Test
    fun durationParsing() {
        assertEquals(5415, ItemParsers.durationSeconds("1:30:15"))
        assertEquals(125, ItemParsers.durationSeconds("2:05"))
        assertNull(ItemParsers.durationSeconds("LIVE"))
        assertNull(ItemParsers.durationSeconds(null))
    }

    @Test
    fun feedParserSinglePassPreservesHistoryGroupsChipsAdsAndContinuation() {
        val root = Fixtures.json.parseToJsonElement(
            """
            {
              "header": {
                "chipCloudChipRenderer": {
                  "text": {"simpleText": "Tất cả"},
                  "navigationEndpoint": {"browseEndpoint": {"browseId": "FEwhat_to_watch", "params": "p0"}},
                  "isSelected": true
                }
              },
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "itemSectionRenderer": {
                        "header": {
                          "itemSectionHeaderRenderer": {
                            "title": {"simpleText": "Hôm nay"}
                          }
                        },
                        "contents": [
                          {
                            "videoRenderer": {
                              "videoId": "vid1",
                              "title": {"simpleText": "Video 1"}
                            }
                          },
                          {
                            "adSlotRenderer": {}
                          }
                        ]
                      }
                    },
                    {
                      "continuationItemRenderer": {
                        "continuationEndpoint": {
                          "continuationCommand": {"token": "NEXT_HIST"}
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val page = FeedParser.parse(root)
        assertEquals(1, page.items.size)
        val item = page.items.first() as VideoItem
        assertEquals("vid1", item.id)
        assertEquals("Hôm nay", item.historyGroup)
        assertEquals(1, page.adsSkipped)
        assertEquals("NEXT_HIST", page.continuation)
        assertEquals(listOf("Tất cả"), page.chips.map { it.title })
    }
}
