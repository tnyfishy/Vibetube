package vibe.tube.player.sabr.integration

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.source.CompositeSequenceableLoader
import androidx.media3.exoplayer.source.CompositeSequenceableLoaderFactory
import androidx.media3.exoplayer.source.SequenceableLoader

/**
 * A [CompositeSequenceableLoaderFactory] for merged progressive streams (SABR video + audio, and
 * progressive adaptive fallbacks) that wakes **every** active child loader whenever ExoPlayer
 * authorizes loading.
 *
 * Media3's default [CompositeSequenceableLoader.continueLoading] only invokes `continueLoading` on
 * the child whose `getNextLoadPositionUs()` equals the global minimum (or is `<= playbackPositionUs`).
 * When a high-bitrate video [androidx.media3.exoplayer.source.ProgressiveMediaPeriod] crosses its
 * 1 MB `continueLoadingCheckIntervalBytes` boundary while slightly ahead of a low-bitrate audio
 * period (~17 KB/s Opus), video's `loadCondition` closes and is skipped by the default composite
 * loader; audio then advances without crossing 1 MB for ~60s, and `ExoPlayerImplInternal` never
 * re-calls `maybeContinueLoading()` while `shouldContinueLoading` remains `true`, causing a
 * permanent mid-playback `STATE_BUFFERING` deadlock.
 */
@UnstableApi
object SabrCompositeSequenceableLoaderFactory : CompositeSequenceableLoaderFactory {

    override fun empty(): SequenceableLoader =
        CompositeSequenceableLoader(emptyList(), emptyList())

    @Deprecated("Overrides deprecated Media3 factory hook")
    override fun createCompositeSequenceableLoader(vararg loaders: SequenceableLoader): SequenceableLoader =
        AllActiveCompositeSequenceableLoader(
            loaders.toList(),
            List(loaders.size) { listOf(C.TRACK_TYPE_UNKNOWN) },
        )

    override fun create(
        loaders: List<SequenceableLoader>,
        loaderTrackTypes: List<List<Int>>,
    ): SequenceableLoader = AllActiveCompositeSequenceableLoader(loaders, loaderTrackTypes)

    internal class AllActiveCompositeSequenceableLoader(
        private val loaders: List<SequenceableLoader>,
        loaderTrackTypes: List<List<Int>>,
    ) : SequenceableLoader {
        private val delegate = CompositeSequenceableLoader(loaders, loaderTrackTypes)

        override fun getBufferedPositionUs(): Long = delegate.bufferedPositionUs

        override fun getNextLoadPositionUs(): Long = delegate.nextLoadPositionUs

        override fun reevaluateBuffer(positionUs: Long) = delegate.reevaluateBuffer(positionUs)

        override fun isLoading(): Boolean = delegate.isLoading

        override fun continueLoading(loadingInfo: LoadingInfo): Boolean {
            var madeProgress = false
            do {
                var madeProgressThisIteration = false
                if (nextLoadPositionUs == C.TIME_END_OF_SOURCE) break
                for (i in loaders.indices) {
                    val loader = loaders[i]
                    if (loader.nextLoadPositionUs != C.TIME_END_OF_SOURCE) {
                        madeProgressThisIteration = madeProgressThisIteration or loader.continueLoading(loadingInfo)
                    }
                }
                madeProgress = madeProgress or madeProgressThisIteration
            } while (madeProgressThisIteration)
            return madeProgress
        }
    }
}
