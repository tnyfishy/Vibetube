package vibe.tube.player.sabr.integration

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import java.io.IOException

/**
 * Rebases container timestamps of a non-zero-start SABR progressive pipe back to `0` so ExoPlayer's
 * unseekable [androidx.media3.exoplayer.source.ProgressiveMediaSource] renders immediately instead
 * of waiting until the playback clock catches up to the resume/seek cluster timecode.
 */
@UnstableApi
internal class SabrTimestampOffsetExtractorsFactory(
    private val baseOffsetUsProvider: () -> Long,
    private val dropNegativeSamples: Boolean,
    private val delegate: ExtractorsFactory = DefaultExtractorsFactory(),
) : ExtractorsFactory {

    override fun createExtractors(): Array<Extractor> =
        delegate.createExtractors().map { wrap(it) }.toTypedArray()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        delegate.createExtractors(uri, responseHeaders).map { wrap(it) }.toTypedArray()

    private fun wrap(extractor: Extractor): Extractor =
        TimestampOffsetExtractor(extractor, baseOffsetUsProvider, dropNegativeSamples)

    private class TimestampOffsetExtractor(
        private val delegate: Extractor,
        private val baseOffsetUsProvider: () -> Long,
        private val dropNegativeSamples: Boolean,
    ) : Extractor {
        override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

        override fun getSniffFailureDetails(): List<SniffFailure> = delegate.sniffFailureDetails

        override fun init(output: ExtractorOutput) {
            delegate.init(OffsetExtractorOutput(output, baseOffsetUsProvider, dropNegativeSamples))
        }

        @Throws(IOException::class)
        override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
            delegate.read(input, seekPosition)

        override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

        override fun release() = delegate.release()

        override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
    }

    private class OffsetExtractorOutput(
        private val delegate: ExtractorOutput,
        private val baseOffsetUsProvider: () -> Long,
        private val dropNegativeSamples: Boolean,
    ) : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput =
            OffsetTrackOutput(delegate.track(id, type), baseOffsetUsProvider, dropNegativeSamples)

        override fun endTracks() = delegate.endTracks()

        override fun seekMap(seekMap: SeekMap) {
            // Rebased non-zero-start SABR pipes emit sample timestamps starting at 0 rather than
            // the original cluster timecode. Passing the container's full unshifted duration would
            // keep ExoPlayer in STATE_PLAYING for `baseOffsetMs` of dead silence after EOS; using
            // TIME_UNSET lets ProgressiveMediaPeriod.onLoadCompleted() lock the exact shifted end.
            val mapped = if (baseOffsetUsProvider() > 0L) SeekMap.Unseekable(C.TIME_UNSET) else seekMap
            delegate.seekMap(mapped)
        }
    }

    internal class OffsetTrackOutput(
        private val delegate: TrackOutput,
        private val baseOffsetUsProvider: () -> Long,
        private val dropNegativeSamples: Boolean,
    ) : TrackOutput {
        override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

        override fun format(format: Format) = delegate.format(format)

        @Throws(IOException::class)
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) =
            delegate.sampleData(data, length, sampleDataPart)

        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?,
        ) {
            val baseUs = baseOffsetUsProvider()
            if (baseUs <= 0L) {
                delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
                return
            }
            val shifted = timeUs - baseUs
            if (dropNegativeSamples && shifted < 0L) {
                return
            }
            delegate.sampleMetadata(shifted.coerceAtLeast(0L), flags, size, offset, cryptoData)
        }
    }
}
