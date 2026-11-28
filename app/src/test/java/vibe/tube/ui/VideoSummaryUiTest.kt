package vibe.tube.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vibe.tube.R
import vibe.tube.data.ai.VideoSummaryRepository
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.launch
import vibe.tube.feature.watch.CommentsTransition
import vibe.tube.feature.watch.VideoSummaryChip
import vibe.tube.feature.watch.VideoSummaryPanel
import vibe.tube.feature.watch.VideoSummaryViewModel

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class VideoSummaryUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aiSwitchHidesKeySettingsAndSummaryWhenOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = VideoSummaryRepository(context, OkHttpClient(), Json,
            vibe.tube.data.ai.AiAccessGate(kotlinx.coroutines.flow.flowOf(true)))
        val model = VideoSummaryViewModel(repository)
        val keyModel = vibe.tube.feature.settings.AiKeyViewModel(repository)
        var enabled by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                vibe.tube.feature.settings.AiFeatureSettings(enabled, keyModel) { enabled = it }
                androidx.compose.runtime.CompositionLocalProvider(vibe.tube.ui.components.LocalAiEnabled provides enabled) {
                    VideoSummaryChip("dQw4w9WgXcQ", false, onOpen = {})
                }
            }
        } }
        rule.onNodeWithText(context.getString(R.string.summary_action)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.ai_key_configure)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.ai_enabled_title)).performClick()
        rule.onNodeWithText(context.getString(R.string.summary_action)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.ai_key_configure)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.ai_enabled_title)).performClick()
        rule.onNodeWithText(context.getString(R.string.summary_action)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.ai_key_configure)).assertDoesNotExist()
    }

    @Test fun summaryChipOpensKeySetupAndRequiresAKeyBeforeGenerating() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val model = VideoSummaryViewModel(VideoSummaryRepository(context, OkHttpClient(), Json,
            vibe.tube.data.ai.AiAccessGate(kotlinx.coroutines.flow.flowOf(true))))
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(vibe.tube.ui.components.LocalAiEnabled provides true) {
            MaterialTheme {
                val tr = remember { CommentsTransition() }
                val scope = rememberCoroutineScope()
                Box(Modifier.fillMaxSize().onGloballyPositioned { tr.containerPositioned(it) }) {
                    VideoSummaryChip("dQw4w9WgXcQ", false, onOpen = { scope.launch { tr.show() } })
                    VideoSummaryPanel(tr, "dQw4w9WgXcQ", false, model)
                }
            }
        } }
        rule.onNodeWithText(context.getString(R.string.summary_action)).performClick()
        rule.onNodeWithText(context.getString(R.string.summary_key)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.summary_save_generate)).assertIsNotEnabled()
        rule.onNodeWithText(context.getString(R.string.summary_key)).performTextInput("test-key-with-enough-characters")
        rule.onNodeWithText(context.getString(R.string.summary_save_generate)).assertIsEnabled()
    }

    /** A key store whose save succeeds or fails on demand, counting what reached it. */
    private class FakeKeyStore(var fail: Boolean = false) : vibe.tube.data.ai.AiKeyStore {
        var key: String? = null
        override suspend fun hasKey() = key != null
        override suspend fun saveKey(value: String) { if (fail) throw java.io.IOException("disk") ; key = value }
        override suspend fun forgetKey() { key = null }
    }

    private fun keyScreen(store: FakeKeyStore, snackbar: androidx.compose.material3.SnackbarHostState) {
        val model = vibe.tube.feature.settings.AiKeyViewModel(store)
        rule.setContent { MaterialTheme {
            androidx.compose.runtime.CompositionLocalProvider(vibe.tube.ui.components.LocalAppSnackbar provides snackbar) {
                vibe.tube.feature.settings.AiFeatureSettings(true, model) {}
            }
        } }
    }

    @Test fun aSavedKeyLeavesOnlyTheConfiguredRowWithItsCheck() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FakeKeyStore().apply { key = "AIzaSy-test-key-with-enough-length" }
        keyScreen(store, androidx.compose.material3.SnackbarHostState())
        rule.onNodeWithText(context.getString(R.string.ai_key_configured)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.ai_key_configure)).assertDoesNotExist()
    }

    @Test fun theUsageNoteUnderTheKeyRowIsGone() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        keyScreen(FakeKeyStore(), androidx.compose.material3.SnackbarHostState())
        rule.onNodeWithText(context.getString(R.string.ai_enabled_title)).assertIsDisplayed()
        rule.onAllNodes(hasText("Gemini API key.", substring = true)).assertCountEquals(0)
    }
}
