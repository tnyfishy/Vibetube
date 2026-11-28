package vibe.tube.youtube

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vibe.tube.data.settings.AudioQuality
import vibe.tube.player.MediaSourceBuilder
import vibe.tube.support.video
import vibe.tube.youtube.player.MediaPlanner
import vibe.tube.youtube.player.PlanKind
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.StreamFormat

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioOnlyPlanTest {
    private fun audio(itag: Int, codecs: String, bitrate: Int, tier: String = "AUDIO_QUALITY_MEDIUM", track: String? = null, mime: String = if (codecs == "opus") "audio/webm" else "audio/mp4") =
        StreamFormat(itag, "https://a/$itag", mime, codecs, bitrate, null, null, null, null, track, track, track == null || track == "vi", null, tier, 48_000, 2)
    private fun videoStream(itag: Int, height: Int) = StreamFormat(itag, "https://v/$itag", "video/mp4", "avc1.4d401f", 1_000_000, height * 16 / 9, height, 30, "${height}p", null, null, false, null)
    private fun muxed() = StreamFormat(18, "https://m/18", "video/mp4", "avc1.42001E, mp4a.40.2", 500_000, 640, 360, 30, "360p", null, null, false, null)
    private fun media(audios: List<StreamFormat>, videos: List<StreamFormat> = listOf(videoStream(137, 1080)), muxed: List<StreamFormat> = listOf(muxed()),
        live: Boolean = false, hls: String? = null) =
        ResolvedMedia("dQw4w9WgXcQ", "t", "a", 200, live, hls, muxed, videos, audios, emptyList(), expiresAtMillis = null, clientName = "ANDROID_VR",
            userAgent = "ua", skippedCipherFormats = 0)

    @Test fun audioOnlyTakesOneAudioStreamAndNothingVisual() {
        val plan = MediaPlanner.audioOnlyPlan(media(listOf(audio(140, "mp4a.40.2", 130_000), audio(251, "opus", 160_000))))!!
        assertEquals(PlanKind.AudioOnly, plan.kind)
        assertNull(plan.video); assertNull(plan.muxed); assertNull(plan.hlsUrl); assertNull(plan.dashUrl); assertNull(plan.sabr)
        assertEquals(251, plan.audio!!.itag)
    }

    @Test fun withoutAnAudioStreamMusicNeverFallsBackToVideo() {
        val noAudio = media(emptyList())
        assertNull(MediaPlanner.audioOnlyPlan(noAudio))
        val session = MediaPlanner.planForSession(noAudio, audioOnly = true, maxHeight = 720, preferredAudioTrack = null)
        assertNull(session.plan)
        assertTrue("the caller must report missing audio", session.audioOnlyMissing)
        val liveSession = MediaPlanner.planForSession(media(emptyList(), live = true, hls = "https://h"), audioOnly = true, maxHeight = null, preferredAudioTrack = null)
        assertNull(liveSession.plan)
        assertTrue(liveSession.audioOnlyMissing)
        // Live streams only come as manifests, which carry video.
        assertNull(MediaPlanner.audioOnlyPlan(media(listOf(audio(140, "mp4a.40.2", 130_000)), live = true, hls = "https://h")))
    }

    @Test fun aVideoSessionIsPlannedAsBeforeAndNeverFlagged() {
        val session = MediaPlanner.planForSession(media(listOf(audio(140, "mp4a.40.2", 130_000))), audioOnly = false, maxHeight = 1080, preferredAudioTrack = null)
        assertEquals(PlanKind.Adaptive, session.plan!!.kind)
        assertFalse(session.audioOnlyMissing)
    }

    @Test fun highestStaysInTheChosenLanguageAndComparesBitrateOnlyWithinACodec() {
        val dub = audio(1, "mp4a.40.2", 320_000, "AUDIO_QUALITY_HIGH", track = "en")
        val original = audio(2, "mp4a.40.2", 128_000, "AUDIO_QUALITY_MEDIUM", track = "vi")
        val originalOpus = audio(3, "opus", 120_000, "AUDIO_QUALITY_MEDIUM", track = "vi")
        // A higher bitrate in another language is never taken.
        assertEquals(3, MediaPlanner.pickAudio(listOf(dub, original, originalOpus), "vi", AudioQuality.Highest)!!.itag)
        // At the same tier Opus outranks AAC even with fewer bits; between two AACs the higher bitrate wins.
        assertEquals(3, MediaPlanner.pickAudio(listOf(original, originalOpus), "vi")!!.itag)
        assertEquals(2, MediaPlanner.pickAudio(listOf(original, original.copy(itag = 4, bitrate = 48_000)), "vi")!!.itag)
    }

    @Test fun losslessIsOnlyALosslessCodecAndMusicNeverPlaysIt() {
        val aac = audio(1, "mp4a.40.2", 256_000, "AUDIO_QUALITY_HIGH")
        val flac = audio(2, "flac", 900_000, "AUDIO_QUALITY_HIGH", mime = "audio/mp4")
        assertFalse(aac.isLossless)
        assertFalse(audio(3, "opus", 510_000).isLossless)
        assertTrue(flac.isLossless)
        val m = media(listOf(aac, flac))
        // Music asks for the best lossy stream: a lossless one on offer is passed over, never taken.
        assertEquals(1, MediaPlanner.planForSession(m, audioOnly = true, maxHeight = null, preferredAudioTrack = null, allowLossless = false).plan!!.audio!!.itag)
        assertEquals(2, MediaPlanner.audioOnlyPlan(m)!!.audio!!.itag)
    }

    @Test fun musicTakesTheHighestStreamWhateverTheLowSettingWouldPick() {
        val m = media(listOf(audio(1, "mp4a.40.2", 48_000, "AUDIO_QUALITY_LOW"), audio(2, "mp4a.40.2", 130_000), audio(3, "opus", 160_000)))
        assertEquals(3, MediaPlanner.planForSession(m, audioOnly = true, maxHeight = null, preferredAudioTrack = null, audioQuality = AudioQuality.Highest).plan!!.audio!!.itag)
    }

    @Test fun theAudioOnlySourceFetchesOnlyTheAudioUrl() {
        val m = media(listOf(audio(251, "opus", 160_000)))
        val plan = MediaPlanner.audioOnlyPlan(m)!!
        val source = MediaSourceBuilder(okhttp3.OkHttpClient()).build(plan, m, video("dQw4w9WgXcQ"))
        assertTrue(source is androidx.media3.exoplayer.source.ProgressiveMediaSource)
        assertEquals("https://a/251", source.mediaItem.localConfiguration!!.uri.toString())
    }
}
