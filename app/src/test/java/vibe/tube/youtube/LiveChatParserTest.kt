package vibe.tube.youtube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vibe.tube.feature.watch.mergeLiveChatMessages
import vibe.tube.network.InnerTubeClient
import vibe.tube.network.InnerTubeConfig
import vibe.tube.youtube.model.ContentLocale
import vibe.tube.youtube.model.LiveChatBadge
import vibe.tube.youtube.model.LiveChatMessage
import vibe.tube.youtube.parser.LiveChatParser
import vibe.tube.youtube.parser.WatchParser
import java.net.InetAddress

class LiveChatParserTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun extractsInitialLiveChatContinuationAndFiltersFromWatchResponse() {
        val raw = """
            {
              "contents": {
                "twoColumnWatchNextResults": {
                  "results": { "results": { "contents": [
                    { "videoPrimaryInfoRenderer": { "title": { "runs": [{"text": "Live Stream"}] } } },
                    { "videoSecondaryInfoRenderer": { "owner": { "videoOwnerRenderer": { "title": { "runs": [{"text": "Streamer"}] } } } } }
                  ] } },
                  "conversationBar": {
                    "liveChatRenderer": {
                      "continuations": [{ "reloadContinuationData": { "continuation": "CONT_INITIAL" } }],
                      "header": {
                        "liveChatHeaderRenderer": {
                          "viewSelector": {
                            "sortFilterSubMenuRenderer": {
                              "subMenuItems": [
                                { "title": "Top chat", "selected": false, "continuation": { "reloadContinuationData": { "continuation": "CONT_TOP" } } },
                                { "title": "Live chat", "selected": true, "continuation": { "reloadContinuationData": { "continuation": "CONT_LIVE" } } }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val watch = WatchParser.parse(json.parseToJsonElement(raw), "live123")
        // `/next` header subMenuItems hold template tokens without videoId (HTTP 400 on get_live_chat),
        // so initial load must use `liveChatRenderer.continuations` and wait for real filters from `get_live_chat`.
        assertEquals("CONT_INITIAL", watch.liveChatToken)
        assertTrue(watch.liveChatFilters.isEmpty())
    }

    @Test
    fun parsesTextPaidMembershipDeletedActionsAndPollInterval() {
        val raw = """
            {
              "continuationContents": {
                "liveChatContinuation": {
                  "continuations": [
                    { "invalidationContinuationData": { "continuation": "NEXT_CHAT_1", "timeoutMs": 3200 } }
                  ],
                  "actions": [
                    {
                      "addChatItemAction": {
                        "item": {
                          "liveChatTextMessageRenderer": {
                            "id": "m1",
                            "authorName": { "simpleText": "ModUser" },
                            "authorExternalChannelId": "UC_MOD",
                            "authorPhoto": { "thumbnails": [{ "url": "//yt3.ggpht.com/a.jpg" }] },
                            "timestampText": { "simpleText": "12:01" },
                            "authorBadges": [
                              { "liveChatAuthorBadgeRenderer": { "icon": { "iconType": "MODERATOR" } } }
                            ],
                            "message": { "runs": [{ "text": "Welcome everyone!" }] }
                          }
                        }
                      }
                    },
                    {
                      "addChatItemAction": {
                        "item": {
                          "liveChatPaidMessageRenderer": {
                            "id": "m2",
                            "authorName": { "simpleText": "Donor" },
                            "purchaseAmountText": { "simpleText": "${'$'}10.00" },
                            "headerBackgroundColor": 4278237396,
                            "message": { "runs": [{ "text": "Great stream" }] }
                          }
                        }
                      }
                    },
                    {
                      "addChatItemAction": {
                        "item": {
                          "liveChatMembershipItemRenderer": {
                            "id": "m3",
                            "authorName": { "simpleText": "NewMember" },
                            "headerSubtext": { "runs": [{ "text": "Member for 2 months" }] }
                          }
                        }
                      }
                    },
                    {
                      "markChatItemAsDeletedAction": { "targetItemId": "m0" }
                    },
                    {
                      "removeChatItemAction": { "targetItemId": "m_removed" }
                    }
                  ],
                  "header": {
                    "liveChatHeaderRenderer": {
                      "viewSelector": {
                        "sortFilterSubMenuRenderer": {
                          "subMenuItems": [
                            { "title": "Top chat", "selected": true, "continuation": { "reloadContinuationData": { "continuation": "CONT_TOP_BOUND" } } },
                            { "title": "Live chat", "selected": false, "continuation": { "reloadContinuationData": { "continuation": "CONT_LIVE_BOUND" } } }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val page = LiveChatParser.parsePage(json.parseToJsonElement(raw))
        assertEquals("NEXT_CHAT_1", page.continuation)
        assertEquals(3200L, page.pollDelayMs)
        assertEquals(setOf("m0", "m_removed"), page.deletedIds)
        assertEquals(3, page.messages.size)
        assertEquals(2, page.filters.size)
        assertEquals("CONT_TOP_BOUND", page.filters[0].token)
        assertTrue(page.filters[0].selected)
        assertEquals("CONT_LIVE_BOUND", page.filters[1].token)

        val msg0 = page.messages[0]
        assertEquals("ModUser", msg0.authorName)
        assertEquals("https://yt3.ggpht.com/a.jpg", msg0.authorAvatar)
        assertEquals(listOf(LiveChatBadge.Moderator), msg0.badges)
        assertEquals("Welcome everyone!", msg0.text)

        val msg1 = page.messages[1]
        assertEquals("$10.00", msg1.superChatAmount)
        assertEquals(4278237396L, msg1.accentColor)

        val msg2 = page.messages[2]
        assertTrue(msg2.isMembership)
        assertEquals(listOf(LiveChatBadge.Member), msg2.badges)
    }

    @Test
    fun mergeLiveChatMessagesDeduplicatesRemovesDeletedAndCapsBuffer() {
        val initial = (1..248).map { idx ->
            LiveChatMessage("id_$idx", "User$idx", null, null, "Msg $idx")
        }
        val incoming = listOf(
            LiveChatMessage("id_248", "User248", null, null, "Duplicate"),
            LiveChatMessage("id_249", "User249", null, null, "Deleted"),
            LiveChatMessage("id_250", "User250", null, null, "New 1"),
            LiveChatMessage("id_251", "User251", null, null, "New 2"),
            LiveChatMessage("id_252", "User252", null, null, "New 3"),
            LiveChatMessage("id_253", "User253", null, null, "New 4"),
            LiveChatMessage("id_254", "User254", null, null, "New 5"),
        )
        val merged = mergeLiveChatMessages(
            existing = initial,
            incoming = incoming,
            deletedIds = setOf("id_1", "id_249"),
            maxCount = 250,
        )
        assertEquals(250, merged.size)
        assertTrue(merged.none { it.id == "id_1" || it.id == "id_249" })
        assertEquals(1, merged.count { it.id == "id_248" })
        assertEquals("id_254", merged.last().id)
    }

    @Test
    fun liveChatEndpointPostsContinuationAndParsesResponse() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val base = server.url("/youtubei/v1/")
            server.enqueue(
                MockResponse.Builder().code(200).body(
                    """
                    {
                      "continuationContents": {
                        "liveChatContinuation": {
                          "continuations": [{ "timedContinuationData": { "continuation": "CONT_NEXT", "timeoutMs": 4500 } }],
                          "actions": [
                            {
                              "addChatItemAction": {
                                "item": {
                                  "liveChatTextMessageRenderer": {
                                    "id": "chat1",
                                    "authorName": { "simpleText": "Viewer" },
                                    "message": { "runs": [{ "text": "Hello live!" }] }
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                    """.trimIndent(),
                ).build(),
            )
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).dns { listOf(InetAddress.getByName("127.0.0.1")) }.build()
            val client = InnerTubeClient(http, json, config = InnerTubeConfig(baseUrl = base, backoffMillis = 1))
            val provider = InnerTubeProvider(client)
            val page = provider.liveChat(ProviderCall(ContentLocale.Default, null), "CONT_INIT")
            val req = server.takeRequest()
            assertTrue(req.url.encodedPath.endsWith("/live_chat/get_live_chat"))
            assertTrue(req.body!!.utf8().contains(""""continuation":"CONT_INIT""""))
            assertEquals("CONT_NEXT", page.continuation)
            assertEquals(4500L, page.pollDelayMs)
            assertEquals("Hello live!", page.messages.single().text)
        } finally {
            server.close()
        }
    }

    @Test
    fun extractsReplayFlagAndCallsReplayEndpointWithPlayerOffset() = runBlocking {
        val watchJson = """
            {
              "contents": {
                "twoColumnWatchNextResults": {
                  "results": { "results": { "contents": [
                    { "videoPrimaryInfoRenderer": { "title": { "runs": [{"text": "Past Stream"}] } } }
                  ] } },
                  "conversationBar": {
                    "liveChatRenderer": {
                      "isReplay": true,
                      "continuations": [{ "reloadContinuationData": { "continuation": "CONT_REPLAY_INIT" } }]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val watch = WatchParser.parse(json.parseToJsonElement(watchJson), "past123")
        assertEquals("CONT_REPLAY_INIT", watch.liveChatToken)
        assertTrue(watch.liveChatIsReplay)

        val server = MockWebServer().apply { start() }
        try {
            val base = server.url("/youtubei/v1/")
            server.enqueue(
                MockResponse.Builder().code(200).body(
                    """
                    {
                      "continuationContents": {
                        "liveChatContinuation": {
                          "continuations": [
                            { "liveChatReplayContinuationData": { "timeUntilLastMessageMsec": 5000, "continuation": "CONT_REPLAY_NEXT" } },
                            { "playerSeekContinuationData": { "continuation": "CONT_REPLAY_SEEK" } }
                          ],
                          "actions": [
                            {
                              "replayChatItemAction": {
                                "videoOffsetTimeMsec": "123456",
                                "actions": [
                                  {
                                    "addChatItemAction": {
                                      "item": {
                                        "liveChatTextMessageRenderer": {
                                          "id": "r1",
                                          "authorName": { "simpleText": "ArchiveViewer" },
                                          "timestampText": { "simpleText": "2:03" },
                                          "message": { "runs": [{ "text": "Great VOD!" }] }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                    """.trimIndent(),
                ).build(),
            )
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).dns { listOf(InetAddress.getByName("127.0.0.1")) }.build()
            val client = InnerTubeClient(http, json, config = InnerTubeConfig(baseUrl = base, backoffMillis = 1))
            val provider = InnerTubeProvider(client)
            val page = provider.liveChat(ProviderCall(ContentLocale.Default, null), "CONT_REPLAY_INIT", isReplay = true, playerOffsetMs = 120_000L)
            val req = server.takeRequest()
            assertTrue(req.url.encodedPath.endsWith("/live_chat/get_live_chat_replay"))
            val bodyStr = req.body!!.utf8()
            assertTrue(bodyStr.contains(""""continuation":"CONT_REPLAY_INIT""""))
            assertTrue(bodyStr.contains(""""playerOffsetMs":"120000""""))
            assertTrue(page.isReplay)
            assertEquals("CONT_REPLAY_NEXT", page.continuation)
            assertEquals("CONT_REPLAY_SEEK", page.seekContinuation)
            assertEquals(123_456L, page.messages.single().videoOffsetMs)
            assertEquals("Great VOD!", page.messages.single().text)
        } finally {
            server.close()
        }
    }
}
