@file:OptIn(UnstableApi::class)

package vibe.tube.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.AdaptationSet
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.Period
import androidx.media3.exoplayer.dash.manifest.Representation
import vibe.tube.youtube.player.ResolvedMedia
import vibe.tube.youtube.player.StreamFormat

/**
 * Generates an in-memory single-segment [DashManifest] (`GEN_MPD`) from InnerTube adaptive stream
 * `initRange` and `indexRange` metadata so ExoPlayer can parse `sidx` boxes and fetch GOP-aligned chunks.
 */
object DashManifestBuilder {
    private const val MIN_BUFFER_TIME_MS = 1_500L

    fun build(
        videoId: String,
        media: ResolvedMedia,
        video: StreamFormat,
        audio: StreamFormat,
    ): DashManifest? {
        if (!hasValidRanges(video) || !hasValidRanges(audio)) return null
        val durationMs = media.durationSeconds?.takeIf { it > 0 }?.times(1_000L) ?: C.TIME_UNSET
        val videoRep = representation(videoId, video, isVideo = true)
        val audioRep = representation(videoId, audio, isVideo = false)
        val sets = listOf(
            AdaptationSet(0L, C.TRACK_TYPE_VIDEO, listOf(videoRep), emptyList(), emptyList(), emptyList()),
            AdaptationSet(1L, C.TRACK_TYPE_AUDIO, listOf(audioRep), emptyList(), emptyList(), emptyList()),
        )
        val period = Period(null, 0L, sets)
        return DashManifest(
            C.TIME_UNSET,
            durationMs,
            MIN_BUFFER_TIME_MS,
            false,
            C.TIME_UNSET,
            C.TIME_UNSET,
            C.TIME_UNSET,
            C.TIME_UNSET,
            null,
            null,
            null,
            listOf(period),
            emptyList(),
        )
    }

    internal fun hasValidRanges(stream: StreamFormat): Boolean {
        val initS = stream.initStart ?: return false
        val initE = stream.initEnd ?: return false
        val idxS = stream.indexStart ?: return false
        val idxE = stream.indexEnd ?: return false
        return initS >= 0L && initE >= initS && idxS >= 0L && idxE >= idxS
    }

    private fun representation(
        videoId: String,
        stream: StreamFormat,
        isVideo: Boolean,
    ): Representation.SingleSegmentRepresentation {
        val containerMime = stream.mimeType.substringBefore(';').trim().lowercase()
        val codecs = stream.codecs?.takeIf { it.isNotBlank() }
        val sampleMime = resolveSampleMime(containerMime, codecs, isVideo)
        val formatBuilder = Format.Builder()
            .setId(stream.itag.toString())
            .setContainerMimeType(containerMime)
            .setSampleMimeType(sampleMime)
            .setCodecs(codecs)
            .setAverageBitrate(stream.bitrate.takeIf { it > 0 } ?: Format.NO_VALUE)
        if (isVideo) {
            stream.width?.takeIf { it > 0 }?.let(formatBuilder::setWidth)
            stream.height?.takeIf { it > 0 }?.let(formatBuilder::setHeight)
            stream.fps?.takeIf { it > 0 }?.toFloat()?.let(formatBuilder::setFrameRate)
        } else {
            if (stream.isDefaultAudio) formatBuilder.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            stream.audioChannels?.takeIf { it > 0 }?.let(formatBuilder::setChannelCount)
            stream.audioSampleRate?.takeIf { it > 0 }?.let(formatBuilder::setSampleRate)
            stream.audioTrackId?.takeIf { it.isNotBlank() }?.let(formatBuilder::setLanguage)
        }
        return Representation.SingleSegmentRepresentation.newInstance(
            1L,
            formatBuilder.build(),
            stream.url,
            stream.initStart!!,
            stream.initEnd!!,
            stream.indexStart!!,
            stream.indexEnd!!,
            emptyList(),
            PlayerCache.keyFor(videoId, stream.url),
            stream.contentLength ?: C.LENGTH_UNSET.toLong(),
        )
    }

    private fun resolveSampleMime(containerMime: String, codecs: String?, isVideo: Boolean): String {
        val inferred = if (codecs != null) {
            if (isVideo) MimeTypes.getVideoMediaMimeType(codecs) else MimeTypes.getAudioMediaMimeType(codecs)
        } else {
            null
        }
        if (!inferred.isNullOrBlank()) return inferred
        val lower = codecs?.lowercase().orEmpty()
        return when {
            lower.startsWith("avc") || lower.startsWith("h264") -> MimeTypes.VIDEO_H264
            lower.startsWith("vp9") || lower.startsWith("vp09") -> MimeTypes.VIDEO_VP9
            lower.startsWith("av01") -> MimeTypes.VIDEO_AV1
            lower.startsWith("mp4a") -> MimeTypes.AUDIO_AAC
            lower.startsWith("opus") -> MimeTypes.AUDIO_OPUS
            else -> containerMime
        }
    }
}
