@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package vibe.tube.player

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.source.CompositeSequenceableLoader
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SequenceableLoader
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vibe.tube.player.sabr.core.SabrRequestBuilder
import vibe.tube.player.sabr.core.SabrSessionState
import vibe.tube.player.sabr.integration.SabrCompositeSequenceableLoaderFactory
import vibe.tube.player.sabr.integration.SabrFormat
import vibe.tube.player.sabr.integration.SabrOffer
import vibe.tube.player.sabr.integration.SabrSegmentBuffer
import vibe.tube.player.sabr.network.SabrDataSource
import vibe.tube.player.sabr.proto.ProtobufReader
import vibe.tube.support.video
import vibe.tube.ui.components.bouncyClickable
import vibe.tube.youtube.model.VideoAvailability
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.player.MediaPlanner
import vibe.tube.youtube.player.PlanKind
import vibe.tube.youtube.player.ResolvedMedia
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PureTuberReviewRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLoader(
        private val nextPosUs: Long,
        var conditionOpen: Boolean,
    ) : SequenceableLoader {
        var continueCalls = 0
        override fun getBufferedPositionUs(): Long = nextPosUs
        override fun getNextLoadPositionUs(): Long = nextPosUs
        override fun isLoading(): Boolean = conditionOpen
        override fun reevaluateBuffer(positionUs: Long) {}
        override fun continueLoading(loadingInfo: LoadingInfo): Boolean {
            continueCalls++
            if (!conditionOpen) {
                conditionOpen = true
                return true
            }
            return false
        }
    }

    @Test
    fun sabrCompositeLoaderWakesAheadVideoLoaderWhenAudioLagsBehind() {
        val loadingInfo = LoadingInfo.Builder().setPlaybackPositionUs(0L).build()

        // Default Media3 CompositeSequenceableLoader skips video (5.833s) when audio is at 5.0s,
        // leaving video's loadCondition permanently closed (the exact 1 MB SABR freeze deadlock).
        val defaultVideo = FakeLoader(nextPosUs = 5_833_000L, conditionOpen = false)
        val defaultAudio = FakeLoader(nextPosUs = 5_000_000L, conditionOpen = true)
        val defaultComposite = CompositeSequenceableLoader(
            listOf(defaultVideo, defaultAudio),
            listOf(listOf(C.TRACK_TYPE_VIDEO), listOf(C.TRACK_TYPE_AUDIO)),
        )
        assertFalse(defaultComposite.continueLoading(loadingInfo))
        assertFalse("default Media3 loader reproduces the video deadlock", defaultVideo.conditionOpen)

        // SabrCompositeSequenceableLoaderFactory wakes every active child loader cleanly.
        val fixedVideo = FakeLoader(nextPosUs = 5_833_000L, conditionOpen = false)
        val fixedAudio = FakeLoader(nextPosUs = 5_000_000L, conditionOpen = true)
        val fixedComposite = SabrCompositeSequenceableLoaderFactory.create(
            listOf(fixedVideo, fixedAudio),
            listOf(listOf(C.TRACK_TYPE_VIDEO), listOf(C.TRACK_TYPE_AUDIO)),
        )
        assertTrue(fixedComposite.continueLoading(loadingInfo))
        assertTrue("video loadCondition must reopen even while ahead of audio", fixedVideo.conditionOpen)
        assertEquals("terminates after one progress pass + one steady pass", 2, fixedVideo.continueCalls)
    }

    @Test
    fun sabrSegmentBufferReturnsPartialBytesImmediatelyAndWakesBlockedReaderOnClose() {
        val buffer = SabrSegmentBuffer()
        val payload = ByteArray(300) { (it and 0xFF).toByte() }
        buffer.appendSegment(payload)

        val out = ByteArray(8192)
        val t0 = System.nanoTime()
        val read = buffer.read(out, 0, out.size)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertEquals(300, read)
        assertArrayEquals(payload, out.copyOf(300))
        assertTrue("partial read must return immediately without busy-waiting (${elapsedMs}ms)", elapsedMs < 100L)

        // Reader blocked on empty queue must wake immediately when close() is invoked.
        val readResult = AtomicInteger(Int.MIN_VALUE)
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val reader = Thread {
            started.countDown()
            readResult.set(buffer.read(out, 0, out.size))
            finished.countDown()
        }.apply { start() }

        assertTrue(started.await(1, TimeUnit.SECONDS))
        Thread.sleep(20)
        val closeStart = System.nanoTime()
        buffer.close()
        assertTrue("close() must unblock reader immediately", finished.await(150, TimeUnit.MILLISECONDS))
        val wakeMs = (System.nanoTime() - closeStart) / 1_000_000L
        assertEquals(-1, readResult.get())
        assertTrue("expected instant wake on close(), got ${wakeMs}ms", wakeMs < 120L)
        reader.join(500)
    }

    @Test
    fun audioOnlySabrPlanOmitsVideoInRequestsAndBuildsSingleAudioSource() {
        val offer = SabrOffer(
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
                SabrFormat(251, 2L, "", "audio/webm; codecs=\"opus\"", 128_000, 0, "en.4", false, true),
                SabrFormat(251, 3L, "lang=vi", "audio/webm; codecs=\"opus\"", 128_000, 0, "vi.4", false, true),
            ),
        )
        val media = ResolvedMedia(
            videoId = "kids_audio",
            title = "Kids Song",
            author = "Kids",
            durationSeconds = 120,
            isLive = false,
            hlsUrl = null,
            muxed = emptyList(),
            videoOnly = emptyList(),
            audioOnly = emptyList(),
            captions = emptyList(),
            expiresAtMillis = null,
            clientName = "MWEB",
            userAgent = "ua",
            skippedCipherFormats = 0,
            sabr = offer,
        )

        // Multi-language SABR audio tracks are surfaced when direct audioOnly is empty.
        assertEquals(listOf("en.4", "vi.4"), MediaPlanner.audioTracks(media).map { it.id })

        val session = MediaPlanner.planForSession(
            media = media,
            audioOnly = true,
            maxHeight = 1080,
            preferredAudioTrack = "vi.4",
            allowSabr = true,
        )
        assertFalse(session.audioOnlyMissing)
        val plan = session.plan!!
        assertEquals(PlanKind.Sabr, plan.kind)
        val info = plan.sabr!!
        assertTrue(info.audioOnly)
        assertEquals(0, info.videoItag)
        assertEquals(251, info.audioItag)
        assertEquals("vi.4", info.audioTrackId)

        // SabrRequestBuilder must NOT request video format IDs in audio-only mode (enabledTrackTypes=1).
        val state = SabrSessionState().apply {
            enabledTrackTypes = 1
            selectedAudioItag = 251
            selectedAudioLmt = 3L
            selectedVideoItag = 248
            selectedVideoLmt = 1L
            initializedFormats += 251
            initializedFormats += 248
        }
        val fields = mutableListOf<Int>()
        ProtobufReader(SabrRequestBuilder.buildFollowUpRequest(state)).forEachField { fields += it.fieldNumber }
        assertTrue("must include preferredAudioFormatIds (16)", 16 in fields)
        assertFalse("audio-only SABR must omit preferredVideoFormatIds (17)", 17 in fields)
        assertEquals("audio-only SABR must only select audio format in field 2", 1, fields.count { it == 2 })

        // MediaSourceBuilder must produce a single ProgressiveMediaSource (not MergingMediaSource).
        val builder = MediaSourceBuilder(OkHttpClient())
        try {
            val source = builder.build(plan, media, video("kids_audio"))
            assertTrue("audio-only SABR must be a standalone ProgressiveMediaSource", source is ProgressiveMediaSource)
        } finally {
            builder.releaseSabr()
        }
    }

    @Test
    fun streamPreloaderCancelTouchDownCancelsInFlightAndClearsCooldown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        val completed = mutableListOf<String>()

        val preloader = StreamPreloader(
            scope = this,
            resolveVideo = { v ->
                attempts++
                if (attempts == 1) gate.await()
                completed += v.id
                ResolvedMedia(
                    videoId = v.id, title = v.title, author = null, durationSeconds = 60, isLive = false,
                    hlsUrl = null, muxed = emptyList(), videoOnly = emptyList(), audioOnly = emptyList(),
                    captions = emptyList(), expiresAtMillis = null, clientName = "MWEB", userAgent = "ua",
                    skippedCipherFormats = 0,
                )
            },
            warmMedia = {},
            canRunIdle = { true },
            isCurrentVideo = { false },
            dispatcher = dispatcher,
        )

        val item = VideoItem(
            id = "scroll_vid", title = "V", channelName = "C", channelId = "UC1", channelAvatar = null,
            thumbnails = emptyList(), durationText = "1:00", durationSeconds = 60, viewCountText = null,
            publishedText = null, isLive = false, isShort = false, availability = VideoAvailability.Available,
        )

        preloader.onTouchDown(item)
        testScheduler.runCurrent()
        assertEquals(1, attempts)

        // User drags to scroll -> cancelTouchDown aborts in-flight resolve and clears cooldown.
        preloader.cancelTouchDown(item.id)
        advanceUntilIdle()
        assertTrue(completed.isEmpty())

        // Later genuine tap on the same card must still preload immediately.
        preloader.onTouchDown(item)
        advanceUntilIdle()
        assertEquals(2, attempts)
        assertEquals(listOf("scroll_vid"), completed)
    }

    @Test
    fun sabrDataSourceOkHttpTransportStreamsResponseWhenCronetUnavailable() {
        val server = MockWebServer().apply { start() }
        try {
            val bodyBytes = byteArrayOf(58, 2, 0x08, 0x01)
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/vnd.yt-ump")
                    .body(Buffer().write(bodyBytes))
                    .build(),
            )
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
            val ds = SabrDataSource(userAgent = "ua", sharedClient = http, cronetEngineProvider = { null })
            val received = ds.open(server.url("/videoplayback?sabr=1").toString(), byteArrayOf(1, 2, 3)).use {
                it.readBytes()
            }
            assertArrayEquals(bodyBytes, received)
            ds.close()
        } finally {
            server.close()
        }
    }

    @Test
    fun queueAwarePlayerOffsetsPositionAndRoutesSeekToQueueHandler() {
        val engine = PlayerEngine(ApplicationProvider.getApplicationContext<Context>())
        var capturedSeek: Long? = null
        engine.queueHandler = object : QueueHandler {
            override fun hasNext() = false
            override fun hasPrevious() = false
            override fun next() {}
            override fun previous() {}
            override fun sessionPositionOffsetMs(): Long = 185_000L
            override fun sessionDurationMs(): Long = 300_000L
            override fun sessionCanSeek(): Boolean = true
            override fun sessionSeekTo(positionMs: Long): Boolean {
                capturedSeek = positionMs
                return true
            }
        }
        try {
            val sp = engine.sessionPlayer
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(sp.isCommandAvailable(androidx.media3.common.Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            assertEquals(185_000L, sp.currentPosition)
            assertEquals(185_000L, sp.bufferedPosition)
            sp.seekTo(210_000L)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(210_000L, capturedSeek)
        } finally {
            engine.release()
        }
    }

    @Test
    fun bouncyClickableInLazyColumnFiresPressDownImmediatelyOnActionDownAndCancelsOnScroll() {
        var pressDowns = 0
        var pressCancels = 0
        var clicks = 0

        composeRule.setContent {
            MaterialTheme {
                LazyColumn(Modifier.height(400.dp)) {
                    items(10) { idx ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("card_$idx")
                                .bouncyClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onPressDown = { if (idx == 0) pressDowns++ },
                                    onPressCancel = { if (idx == 0) pressCancels++ },
                                    onClick = { if (idx == 0) clicks++ },
                                ),
                        )
                    }
                }
            }
        }

        // Case 1: inside a scrollable LazyColumn, ACTION_DOWN triggers onPressDown at 0ms
        // (NOT delayed by Compose's 100ms TapIndicationDelay!).
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("card_0").performTouchInput { down(center) }
        assertEquals("ACTION_DOWN must trigger preload immediately at 0ms", 1, pressDowns)
        assertEquals(0, pressCancels)
        composeRule.onNodeWithTag("card_0").performTouchInput { up() }
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals(0, pressCancels)
        assertEquals(1, clicks)

        // Case 2: dragging past touchSlop (scroll gesture) fires onPressCancel and does NOT click.
        composeRule.onNodeWithTag("card_0").performTouchInput {
            down(center)
            moveBy(Offset(0f, -120f))
            up()
        }
        composeRule.mainClock.advanceTimeBy(50)
        assertEquals(2, pressDowns)
        assertEquals("scroll drag must trigger onPressCancel", 1, pressCancels)
        assertEquals("scroll drag must not fire click", 1, clicks)
    }

    @Test
    fun sabrControllerSignalsEndOfTrackWhenBufferedToEndWithEmptyFollowUp() = runBlocking {
        val okStatusOnly = byteArrayOf(58, 2, 0x08, 0x01)
        val server = MockWebServer().apply { start() }
        try {
            repeat(2) {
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
                videoId = "kids_eof"
                durationMs = 100_000L
                playheadPositionMs = 92_000L
                selectedAudioItag = 251
                selectedVideoItag = 248
                cpn = "cpn"
                addBufferedRange(true, vibe.tube.player.sabr.proto.FormatBufferedRange(vibe.tube.player.sabr.proto.FormatId(251, 1L), 80_000L, 20_100L, 9, 11))
                addBufferedRange(false, vibe.tube.player.sabr.proto.FormatBufferedRange(vibe.tube.player.sabr.proto.FormatId(248, 1L), 83_951L, 16_416L, 17, 19))
            }
            val controller = vibe.tube.player.sabr.core.SabrStreamController(
                SabrDataSource("ua", http, cronetEngineProvider = { null }),
                state,
            )
            val events = mutableListOf<vibe.tube.player.sabr.core.SabrEvent>()
            val collector = launch(Dispatchers.Unconfined) {
                controller.events.collect { events += it }
            }
            controller.requestNextSegments()
            controller.requestNextSegments()
            assertEquals(
                "EndOfTrack must be emitted exactly once when buffered to end and server stops sending media",
                1,
                events.count { it is vibe.tube.player.sabr.core.SabrEvent.EndOfTrack },
            )
            collector.cancel()
        } finally {
            server.close()
        }
    }

    @Test
    fun sabrTimestampOffsetFactoryReportsUnsetDurationForRebasedPipesSoEosEndsImmediately() {
        var capturedSeekMap: androidx.media3.extractor.SeekMap? = null
        val stubExtractor = object : androidx.media3.extractor.Extractor {
            override fun sniff(input: androidx.media3.extractor.ExtractorInput): Boolean = true
            override fun init(output: androidx.media3.extractor.ExtractorOutput) {
                output.seekMap(androidx.media3.extractor.SeekMap.Unseekable(100_400_000L))
            }
            override fun read(input: androidx.media3.extractor.ExtractorInput, seekPosition: androidx.media3.extractor.PositionHolder): Int =
                androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT
            override fun seek(position: Long, timeUs: Long) {}
            override fun release() {}
        }
        val factory = vibe.tube.player.sabr.integration.SabrTimestampOffsetExtractorsFactory(
            baseOffsetUsProvider = { 83_951_000L },
            dropNegativeSamples = false,
            delegate = androidx.media3.extractor.ExtractorsFactory { arrayOf(stubExtractor) },
        )
        factory.createExtractors().single().init(
            object : androidx.media3.extractor.ExtractorOutput {
                override fun track(id: Int, type: Int): androidx.media3.extractor.TrackOutput = throw UnsupportedOperationException()
                override fun endTracks() {}
                override fun seekMap(seekMap: androidx.media3.extractor.SeekMap) { capturedSeekMap = seekMap }
            },
        )
        assertNotNull(capturedSeekMap)
        assertEquals(C.TIME_UNSET, capturedSeekMap!!.durationUs)
        assertFalse(capturedSeekMap!!.isSeekable)
    }
}
