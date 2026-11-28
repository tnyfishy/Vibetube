package vibe.tube.feature.watch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vibe.tube.data.ai.*
import javax.inject.Inject

data class VideoSummaryState(val videoId: String? = null, val loading: Boolean = false,
    val configured: Boolean = false, val text: String? = null, val failure: SummaryFailure? = null)

@HiltViewModel
class VideoSummaryViewModel @Inject constructor(private val repository: VideoSummaryRepository) : ViewModel() {
    private val mutable = MutableStateFlow(VideoSummaryState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    fun open(videoId: String) {
        if (mutable.value.videoId == videoId && (mutable.value.configured || mutable.value.loading || mutable.value.text != null)) return
        job?.cancel()
        mutable.update { VideoSummaryState(videoId = videoId) }
        job = viewModelScope.launch {
            val configured = repository.hasKey()
            mutable.update { it.copy(configured = configured) }
        }
    }
    fun generate(videoId: String, language: String, key: String? = null) {
        if (mutable.value.loading) return
        job?.cancel()
        mutable.update { it.copy(videoId = videoId, loading = true, failure = null) }
        job = viewModelScope.launch {
            try {
                if (key != null) repository.saveKey(key)
                mutable.update { it.copy(configured = true) }
                val text = repository.summarize(videoId, language)
                mutable.update { it.copy(loading = false, text = text) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is SummaryException) android.util.Log.w("VideoSummary", "Gemini failure=${e.failure} http=${e.httpCode} status=${e.providerStatus} tokenLimit=${e.videoTooLong} detail=${e.detail}")
                else android.util.Log.w("VideoSummary", "Unexpected error: ${e.javaClass.simpleName}: ${e.message}")
                mutable.update { it.copy(loading = false,
                failure = (e as? SummaryException)?.failure ?: SummaryFailure.Network) } }
        }
    }
    fun dismiss() {
        job?.cancel()
        mutable.update { it.copy(loading = false) }
    }
    fun forgetKey() {
        job?.cancel()
        job = viewModelScope.launch {
            repository.forgetKey()
            mutable.update { it.copy(configured = false, text = null, failure = null, loading = false) }
        }
    }
}
