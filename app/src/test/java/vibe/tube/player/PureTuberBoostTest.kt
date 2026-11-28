@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package vibe.tube.player

import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vibe.tube.core.Clock
import vibe.tube.network.ClientProfile
import vibe.tube.network.InnerTubeClient
import vibe.tube.network.InnerTubeConfig
import vibe.tube.player.sabr.core.SabrEvent
import vibe.tube.player.sabr.core.SabrSessionState
import vibe.tube.player.sabr.core.SabrStreamController
import vibe.tube.player.sabr.integration.SabrFormat
import vibe.tube.player.sabr.integration.SabrOffer
import vibe.tube.player.sabr.integration.SabrTimestampOffsetExtractorsFactory
import vibe.tube.player.sabr.network.SabrDataSource
import vibe.tube.player.sabr.proto.FormatBufferedRange
import vibe.tube.player.sabr.proto.FormatId
import vibe.tube.youtube.model.ContentLocale
import vibe.tube.youtube.model.VideoAvailability
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.player.ClientUserAgents
import vibe.tube.youtube.player.EmbedConfigFetcher
import vibe.tube.youtube.player.KidsChannelStore
import vibe.tube.youtube.player.ResolveResult
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.ResolvedMediaCache
import vibe.tube.youtube.player.StreamResolver
import vibe.tube.youtube.player.WebTokenModeStore
import java.net.InetAddress

@OptIn(ExperimentalCoroutinesApi::class)
class PureTuberBoostTest {

    private fun sampleSabrOffer() = SabrOffer(
        streamingUrl = "https://rr1---sn-test.googlevideo.com/videoplayback?sabr=1&expire=9999999999",
        ustreamerConfig = byteArrayOf(1, 2, 3),
        poToken = "pot",
        visitorId = "visitor",
        cpn = "cpn123",
        clientNameId = 2,
        clientVersion = "2.20250122.04.00",
        clientUserAgent = "ua",
        durationMs = 120_000L,
        formats = listOf(
            SabrFormat(248, 1L, "", "video/webm; codecs=\"vp09.00.40.08\"", 1_500_000, 1080, null, false, false),
            SabrFormat(251, 1L, "", "audio/webm; codecs=\"opus\"", 128_000, 0, null, false, true),
        ),
    )

    private fun sampleVideo(
        id: String,
        isLive: Boolean = false,
        isShort: Boolean = false,
        availability: VideoAvailability = VideoAvailability.Available,
    ) = VideoItem(
        id = id,
        title = "Title $id",
        channelName = "Channel",
        channelId = "UC_TEST",
        channelAvatar = null,
        thumbnails = emptyList(),
        durationText = "3:00",
        durationSeconds = 180,
        viewCountText = "1M",
        publishedText = "1 day ago",
        isLive = isLive,
        isShort = isShort,
        availability = availability,
    )

    private fun sampleMedia(id: String, sabr: SabrOffer? = null, live: Boolean = false) = ResolvedMedia(
        videoId = id,
        title = "Title $id",
        author = "Author",
        durationSeconds = 120,
        isLive = live,
        hlsUrl = null,
        muxed = emptyList(),
        videoOnly = emptyList(),
        audioOnly = emptyList(),
        captions = emptyList(),
        expiresAtMillis = null,
        clientName = "MWEB",
        userAgent = "ua",
        skippedCipherFormats = 0,
        sabr = sabr,
    )

    @Test
    fun resolvedMediaCacheStoresAndEvictsSabrOffersWhileSkippingLive() {
        var now = 10_000L
        val cache = ResolvedMediaCache<String>(object : Clock { override fun nowMillis() = now })
        val sabrMedia = sampleMedia("kids1", sabr = sampleSabrOffer())
        cache.put("kids1", sabrMedia)
        assertEquals(sabrMedia, cache.get("kids1"))

        now += 44_999L
        assertEquals(sabrMedia, cache.get("kids1"))
        now += 1L
        assertNull(cache.get("kids1"))

        cache.put("live1", sampleMedia("live1", sabr = sampleSabrOffer(), live = true))
        assertNull(cache.get("live1"))
    }

    @Test
    fun sabrControllerDoesNotWedgeOnPacedEmptyResponsesWhileHealthyBufferRemains() = runBlocking {
        // UMP part 58 (STREAM_PROTECTION_STATUS), length 2, payload [0x08, 0x01] (status=OK, no media)
        val okStatusOnly = byteArrayOf(58, 2, 0x08, 0x01)
        val server = MockWebServer().apply { start() }
        try {
            repeat(4) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/vnd.yt-ump")
                        .body(Buffer().write(okStatusOnly))
                        .build(),
                )
            }
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
            val state = SabrSessionState().apply {
                streamingUrl = server.url("/videoplayback?sabr=1").toString()
                videoId = "kids_healthy"
                durationMs = 180_000L
                playheadPositionMs = 5_000L
                selectedAudioItag = 251
                selectedVideoItag = 248
                cpn = "cpn"
                addBufferedRange(true, FormatBufferedRange(FormatId(251, 1L), 0L, 30_000L, 1, 3))
                addBufferedRange(false, FormatBufferedRange(FormatId(248, 1L), 0L, 25_000L, 1, 5))
            }
            val controller = SabrStreamController(SabrDataSource("ua", http), state)
            val events = mutableListOf<SabrEvent>()
            val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                controller.events.toList(events)
            }

            repeat(4) { controller.requestNextSegments() }
            assertFalse(controller.lastResponseHadMedia)
            assertTrue("healthy 20s buffer must not emit fatal wedge error: $events", events.none { it is SabrEvent.Error })
            collector.cancel()
        } finally {
            server.close()
        }
    }

    @Test
    fun sabrControllerStillEscalatesWhenStarvedOfMedia() = runBlocking {
        val okStatusOnly = byteArrayOf(58, 2, 0x08, 0x01)
        val server = MockWebServer().apply { start() }
        try {
            repeat(3) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/vnd.yt-ump")
                        .body(Buffer().write(okStatusOnly))
                        .build(),
                )
            }
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
            val state = SabrSessionState().apply {
                streamingUrl = server.url("/videoplayback?sabr=1").toString()
                videoId = "kids_starved"
                durationMs = 180_000L
                playheadPositionMs = 5_000L
                selectedAudioItag = 251
                selectedVideoItag = 248
                cpn = "cpn"
            }
            val controller = SabrStreamController(SabrDataSource("ua", http), state)
            val events = mutableListOf<SabrEvent>()
            val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                controller.events.toList(events)
            }

            repeat(3) { controller.requestNextSegments() }
            val fatal = events.filterIsInstance<SabrEvent.Error>().lastOrNull()
            assertNotNull("starved session must still fail fast after 3 medialess responses", fatal)
            assertFalse(fatal!!.recoverable)
            assertEquals(-3, fatal.code)
            collector.cancel()
        } finally {
            server.close()
        }
    }

    @Test
    fun sabrOffsetTrackOutputRebasesVideoAndDropsPreStartAudio() {
        val videoTimes = mutableListOf<Long>()
        val audioTimes = mutableListOf<Long>()

        fun recordingOutput(dest: MutableList<Long>) = object : TrackOutput {
            override fun format(format: Format) {}
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = length
            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {}
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                dest += timeUs
            }
        }

        val baseUs = 75_000_000L
        val audioTrack = SabrTimestampOffsetExtractorsFactory.OffsetTrackOutput(
            delegate = recordingOutput(audioTimes),
            baseOffsetUsProvider = { baseUs },
            dropNegativeSamples = true,
        )
        audioTrack.sampleMetadata(70_000_000L, 1, 100, 0, null)
        audioTrack.sampleMetadata(74_980_000L, 1, 100, 0, null)
        audioTrack.sampleMetadata(75_000_000L, 1, 100, 0, null)
        audioTrack.sampleMetadata(75_020_000L, 1, 100, 0, null)
        assertEquals(listOf(0L, 20_000L), audioTimes)

        val videoTrack = SabrTimestampOffsetExtractorsFactory.OffsetTrackOutput(
            delegate = recordingOutput(videoTimes),
            baseOffsetUsProvider = { baseUs },
            dropNegativeSamples = false,
        )
        videoTrack.sampleMetadata(74_995_000L, 1, 1000, 0, null) // minor jitter clamps to 0 without dropping keyframe
        videoTrack.sampleMetadata(75_000_000L, 1, 1000, 0, null)
        videoTrack.sampleMetadata(75_033_333L, 0, 500, 0, null)
        assertEquals(listOf(0L, 0L, 33_333L), videoTimes)

        // Offset 0 passes through untouched
        val zeroTimes = mutableListOf<Long>()
        val zeroTrack = SabrTimestampOffsetExtractorsFactory.OffsetTrackOutput(
            delegate = recordingOutput(zeroTimes),
            baseOffsetUsProvider = { 0L },
            dropNegativeSamples = true,
        )
        zeroTrack.sampleMetadata(123_456L, 1, 50, 0, null)
        assertEquals(listOf(123_456L), zeroTimes)
    }

    @Test
    fun embedConfigFetcherReusesConfigAcrossVideosInSameLocaleWithNoCookieReferer() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""<script>ytcfg.set({"sts":20780,"encryptedHostFlags":"REUSABLE_FLAG"});</script>""")
                    .build(),
            )
            val http = OkHttpClient.Builder()
                .proxy(java.net.Proxy.NO_PROXY)
                .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                .build()
            var now = 1_000_000L
            val fetcher = EmbedConfigFetcher(
                http = { http },
                clock = object : Clock { override fun nowMillis() = now },
                baseUrl = "http://127.0.0.1:${server.port}",
            )

            val first = fetcher.fetch("vidA", ContentLocale("vi", "VN"))
            val second = fetcher.fetch("vidB", ContentLocale("vi", "VN"))
            assertEquals("REUSABLE_FLAG", first?.encryptedHostFlags)
            assertEquals(first, second)
            assertEquals("second video in same locale should reuse cached embed config", 1, server.requestCount)

            val req = server.takeRequest()
            assertEquals("https://www.youtube-nocookie.com/?videoID=vidA", req.headers["Referer"])
        } finally {
            server.close()
        }
    }

    @Test
    fun kidsOrderPrioritizesTvHtml5BeforeWebEmbeddedAndLearnsChannelFromDeepLink() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val base = "http://127.0.0.1:${server.port}"
            val http = OkHttpClient.Builder()
                .proxy(java.net.Proxy.NO_PROXY)
                .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                .build()
            val playerCalls = mutableListOf<String>()
            val visitorCalls = mutableListOf<String>()
            val playableTvJson = """
                {
                  "playabilityStatus": { "status": "OK" },
                  "videoDetails": { "title": "Baby Song", "author": "Kids", "channelId": "UC_LEARNED_DEEP", "lengthSeconds": "90" },
                  "streamingData": {
                    "formats": [
                      {
                        "itag": 22,
                        "url": "https://rr1.googlevideo.com/videoplayback?itag=22&c=TVHTML5",
                        "mimeType": "video/mp4; codecs=\"avc1.64001F, mp4a.40.2\"",
                        "bitrate": 1500000,
                        "width": 1280,
                        "height": 720
                      }
                    ]
                  }
                }
            """.trimIndent()
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    val body = request.body?.utf8().orEmpty()
                    return when {
                        path.endsWith("/visitor_id") -> {
                            visitorCalls += body
                            MockResponse.Builder().code(200).body("""{"responseContext":{"visitorData":"CgsWARM123"}}""").build()
                        }
                        path.endsWith("/player") -> {
                            val name = when {
                                body.contains("VISIONOS") -> "VISIONOS"
                                body.contains("TVHTML5") -> "TVHTML5"
                                body.contains("WEB_EMBEDDED_PLAYER") -> "WEB_EMBEDDED_PLAYER"
                                else -> "OTHER"
                            }
                            playerCalls += name
                            val respBody = if (name == "VISIONOS") {
                                """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"This video is unavailable"}}"""
                            } else {
                                playableTvJson
                            }
                            MockResponse.Builder().code(200).body(respBody).build()
                        }
                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
            val persistedChannels = mutableSetOf<String>()
            var persistedMode: String? = "VideoBound"
            val client = InnerTubeClient(http, Json { ignoreUnknownKeys = true }, Clock.System, InnerTubeConfig(maxAttempts = 1))
            val visionOs = ClientProfile("VISIONOS", "1.04", "101", ClientUserAgents.VISIONOS, nativeApp = true, baseUrl = "$base/youtubei/v1/")
            val tvProfile = ClientProfile("TVHTML5", "5.20260707", "7", ClientUserAgents.TV_TIZEN, solvesFormats = false, baseUrl = "$base/youtubei/v1/")
            val embedProfile = ClientProfile(
                "WEB_EMBEDDED_PLAYER", "1.20260710.01.00", "56", ClientUserAgents.WEB,
                solvesFormats = false, baseUrl = "$base/youtubei/v1/", extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
            )
            // Make both TVHTML5 and WEB_EMBEDDED_PLAYER match solvesFormats order semantics with TVHTML5 listed after embed to test explicit priority.
            val resolver = StreamResolver(
                client = client,
                profiles = listOf(visionOs, embedProfile.copy(solvesFormats = true), tvProfile.copy(solvesFormats = true)),
                embedConfigs = EmbedConfigFetcher(http = { http }, baseUrl = base),
                kidsChannelStore = object : KidsChannelStore {
                    override fun read(): Set<String> = persistedChannels.toSet()
                    override fun write(channels: Set<String>) {
                        persistedChannels.clear()
                        persistedChannels.addAll(channels)
                    }
                },
                webTokenModeStore = object : WebTokenModeStore {
                    override fun read(): String? = persistedMode
                    override fun write(mode: String?) { persistedMode = mode }
                },
            )

            // warmUp should warm native visitor as well as web visitor.
            resolver.warmUp(ContentLocale.Default)
            assertTrue("warmUp should fetch native visitor_id", visitorCalls.any { it.contains("VISIONOS") })

            // Deep link: channelId = null, yet resolver learns UC_LEARNED_DEEP from videoDetails.channelId
            // and picks TVHTML5 ahead of WEB_EMBEDDED_PLAYER.
            val first = resolver.resolve("deepKids1", ContentLocale.Default, null, channelId = null) as ResolveResult.Playable
            assertEquals("TVHTML5", first.media.clientName)
            assertEquals(listOf("VISIONOS", "TVHTML5"), playerCalls)
            assertTrue("expected channel learned from videoDetails", "UC_LEARNED_DEEP" in persistedChannels)

            // Invalidating token clears persisted web token mode.
            resolver.reportTokenRejected()
            assertNull(persistedMode)
        } finally {
            server.close()
        }
    }

    @Test
    fun streamPreloaderHandlesTouchDownPriorityIdleLimitsAndGuards() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var now = 100_000L
        var idleAllowed = true
        var currentId: String? = "playing"
        val resolved = mutableListOf<String>()
        val warmed = mutableListOf<String>()
        val idleGate = CompletableDeferred<Unit>()

        val preloader = StreamPreloader(
            scope = this,
            resolveVideo = { video ->
                if (video.id == "v1") idleGate.await()
                resolved += video.id
                sampleMedia(video.id)
            },
            warmMedia = { media -> warmed += media.videoId },
            canRunIdle = { idleAllowed },
            isCurrentVideo = { it == currentId },
            dispatcher = dispatcher,
            nowMs = { now },
            idleDebounceMs = 200L,
            idleLimit = 2,
            cooldownMs = 30_000L,
        )

        // Eligible filtering: skips live, short, unavailable, current, duplicates; caps at limit=2.
        preloader.preloadVisible(
            listOf(
                sampleVideo("playing"),
                sampleVideo("live", isLive = true),
                sampleVideo("short", isShort = true),
                sampleVideo("priv", availability = VideoAvailability.Private),
                sampleVideo("v1"),
                sampleVideo("v1"),
                sampleVideo("v2"),
                sampleVideo("v3"),
            ),
        )

        // Touch-down cancels pending idle job and immediately resolves + warms touched video.
        preloader.onTouchDown(sampleVideo("touched"))
        advanceUntilIdle()
        assertEquals(listOf("touched"), resolved)
        assertEquals(listOf("touched"), warmed)

        // Cooldown prevents redundant touch-down re-preload of same video.
        preloader.onTouchDown(sampleVideo("touched"))
        advanceUntilIdle()
        assertEquals(1, resolved.size)

        // Unblock v1 and verify idle preloading respects limit=2.
        idleGate.complete(Unit)
        preloader.preloadVisible(listOf(sampleVideo("v1"), sampleVideo("v2"), sampleVideo("v3")))
        advanceUntilIdle()
        assertEquals(listOf("touched", "v1", "v2"), resolved)
        assertEquals(listOf("touched", "v1", "v2"), warmed)

        // When playback becomes busy (idleAllowed=false), idle preload defers until player becomes idle.
        idleAllowed = false
        preloader.preloadVisible(listOf(sampleVideo("v4")))
        advanceUntilIdle()
        assertEquals(listOf("touched", "v1", "v2"), resolved)

        // Once player reaches Ready (idleAllowed=true) and notifies onPlayerIdle(), deferred batch runs.
        idleAllowed = true
        preloader.onPlayerIdle()
        advanceUntilIdle()
        assertEquals(listOf("touched", "v1", "v2", "v4"), resolved)

        // cancelIdle() clears any deferred batch so stale watch related videos do not preload after switching videos.
        idleAllowed = false
        preloader.preloadVisible(listOf(sampleVideo("v5")))
        preloader.cancelIdle()
        idleAllowed = true
        preloader.onPlayerIdle()
        advanceUntilIdle()
        assertEquals(listOf("touched", "v1", "v2", "v4"), resolved)

        // clearHistory resets cooldown so video can be preloaded again.
        preloader.clearHistory()
        preloader.onTouchDown(sampleVideo("touched"))
        advanceUntilIdle()
        assertEquals(listOf("touched", "v1", "v2", "v4", "touched"), resolved)
    }

    @Test
    fun streamWarmupHostProbeUrlExtractsValidHttpsHostsOnly() {
        assertEquals(
            "https://rr15---sn-42u-i5olr.googlevideo.com/generate_204",
            StreamWarmup.hostProbeUrl("https://rr15---sn-42u-i5olr.googlevideo.com/videoplayback?expire=123"),
        )
        assertNull(StreamWarmup.hostProbeUrl("http://insecure.googlevideo.com/videoplayback"))
        assertNull(StreamWarmup.hostProbeUrl(""))
    }
}
