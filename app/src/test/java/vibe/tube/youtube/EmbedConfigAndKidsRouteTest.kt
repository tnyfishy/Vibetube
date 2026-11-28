package vibe.tube.youtube

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vibe.tube.core.Clock
import vibe.tube.network.ClientProfile
import vibe.tube.network.InnerTubeClient
import vibe.tube.network.InnerTubeConfig
import vibe.tube.youtube.model.ContentLocale
import vibe.tube.youtube.player.ClientUserAgents
import vibe.tube.youtube.player.EmbedConfigFetcher
import vibe.tube.youtube.player.KidsChannelStore
import vibe.tube.youtube.player.ResolveResult
import vibe.tube.youtube.player.StreamResolver
import vibe.tube.youtube.potoken.PoTokenMinter
import java.net.InetAddress

class EmbedConfigAndKidsRouteTest {
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var base: String
    private var now = 1_000_000L
    private val clock = object : Clock { override fun nowMillis() = now }

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        base = "http://127.0.0.1:${server.port}"
        http = OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY)
            .dns { listOf(InetAddress.getByName("127.0.0.1")) }
            .build()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun embedFetcherParsesHostFlagsAndStsAndCaches() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""<html><script>ytcfg.set({"sts":20345,"embedded_player_response":"foo","encryptedHostFlags":"AbCdEf\u003d\u003d"});</script></html>""")
                .build(),
        )
        val fetcher = EmbedConfigFetcher(http = { http }, clock = clock, baseUrl = base)
        val first = fetcher.fetch("kidsVid123", ContentLocale.Default)
        assertNotNull(first)
        assertEquals("AbCdEf==", first!!.encryptedHostFlags)
        assertEquals(20345, first.signatureTimestamp)

        // Cached within TTL without another HTTP call.
        val second = fetcher.fetch("kidsVid123", ContentLocale.Default)
        assertEquals(first, second)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun webEmbeddedPlayerSendsHostFlagsAndExtractsDashRanges() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""<script>ytcfg.set({"sts":20999,"encryptedHostFlags":"HOST_FLAG_XYZ"});</script>""")
                .build(),
        )
        val playerJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Kids Song", "author": "Kids", "lengthSeconds": "90" },
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=137&c=WEB_EMBEDDED_PLAYER",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "bitrate": 1200000,
                    "width": 1920,
                    "height": 1080,
                    "contentLength": "9000000",
                    "initRange": { "start": "0", "end": "712" },
                    "indexRange": { "start": "713", "end": "1140" }
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140&c=WEB_EMBEDDED_PLAYER",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "contentLength": "1400000",
                    "initRange": { "start": "0", "end": "610" },
                    "indexRange": { "start": "611", "end": "920" }
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(playerJson).build())

        val client = InnerTubeClient(
            http = http,
            json = Json { ignoreUnknownKeys = true },
        )
        val embedProfile = ClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            version = "1.20260710.01.00",
            nameId = "56",
            userAgent = ClientUserAgents.WEB,
            signatureTimestamp = true,
            solvesFormats = false,
            baseUrl = "$base/youtubei/v1/",
            extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
        )
        val embedFetcher = EmbedConfigFetcher(http = { http }, clock = clock, baseUrl = base)
        val resolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(embedProfile),
            embedConfigs = embedFetcher,
        )

        val result = resolver.resolve("kids1234567", ContentLocale.Default, null) as ResolveResult.Playable
        val v = result.media.videoOnly.single()
        assertEquals(0L, v.initStart)
        assertEquals(712L, v.initEnd)
        assertEquals(713L, v.indexStart)
        assertEquals(1140L, v.indexEnd)

        val req1 = server.takeRequest()
        assertEquals("/embed/kids1234567", req1.url.encodedPath)
        val req2 = server.takeRequest()
        val body = req2.body!!.utf8()
        assertTrue(body.contains(""""encryptedHostFlags":"HOST_FLAG_XYZ""""))
        assertTrue(body.contains(""""embedUrl":"https://www.youtube.com/embed/kids1234567""""))
        assertTrue(body.contains(""""signatureTimestamp":20999"""))
        assertTrue(StreamResolver.SABR_ENABLED)
        assertEquals(ClientUserAgents.mweb(), ClientUserAgents.forClient("MWEB", "fallback"))
    }

    @Test
    fun kidsRaceReturnsFastEmbeddedWithoutWaitingForSlowWebDirect() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""<script>ytcfg.set({"sts":20999,"encryptedHostFlags":"HOST_FLAG_XYZ"});</script>""")
                .build(),
        )
        val playerJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Kids Song", "author": "Kids", "lengthSeconds": "90" },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18&c=WEB_EMBEDDED_PLAYER",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "bitrate": 500000,
                    "width": 640,
                    "height": 360
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(playerJson).build())

        val slowMinter = object : PoTokenMinter {
            override suspend fun mint(identifier: String): String? {
                delay(2_000)
                return null
            }
            override fun invalidate() {}
            override fun warmUp() {}
        }
        val client = InnerTubeClient(http, Json { ignoreUnknownKeys = true }, clock, InnerTubeConfig(maxAttempts = 1))
        val embedProfile = ClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            version = "1.20260710.01.00",
            nameId = "56",
            userAgent = ClientUserAgents.WEB,
            signatureTimestamp = true,
            solvesFormats = false,
            baseUrl = "$base/youtubei/v1/",
            extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
        )
        val resolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(embedProfile),
            poTokens = slowMinter,
            embedConfigs = EmbedConfigFetcher(http = { http }, clock = clock, baseUrl = base),
        )
        resolver.markKidsVideo("kidsFastRace")

        val startedAt = System.currentTimeMillis()
        val result = resolver.resolve("kidsFastRace", ContentLocale.Default, null) as ResolveResult.Playable
        val elapsedMs = System.currentTimeMillis() - startedAt

        assertEquals("WEB_EMBEDDED_PLAYER", result.media.clientName)
        assertTrue("kids race should not wait for slow 2s MWEB token (elapsed=${elapsedMs}ms)", elapsedMs < 1_000L)
    }

    @Test
    fun kidsChannelIsLearnedAfterNativeUnavailableAndSkipsNativeOnNextVideo() = runBlocking {
        val playableJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Kids Song", "author": "Kids", "lengthSeconds": "90" },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18&c=WEB_EMBEDDED_PLAYER",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "bitrate": 500000,
                    "width": 1280,
                    "height": 720
                  }
                ]
              }
            }
        """.trimIndent()
        val playerClients = mutableListOf<String>()
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.endsWith("/visitor_id") -> MockResponse.Builder()
                        .code(200)
                        .body("""{"responseContext":{"visitorData":"Cgs123456"}}""")
                        .build()
                    path.startsWith("/embed/") -> MockResponse.Builder()
                        .code(200)
                        .body("""<script>ytcfg.set({"sts":20999,"encryptedHostFlags":"HOST_FLAG_XYZ"});</script>""")
                        .build()
                    path.endsWith("/player") -> {
                        val body = request.body?.utf8().orEmpty()
                        val isVisionOs = body.contains("VISIONOS")
                        playerClients += if (isVisionOs) "VISIONOS" else "WEB_EMBEDDED_PLAYER"
                        MockResponse.Builder()
                            .code(200)
                            .body(
                                if (isVisionOs) """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"This video is unavailable"}}"""
                                else playableJson,
                            )
                            .build()
                    }
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }

        val persisted = mutableSetOf<String>()
        val store = object : KidsChannelStore {
            override fun read(): Set<String> = persisted.toSet()
            override fun write(channels: Set<String>) {
                persisted.clear()
                persisted.addAll(channels)
            }
        }
        val client = InnerTubeClient(http, Json { ignoreUnknownKeys = true }, clock, InnerTubeConfig(maxAttempts = 1))
        val visionOs = ClientProfile(
            name = "VISIONOS",
            version = "1.04",
            nameId = "101",
            userAgent = ClientUserAgents.VISIONOS,
            nativeApp = true,
            baseUrl = "$base/youtubei/v1/",
        )
        val embedProfile = ClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            version = "1.20260710.01.00",
            nameId = "56",
            userAgent = ClientUserAgents.WEB,
            signatureTimestamp = true,
            solvesFormats = false,
            baseUrl = "$base/youtubei/v1/",
            extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
        )
        val resolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(visionOs, embedProfile),
            embedConfigs = EmbedConfigFetcher(http = { http }, clock = clock, baseUrl = base),
            kidsChannelStore = store,
        )

        val first = resolver.resolve("kidsVid1", ContentLocale.Default, null, channelId = "UC_KIDS") as ResolveResult.Playable
        assertEquals("WEB_EMBEDDED_PLAYER", first.media.clientName)
        assertTrue("UC_KIDS" in persisted)
        assertEquals(listOf("VISIONOS", "WEB_EMBEDDED_PLAYER"), playerClients)

        // New resolver instance with same store proves persistence + 0 VISIONOS calls for kidsVid2.
        val secondResolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(visionOs, embedProfile),
            embedConfigs = EmbedConfigFetcher(http = { http }, clock = clock, baseUrl = base),
            kidsChannelStore = store,
        )
        val second = secondResolver.resolve("kidsVid2", ContentLocale.Default, null, channelId = "UC_KIDS") as ResolveResult.Playable
        assertEquals("WEB_EMBEDDED_PLAYER", second.media.clientName)
        assertEquals(listOf("VISIONOS", "WEB_EMBEDDED_PLAYER", "WEB_EMBEDDED_PLAYER"), playerClients)
    }

    @Test
    fun upgradeIfLowReturnsEarlyWhenFastBranchReachesFloor() = runBlocking {
        val low360Json = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Low", "author": "A", "lengthSeconds": "90" },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "bitrate": 500000,
                    "width": 640,
                    "height": 360
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(low360Json).build())

        val slowMinter = object : PoTokenMinter {
            override suspend fun mint(identifier: String): String? {
                delay(2_500)
                return null
            }
            override fun invalidate() {}
            override fun warmUp() {}
        }
        val hdMedia = vibe.tube.youtube.player.ResolvedMedia(
            videoId = "upgradeFast",
            title = "HD",
            author = "A",
            durationSeconds = 90,
            isLive = false,
            hlsUrl = null,
            muxed = listOf(
                vibe.tube.youtube.player.StreamFormat(
                    itag = 22,
                    url = "https://rr1.googlevideo.com/videoplayback?itag=22",
                    mimeType = "video/mp4",
                    codecs = "avc1",
                    bitrate = 2_000_000,
                    width = 1280,
                    height = 720,
                    fps = 30,
                    qualityLabel = "720p",
                    audioTrackId = null,
                    audioTrackName = null,
                    isDefaultAudio = false,
                    contentLength = null,
                ),
            ),
            videoOnly = emptyList(),
            audioOnly = emptyList(),
            captions = emptyList(),
            expiresAtMillis = null,
            clientName = StreamResolver.FALLBACK_CLIENT,
            userAgent = "ua",
            skippedCipherFormats = 0,
        )
        val client = InnerTubeClient(http, Json { ignoreUnknownKeys = true }, clock, InnerTubeConfig(maxAttempts = 1))
        val resolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(
                ClientProfile(name = "TEST", version = "1", nameId = "1", userAgent = "ua", baseUrl = "$base/youtubei/v1/"),
            ),
            fallback = { _, _ -> hdMedia },
            poTokens = slowMinter,
        )

        val startedAt = System.currentTimeMillis()
        val result = resolver.resolve("upgradeFast", ContentLocale.Default, null) as ResolveResult.Playable
        val elapsedMs = System.currentTimeMillis() - startedAt

        assertEquals(StreamResolver.FALLBACK_CLIENT, result.media.clientName)
        assertTrue("upgradeIfLow should return early without waiting 2.5s for slow SABR (elapsed=${elapsedMs}ms)", elapsedMs < 1_000L)
    }

    @Test
    fun upgradeIfLowSkipsSlowExtractorForKidsWhenSabrIsSkipped() = runBlocking {
        val low360Json = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Kids", "author": "Kids", "lengthSeconds": "90" },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "bitrate": 500000,
                    "width": 640,
                    "height": 360
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(200).body(low360Json).build())

        var fallbackCalls = 0
        val client = InnerTubeClient(http, Json { ignoreUnknownKeys = true }, clock, InnerTubeConfig(maxAttempts = 1))
        val resolver = StreamResolver(
            client = client,
            clock = clock,
            profiles = listOf(
                ClientProfile(name = "TVHTML5", version = "1", nameId = "7", userAgent = "ua", baseUrl = "$base/youtubei/v1/"),
            ),
            fallback = { _, _ ->
                fallbackCalls++
                delay(2_000)
                error("should not run")
            },
        )
        resolver.markKidsVideo("kidsNoExtractor")

        val startedAt = System.currentTimeMillis()
        val result = resolver.resolve("kidsNoExtractor", ContentLocale.Default, null, skipClients = setOf(StreamResolver.SABR_CLIENT)) as ResolveResult.Playable
        val elapsedMs = System.currentTimeMillis() - startedAt

        assertEquals("TVHTML5", result.media.clientName)
        assertEquals(0, fallbackCalls)
        assertTrue("kids resolve without SABR must not stall on slow extractor (elapsed=${elapsedMs}ms)", elapsedMs < 500L)
    }
}
