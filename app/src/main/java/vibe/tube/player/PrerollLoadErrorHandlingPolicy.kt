@file:OptIn(UnstableApi::class)

package vibe.tube.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException

/**
 * Allows ExoPlayer to open playback sources immediately during GVS's ad pre-roll hold window
 * without blocking UI thread/coroutines or tripping terminal client-denial gates on initial HTTP 403s.
 */
class PrerollLoadErrorHandlingPolicy(
    private val prerollDeadlineMs: Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (inPrerollWindow() && isHttp403(loadErrorInfo.exception)) {
            val shift = (loadErrorInfo.errorCount - 1).coerceIn(0, 1)
            return (INITIAL_RETRY_DELAY_MS shl shift).coerceAtMost(MAX_RETRY_DELAY_MS)
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int {
        if (inPrerollWindow()) return PREROLL_MIN_RETRY_COUNT
        return super.getMinimumLoadableRetryCount(dataType)
    }

    private fun inPrerollWindow(): Boolean = prerollDeadlineMs > 0L && clockMs() < prerollDeadlineMs

    companion object {
        const val INITIAL_RETRY_DELAY_MS = 200L
        const val MAX_RETRY_DELAY_MS = 400L
        const val PREROLL_MIN_RETRY_COUNT = 30

        fun isHttp403(exception: IOException?): Boolean {
            var current: Throwable? = exception
            var depth = 0
            while (current != null && depth < 6) {
                if (current is HttpDataSource.InvalidResponseCodeException && current.responseCode == 403) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }
    }
}
