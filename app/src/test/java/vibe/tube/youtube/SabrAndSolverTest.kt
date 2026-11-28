package vibe.tube.youtube

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vibe.tube.player.sabr.core.SabrEvent
import vibe.tube.player.sabr.core.SabrSessionState
import vibe.tube.player.sabr.core.SabrStreamController
import vibe.tube.player.sabr.integration.SabrFormat
import vibe.tube.player.sabr.integration.SabrOffer
import vibe.tube.player.sabr.network.SabrDataSource
import vibe.tube.player.shouldAcceptDirectSabrFallback
import vibe.tube.youtube.player.MediaPlanner
import vibe.tube.youtube.player.PlanKind
import vibe.tube.youtube.player.PrerollWait
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.SignatureCipher
import vibe.tube.youtube.player.StreamFormat

class SignatureCipherTest {
    @Test
    fun parsesTheUrlSignatureAndParameter() {
        val cipher = SignatureCipher.parse("s=abc%3D&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fid%3D1")!!
        assertEquals("abc=", cipher.signature)
        assertEquals("sig", cipher.parameter)
        assertEquals("https://rr1.googlevideo.com/videoplayback?id=1&sig=solved", cipher.signedUrl("solved"))
    }

    @Test
    fun theParameterDefaultsToSignature() {
        assertEquals("signature", SignatureCipher.parse("s=x&url=https%3A%2F%2Fa%2Fb")!!.parameter)
    }

    @Test
    fun aCipherMissingItsSignatureOrUrlIsRejected() {
        assertNull(SignatureCipher.parse("url=https%3A%2F%2Fa%2Fb"))
        assertNull(SignatureCipher.parse("s=x"))
        assertNull(SignatureCipher.parse(null))
    }
}

class PrerollWaitTest {
    private fun placement(kind: String, skipMs: String?): JsonObject = buildJsonObject {
        put("adPlacementRenderer", buildJsonObject {
            put("config", buildJsonObject { put("adPlacementConfig", buildJsonObject { put("kind", kind) }) })
            put("renderer", buildJsonObject {
                put("instreamVideoAdRenderer", buildJsonObject { if (skipMs != null) put("skipOffsetMilliseconds", skipMs) })
            })
        })
    }

    @Test
    fun noAdsMeansNoWait() {
        assertEquals(0L, PrerollWait.of(null))
        assertEquals(0L, PrerollWait.of(JsonArray(emptyList())))
    }

    @Test
    fun aStartAdWaitsMostOfItsSkipOffset() {
        val ads = buildJsonArray { add(placement("AD_PLACEMENT_KIND_START", "5000")) }
        assertEquals(4000L, PrerollWait.of(ads))
    }

    @Test
    fun theWaitIsBounded() {
        val ads = buildJsonArray { add(placement("AD_PLACEMENT_KIND_START", "60000")) }
        assertEquals(PrerollWait.MAX_WAIT_MS, PrerollWait.of(ads))
    }

    @Test
    fun midRollsAreIgnored() {
        val ads = buildJsonArray { add(placement("AD_PLACEMENT_KIND_MILLISECONDS", "5000")) }
        assertEquals(0L, PrerollWait.of(ads))
    }
}

class SabrPlanningTest {
    private fun sabrFormat(itag: Int, height: Int, mime: String, bitrate: Int = 1_000_000, audio: Boolean = false) = SabrFormat(
        itag = itag, lastModified = 1L, xtags = "", mimeType = mime, bitrate = bitrate, height = height,
        audioTrackId = null, isAutoDubbed = false, isAudio = audio,
    )

    private val offer = SabrOffer(
        streamingUrl = "https://rr1.googlevideo.com/videoplayback?sabr=1", ustreamerConfig = byteArrayOf(1), poToken = "pot",
        visitorId = "visitor", cpn = "cpn", clientNameId = 2, clientVersion = "1", clientUserAgent = "ua", durationMs = 60_000,
        formats = listOf(
            sabrFormat(137, 1080, "video/mp4; codecs=\"avc1.640028\""),
            sabrFormat(136, 720, "video/mp4; codecs=\"avc1.4d401f\""),
            sabrFormat(135, 480, "video/mp4; codecs=\"avc1.4d401e\""),
            sabrFormat(140, 0, "audio/mp4; codecs=\"mp4a.40.2\"", audio = true),
            sabrFormat(251, 0, "audio/webm; codecs=\"opus\"", audio = true),
        ),
    )

    private fun directMedia(height: Int?, sabr: SabrOffer?): ResolvedMedia {
        val muxed = height?.let {
            listOf(StreamFormat(18, "https://rr1.googlevideo.com/videoplayback?id=1", "video/mp4", "avc1", 500_000, 640, it, 30, "${it}p", null, null, false, null))
        }.orEmpty()
        return ResolvedMedia(
            videoId = "v", title = "t", author = "a", durationSeconds = 60, isLive = false, hlsUrl = null, muxed = muxed,
            videoOnly = emptyList(), audioOnly = emptyList(), captions = emptyList(), expiresAtMillis = null,
            clientName = "VISIONOS", userAgent = "ua", skippedCipherFormats = 0, sabr = sabr,
        )
    }

    @Test
    fun theOfferPicksTheHeightUnderTheCap() {
        assertEquals(720, offer.select(720)!!.videoHeight)
        assertEquals(1080, offer.select(null)!!.videoHeight)
        assertEquals(480, offer.select(500)!!.videoHeight)
    }

    @Test
    fun anH264VideoGetsMp4Audio() {
        assertTrue(offer.select(1080)!!.audioMimeType.contains("mp4"))
    }

    @Test
    fun sabrWinsOnlyWhenItReachesHigherThanTheDirectLadder() {
        val plan = MediaPlanner.plan(directMedia(360, offer), maxHeight = null, allowSabr = true)
        assertEquals(PlanKind.Sabr, plan!!.kind)
        assertEquals(1080, plan.height)
        assertNotNull(plan.sabr)
    }

    @Test
    fun aDirectStreamAtTheCapIsNeverReplacedBySabr() {
        val plan = MediaPlanner.plan(directMedia(720, offer), maxHeight = 720, allowSabr = true)
        assertEquals(PlanKind.Muxed, plan!!.kind)
    }

    @Test
    fun sabrIsTheOnlyPlanWhenNothingDirectExists() {
        val plan = MediaPlanner.plan(directMedia(null, offer), maxHeight = 720, allowSabr = true)
        assertEquals(PlanKind.Sabr, plan!!.kind)
        assertEquals(720, plan.height)
    }

    @Test
    fun sabrIsOffUnlessAsked() {
        val plan = MediaPlanner.plan(directMedia(360, offer), maxHeight = null)
        assertEquals(PlanKind.Muxed, plan!!.kind)
    }

    @Test
    fun theQualityMenuListsSabrHeights() {
        assertEquals(listOf(1080, 720, 480, 360), MediaPlanner.availableHeights(directMedia(360, offer)))
    }

    @Test
    fun initialSabrRequestLeavesSelectedFormatIdsEmptyUntilInitialized() {
        val state = vibe.tube.player.sabr.core.SabrSessionState().apply {
            selectedVideoItag = 248
            selectedVideoLmt = 100L
            selectedAudioItag = 251
            selectedAudioLmt = 200L
        }
        fun fieldNumbers(bytes: ByteArray): List<Int> {
            val out = mutableListOf<Int>()
            vibe.tube.player.sabr.proto.ProtobufReader(bytes).forEachField { out += it.fieldNumber }
            return out
        }
        val initialFields = fieldNumbers(vibe.tube.player.sabr.core.SabrRequestBuilder.buildInitialRequest(state))
        assertTrue("initial SABR request must omit selectedFormatIds (field 2)", 2 !in initialFields)
        assertTrue("initial SABR request must include preferredAudioFormatIds (16)", 16 in initialFields)
        assertTrue("initial SABR request must include preferredVideoFormatIds (17)", 17 in initialFields)

        state.initializedFormats += 248
        state.initializedFormats += 251
        val followUpFields = fieldNumbers(vibe.tube.player.sabr.core.SabrRequestBuilder.buildFollowUpRequest(state))
        assertEquals(2, followUpFields.count { it == 2 })
    }

    @Test
    fun directSabrFallbackRejectsLowResWhenAutoOrHighResRequested() {
        val muxed360 = MediaPlanner.plan(directMedia(360, null), maxHeight = null)!!
        val muxed720 = MediaPlanner.plan(directMedia(720, null), maxHeight = null)!!
        val media360 = directMedia(360, null)
        val liveMedia = media360.copy(isLive = true)
        val audioMedia = media360.copy(
            muxed = emptyList(),
            audioOnly = listOf(StreamFormat(140, "https://rr1.googlevideo.com/audio", "audio/mp4", "mp4a.40.2", 128_000, null, null, null, null, null, null, false, null)),
        )
        val audioPlan = MediaPlanner.plan(audioMedia, maxHeight = null, audioOnly = true)!!

        assertFalse(shouldAcceptDirectSabrFallback(media360, muxed360, selectedHeight = null))
        assertFalse(shouldAcceptDirectSabrFallback(media360, muxed360, selectedHeight = 1080))
        assertTrue(shouldAcceptDirectSabrFallback(directMedia(720, null), muxed720, selectedHeight = null))
        assertTrue(shouldAcceptDirectSabrFallback(media360, muxed360, selectedHeight = 360))
        assertTrue(shouldAcceptDirectSabrFallback(audioMedia, audioPlan, selectedHeight = null))
        assertTrue(shouldAcceptDirectSabrFallback(liveMedia, muxed360, selectedHeight = null))
    }

    @Test
    fun medialessAttestationPendingRefreshesPoTokenAndFailsFastAfterSecondStrike() = runBlocking {
        // UMP part 58 (STREAM_PROTECTION_STATUS), length 2, payload [0x08, 0x02] (status=ATTESTATION_PENDING)
        val pendingFrame = byteArrayOf(58, 2, 0x08, 0x02)
        val server = MockWebServer().apply { start() }
        try {
            repeat(2) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/vnd.yt-ump")
                        .body(okio.Buffer().write(pendingFrame))
                        .build(),
                )
            }
            val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
            val state = SabrSessionState().apply {
                streamingUrl = server.url("/videoplayback?sabr=1").toString()
                videoId = "vid"
                durationMs = 120_000L
                selectedAudioItag = 140
                selectedVideoItag = 137
                cpn = "cpn"
            }
            val controller = SabrStreamController(SabrDataSource("ua", http), state)
            val events = mutableListOf<SabrEvent>()
            val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                controller.events.toList(events)
            }
            controller.startSession()
            assertTrue(events.any { it is SabrEvent.AttestationNeeded && it.required })
            assertTrue(events.none { it is SabrEvent.Error })

            controller.requestNextSegments()
            val fatal = events.filterIsInstance<SabrEvent.Error>().lastOrNull()
            assertNotNull(fatal)
            assertFalse(fatal!!.recoverable)
            assertEquals(-3, fatal.code)
            collector.cancel()
        } finally {
            server.close()
        }
    }
}
