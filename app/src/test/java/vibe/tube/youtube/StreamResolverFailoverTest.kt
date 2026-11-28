package vibe.tube.youtube

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vibe.tube.core.AppError
import vibe.tube.network.ClientProfile
import vibe.tube.network.InnerTubeClient
import vibe.tube.network.InnerTubeConfig
import vibe.tube.support.Fixtures
import vibe.tube.youtube.model.ContentLocale
import vibe.tube.youtube.player.ResolveResult
import vibe.tube.youtube.player.StreamResolver
import vibe.tube.youtube.player.StreamAvailabilityProbe
import vibe.tube.youtube.potoken.PoTokenMinter
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** One client misbehaving (slow, garbled) must not sink the whole request: the next client gets its turn. */
class StreamResolverFailoverTest {

    private lateinit var server: MockWebServer
    private lateinit var resolver: StreamResolver
    private lateinit var client: InnerTubeClient
    private lateinit var http: OkHttpClient
    private lateinit var profiles: List<ClientProfile>
    private val locale = ContentLocale("en", "US")

    private val playable = """{"playabilityStatus":{"status":"OK"},"streamingData":{"formats":[
        {"itag":18,"url":"https://rr1.googlevideo.com/videoplayback?id=1","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","width":640,"height":360,"bitrate":500000}]},
        "videoDetails":{"title":"t","author":"a","lengthSeconds":"60"}}"""

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).dns { listOf(InetAddress.getByName("127.0.0.1")) }.build()
        client = InnerTubeClient(http, Fixtures.json, { 1_700_000_000_000L }, InnerTubeConfig(maxAttempts = 1, backoffMillis = 1))
        val base = "http://www.youtube.com:${server.port}/"
        profiles = listOf("FIRST", "SECOND").map { ClientProfile(name = it, version = "1", nameId = "1", userAgent = "ua-$it", baseUrl = base) }
        resolver = StreamResolver(client, { 1_700_000_000_000L }, profiles, profileTimeoutMs = 500)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun json(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body)

    @Test
    fun unreadableAnswerFromOneClientFallsThroughToTheNext() = runBlocking {
        server.enqueue(json("<html>not json</html>").build())
        server.enqueue(json(playable).build())
        val result = resolver.resolve("vid", locale, null)
        assertTrue(result is ResolveResult.Playable)
        assertEquals("SECOND", (result as ResolveResult.Playable).media.clientName)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun slowClientIsAbandonedWithinItsBudget() = runBlocking {
        server.enqueue(json(playable).headersDelay(3, TimeUnit.SECONDS).build())
        server.enqueue(json(playable).build())
        val started = System.currentTimeMillis()
        val result = resolver.resolve("vid", locale, null)
        assertEquals("SECOND", (result as ResolveResult.Playable).media.clientName)
        assertTrue("took ${System.currentTimeMillis() - started}ms", System.currentTimeMillis() - started < 2_500)
    }

    @Test
    fun allClientsDownIsReportedAsANetworkError() = runBlocking {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        val error = runCatching { resolver.resolve("vid", locale, null) }.exceptionOrNull()
        assertTrue("got $error", error is AppError.Network)
    }

    @Test
    fun timedOutPrestartedClientIsNotRequestedAgain() = runBlocking {
        val routedHttp = http.newBuilder().addInterceptor { chain ->
            if (chain.request().url.port == server.port) chain.proceed(chain.request()) else {
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK").body("{}".toResponseBody())
                    .build()
            }
        }.build()
        val routedClient = InnerTubeClient(routedHttp, Fixtures.json, config = InnerTubeConfig(maxAttempts = 1))
        val minter = object : PoTokenMinter {
            override suspend fun mint(identifier: String): String? = null
            override fun invalidate() {}
            override fun warmUp() {}
        }
        val resolver = StreamResolver(routedClient, profiles = profiles + profiles.last().copy(name = "THIRD"),
            profileTimeoutMs = 500, poTokens = minter)
        server.enqueue(json("""{"playabilityStatus":{"status":"UNPLAYABLE","reason":"Video unavailable"}}""").build())
        server.enqueue(json(playable).headersDelay(900, TimeUnit.MILLISECONDS).build())
        server.enqueue(json(playable).build())

        val result = resolver.resolve("vid", locale, null) as ResolveResult.Playable

        assertEquals("THIRD", result.media.clientName)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun prerollAnswerReturnsImmediatelyWithDeadlineInsteadOfBlockingProbe() = runBlocking {
        val streamUrl = server.url("/videoplayback?id=1").toString()
        val answer = playable.replace("https://rr1.googlevideo.com/videoplayback?id=1", streamUrl)
            .replace("\"videoDetails\":", "\"adPlacements\":[{\"adPlacementRenderer\":{\"config\":{\"adPlacementConfig\":{\"kind\":\"AD_PLACEMENT_KIND_START\",\"skipOffsetMilliseconds\":5000}},\"renderer\":{\"instreamVideoAdRenderer\":{\"skipOffsetMilliseconds\":5000}}}}],\"videoDetails\":")
        server.enqueue(json(answer).build())
        val resolver = StreamResolver(client, profiles = listOf(profiles.first().copy(solvesFormats = true)), profileTimeoutMs = 500)

        val before = System.currentTimeMillis()
        val result = resolver.resolve("vid", locale, null)

        assertTrue("got $result", result is ResolveResult.Playable)
        val media = (result as ResolveResult.Playable).media
        assertTrue("expected non-blocking prerollDeadlineMs", media.prerollDeadlineMs > before)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun nativeClientsNeverReceiveTheWebBotGuardToken() = runBlocking {
        val minter = object : PoTokenMinter {
            override suspend fun mint(identifier: String): String? = error("Native client requested a web token")
            override fun invalidate() {}
            override fun warmUp() {}
        }
        for (name in listOf("IOS", "ANDROID", "ANDROID_VR")) {
            server.enqueue(json(playable).build())
            val resolver = StreamResolver(client, profiles = listOf(profiles.first().copy(name = name, poToken = true)), poTokens = minter)
            assertTrue(resolver.resolve("vid", locale, null) is ResolveResult.Playable)
            val request = server.takeRequest()
            assertTrue(!request.body!!.utf8().contains("serviceIntegrityDimensions"))
        }
    }

    @Test
    fun reopeningUsesTheResolvedUrlButRecoveryAlwaysRequestsFreshMedia() = runBlocking {
        server.enqueue(json(playable).build())
        val first = resolver.resolve("vid", locale, null) as ResolveResult.Playable
        assertEquals(first, resolver.resolve("vid", locale, null))
        assertEquals(1, server.requestCount)

        server.enqueue(json(playable).build())
        val recovered = resolver.resolve("vid", locale, null, skipClients = setOf("FIRST")) as ResolveResult.Playable
        assertEquals("SECOND", recovered.media.clientName)
        assertEquals(2, server.requestCount)

        server.enqueue(json(playable).build())
        resolver.resolve("vid", locale, null)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun cachedUrlsAreSeparatedByLocaleAndInvalidatedWithTheVisitor() = runBlocking {
        server.enqueue(json(playable).build())
        resolver.resolve("vid", locale, null)
        server.enqueue(json(playable).build())
        resolver.resolve("vid", ContentLocale("vi", "VN"), null)
        assertEquals(2, server.requestCount)
        resolver.rerollVisitor()
        server.enqueue(json(playable).build())
        resolver.resolve("vid", locale, null)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun musicSkipsVideoOnlyClientsAndDoesNotWaitForVideoQualityUpgrades() = runBlocking {
        server.enqueue(json(playable).build())
        val audio = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"itag":251,"url":"https://rr1.googlevideo.com/audio","mimeType":"audio/webm; codecs=\"opus\"","bitrate":160000}]},
            "videoDetails":{"title":"song","author":"artist","lengthSeconds":"180"}}"""
        server.enqueue(json(audio).build())
        var upgrades = 0
        val musicResolver = StreamResolver(client, { 1_700_000_000_000L }, profiles, profileTimeoutMs = 500,
            fallback = { _, _ -> upgrades++; error("music must not fetch a video upgrade") })
        val result = musicResolver.resolve("song", locale, null, audioOnly = true) as ResolveResult.Playable
        assertEquals("SECOND", result.media.clientName)
        assertEquals(251, result.media.audioOnly.single().itag)
        assertEquals(0, upgrades)
        assertEquals(2, server.requestCount)
        assertEquals(result, musicResolver.resolve("song", locale, null, audioOnly = true))
        assertEquals("music reuses its resolved audio", 2, server.requestCount)
    }

    @Test
    fun allowSabrFalseSkipsSabrAndFallsThroughToExtractorFallback() = runBlocking {
        repeat(profiles.size) {
            server.enqueue(json("""{"playabilityStatus":{"status":"UNPLAYABLE","reason":"Playback failed"}}""").build())
        }
        val minter = object : PoTokenMinter {
            override suspend fun mint(identifier: String): String = "pot"
            override fun invalidate() {}
            override fun warmUp() {}
        }
        val fallbackMedia = vibe.tube.youtube.player.ResolvedMedia(
            videoId = "short1",
            title = "Short",
            author = "Creator",
            durationSeconds = 30,
            isLive = false,
            hlsUrl = null,
            muxed = listOf(vibe.tube.youtube.player.StreamFormat(18, "https://rr1.googlevideo.com/short.mp4", "video/mp4", "avc1", 500_000, 640, 360, 30, "360p", null, null, false, null)),
            videoOnly = emptyList(),
            audioOnly = emptyList(),
            captions = emptyList(),
            expiresAtMillis = null,
            clientName = StreamResolver.FALLBACK_CLIENT,
            userAgent = "ua",
            skippedCipherFormats = 0,
        )
        val noSabrResolver = StreamResolver(
            client = client,
            clock = { 1_700_000_000_000L },
            profiles = profiles,
            profileTimeoutMs = 500,
            poTokens = minter,
            fallback = { _, _ -> fallbackMedia },
        )
        val result = noSabrResolver.resolve("short1", locale, null, allowSabr = false)
        assertTrue("expected Playable fallback, got $result", result is ResolveResult.Playable)
        assertEquals(StreamResolver.FALLBACK_CLIENT, (result as ResolveResult.Playable).media.clientName)
    }
}
