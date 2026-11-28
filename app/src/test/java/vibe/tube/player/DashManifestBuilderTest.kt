@file:OptIn(UnstableApi::class)

package vibe.tube.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.Representation
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vibe.tube.support.video
import vibe.tube.youtube.player.MediaPlan
import vibe.tube.youtube.player.PlanKind
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.StreamFormat
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashManifestBuilderTest {

    private fun videoFmt(withRanges: Boolean) = StreamFormat(
        itag = 137,
        url = "https://rr1.googlevideo.com/videoplayback?itag=137&c=WEB",
        mimeType = "video/mp4",
        codecs = "avc1.640028",
        bitrate = 2_500_000,
        width = 1920,
        height = 1080,
        fps = 30,
        qualityLabel = "1080p",
        audioTrackId = null,
        audioTrackName = null,
        isDefaultAudio = false,
        contentLength = 50_000_000L,
        initStart = if (withRanges) 0L else null,
        initEnd = if (withRanges) 740L else null,
        indexStart = if (withRanges) 741L else null,
        indexEnd = if (withRanges) 1200L else null,
    )

    private fun audioFmt(withRanges: Boolean) = StreamFormat(
        itag = 140,
        url = "https://rr1.googlevideo.com/videoplayback?itag=140&c=WEB",
        mimeType = "audio/mp4",
        codecs = "mp4a.40.2",
        bitrate = 128_000,
        width = null,
        height = null,
        fps = null,
        qualityLabel = null,
        audioTrackId = "vi",
        audioTrackName = "Vietnamese",
        isDefaultAudio = true,
        contentLength = 4_000_000L,
        audioSampleRate = 44100,
        audioChannels = 2,
        initStart = if (withRanges) 0L else null,
        initEnd = if (withRanges) 630L else null,
        indexStart = if (withRanges) 631L else null,
        indexEnd = if (withRanges) 990L else null,
    )

    private fun media(v: StreamFormat, a: StreamFormat, prerollDeadlineMs: Long = 0L) = ResolvedMedia(
        videoId = "dQw4w9WgXcQ",
        title = "Title",
        author = "Author",
        durationSeconds = 212L,
        isLive = false,
        hlsUrl = null,
        muxed = emptyList(),
        videoOnly = listOf(v),
        audioOnly = listOf(a),
        captions = emptyList(),
        expiresAtMillis = null,
        clientName = "WEB_EMBEDDED_PLAYER",
        userAgent = "ua",
        skippedCipherFormats = 0,
        prerollDeadlineMs = prerollDeadlineMs,
    )

    @Test
    fun buildsDashManifestAndDashMediaSourceWhenInitAndIndexRangesExist() {
        val v = videoFmt(withRanges = true)
        val a = audioFmt(withRanges = true)
        val m = media(v, a)
        val manifest = DashManifestBuilder.build("dQw4w9WgXcQ", m, v, a)
        assertNotNull(manifest)
        assertEquals(212_000L, manifest!!.durationMs)
        assertEquals(1, manifest.periodCount)
        val period = manifest.getPeriod(0)
        assertEquals(2, period.adaptationSets.size)
        assertEquals(C.TRACK_TYPE_VIDEO, period.adaptationSets[0].type)
        assertEquals(C.TRACK_TYPE_AUDIO, period.adaptationSets[1].type)
        val videoRep = period.adaptationSets[0].representations.single() as Representation.SingleSegmentRepresentation
        assertEquals(740L, videoRep.initializationUri!!.length - 1L + videoRep.initializationUri!!.start)
        assertEquals(741L, videoRep.getIndexUri()!!.start)
        assertEquals(PlayerCache.keyFor("dQw4w9WgXcQ", v.url), videoRep.cacheKey)

        val plan = MediaPlan(PlanKind.Adaptive, v, a, null, null, 1080)
        val source = MediaSourceBuilder(OkHttpClient()).build(plan, m, video("dQw4w9WgXcQ"))
        assertTrue(source is DashMediaSource)
    }

    @Test
    fun fallsBackToMergingMediaSourceWhenRangesAreMissing() {
        val v = videoFmt(withRanges = false)
        val a = audioFmt(withRanges = false)
        val m = media(v, a)
        assertNull(DashManifestBuilder.build("dQw4w9WgXcQ", m, v, a))

        val plan = MediaPlan(PlanKind.Adaptive, v, a, null, null, 1080)
        val source = MediaSourceBuilder(OkHttpClient()).build(plan, m, video("dQw4w9WgXcQ"))
        assertTrue(source is MergingMediaSource)
    }

    @Test
    fun prerollPolicyRetriesHttp403DuringWindowAndReleasesAfterDeadline() {
        var now = 10_000L
        val policy = PrerollLoadErrorHandlingPolicy(prerollDeadlineMs = 15_000L, clockMs = { now })
        val spec = DataSpec.Builder().setUri("https://rr1.googlevideo.com/videoplayback?id=1").build()
        val forbidden = HttpDataSource.InvalidResponseCodeException(403, null, null, emptyMap(), spec, ByteArray(0))
        val loadEvent = LoadEventInfo(0L, spec, android.net.Uri.EMPTY, emptyMap(), 0L, 0L, 0L)
        val mediaLoad = MediaLoadData(C.DATA_TYPE_MEDIA)
        val info1 = LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, forbidden, 1)
        val info2 = LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, forbidden, 2)
        val info3 = LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, forbidden, 3)

        assertEquals(200L, policy.getRetryDelayMsFor(info1))
        assertEquals(400L, policy.getRetryDelayMsFor(info2))
        assertEquals(400L, policy.getRetryDelayMsFor(info3))
        assertEquals(PrerollLoadErrorHandlingPolicy.PREROLL_MIN_RETRY_COUNT, policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))

        // After deadline passes, policy falls back to Media3's default retry schedule and retry limit.
        now = 16_000L
        assertEquals(1_000L, policy.getRetryDelayMsFor(info2))
        assertTrue(policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA) < PrerollLoadErrorHandlingPolicy.PREROLL_MIN_RETRY_COUNT)

        // Non-HTTP errors inside the window keep default handling (1s on errorCount=2).
        now = 11_000L
        val ioInfo = LoadErrorHandlingPolicy.LoadErrorInfo(loadEvent, mediaLoad, IOException("reset"), 2)
        assertEquals(1_000L, policy.getRetryDelayMsFor(ioInfo))
    }

    @Test
    fun youtubeDataSourceSkipsRenewalDuringActivePrerollWindow() {
        var now = 1_000L
        var renewCalls = 0
        val upstream = object : DataSource {
            override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {}
            override fun open(dataSpec: DataSpec): Long {
                throw HttpDataSource.InvalidResponseCodeException(403, null, null, emptyMap(), dataSpec, ByteArray(0))
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = C.RESULT_END_OF_INPUT
            override fun getUri() = null
            override fun close() {}
        }
        val ds = YoutubeDataSource(
            upstream = upstream,
            prerollDeadlineMs = 5_000L,
            clockMs = { now },
            renew = { _, _ -> renewCalls++; "https://rr1.googlevideo.com/videoplayback?id=a&c=WEB&clen=5000" },
        )
        try {
            ds.open(DataSpec.Builder().setUri("https://rr1.googlevideo.com/videoplayback?id=a&clen=5000&c=TVHTML5").build())
            fail("expected 403 during preroll to surface to LoadErrorHandlingPolicy")
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            assertEquals(403, e.responseCode)
        }
        assertEquals("Pre-roll 403 must not trigger client renewal/demotion", 0, renewCalls)

        // Once the pre-roll window has closed, 403 triggers renewal cleanly (which here still hits fake upstream -> fails after renewCall).
        now = 6_000L
        try {
            ds.open(DataSpec.Builder().setUri("https://rr1.googlevideo.com/videoplayback?id=a&clen=5000&c=TVHTML5").build())
        } catch (_: HttpDataSource.InvalidResponseCodeException) {
        }
        assertTrue("Expected renew after pre-roll window expired", renewCalls > 0)
    }
}
