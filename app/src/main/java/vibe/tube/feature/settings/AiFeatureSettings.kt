package vibe.tube.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import vibe.tube.ui.VIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.data.ai.VideoSummaryRepository
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.Spacing
import javax.inject.Inject

@Composable
internal fun AiFeatureSettings(enabled: Boolean, keyModel: AiKeyViewModel? = null, onEnabledChange: (Boolean) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        val count = if (enabled) 2 else 1
        val cs = MaterialTheme.colorScheme
        SegmentedListItem(
            checked = enabled,
            onCheckedChange = onEnabledChange,
            shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = 0, count = count),
            colors = vibe.tube.ui.components.vibeSwitchRowColors(),
            modifier = Modifier.heightIn(min = 68.dp),
            leadingContent = {
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = if (enabled) cs.primaryContainer else cs.surfaceContainerHighest,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        VIconImage(R.drawable.ic_sparkles, null, Modifier.size(19.dp), tint = if (enabled) cs.onPrimaryContainer else cs.onSurfaceVariant)
                    }
                }
            },
            supportingContent = { Text(stringResource(R.string.ai_enabled_desc)) },
            trailingContent = { Switch(checked = enabled, onCheckedChange = null) },
        ) {
            Text(stringResource(R.string.ai_enabled_title), style = MaterialTheme.typography.bodyLarge)
        }
        if (enabled) {
            if (keyModel == null) AiKeySettings(segmentIndex = 1, segmentCount = count)
            else AiKeySettings(keyModel, segmentIndex = 1, segmentCount = count)
        }
    }
}

data class AiKeyState(val configured: Boolean = false, val busy: Boolean = false, val failed: Boolean = false)

/** One-off results of a key change, delivered once even across rotation; a state read never stands in for them. */
enum class AiKeyEvent { Saved, Forgotten }

@HiltViewModel
class AiKeyViewModel internal constructor(private val store: vibe.tube.data.ai.AiKeyStore) : ViewModel() {
    @Inject constructor(repository: VideoSummaryRepository) : this(repository as vibe.tube.data.ai.AiKeyStore)

    private val mutable = MutableStateFlow(AiKeyState())
    val state = mutable.asStateFlow()
    private val outcomes = kotlinx.coroutines.channels.Channel<AiKeyEvent>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val events: kotlinx.coroutines.flow.Flow<AiKeyEvent> = outcomes.receiveAsFlow()

    fun refresh() { viewModelScope.launch { val has = store.hasKey(); mutable.update { it.copy(configured = has) } } }
    fun save(key: String) = change(AiKeyEvent.Saved) { store.saveKey(key) }
    fun forget() = change(AiKeyEvent.Forgotten) { store.forgetKey() }

    private fun change(success: AiKeyEvent, action: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, failed = false) }
        viewModelScope.launch {
            try {
                action()
                val configured = store.hasKey()
                mutable.update { AiKeyState(configured = configured) }
                outcomes.send(success)
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(busy = false, failed = true) } }
        }
    }
}

@Composable
private fun AiKeySettings(model: AiKeyViewModel = hiltViewModel(), segmentIndex: Int = 1, segmentCount: Int = 2) {
    val state by model.state.collectAsStateWithLifecycle()
    var show by rememberSaveable { mutableStateOf(false) }
    // The key itself is never put in saved state.
    val keyState = remember { TextFieldState() }
    val keyText = keyState.text.toString()
    val uri = LocalUriHandler.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val snackbar = vibe.tube.ui.components.LocalAppSnackbar.current
    val savedText = stringResource(R.string.ai_key_configured)
    LaunchedEffect(model) { model.refresh() }
    LaunchedEffect(model) {
        model.events.collect { event ->
            // Only a save that just succeeded closes the dialog and says so; reading "configured" never does.
            keyState.clearText()
            focus.clearFocus()
            keyboard?.hide()
            show = false
            if (event == AiKeyEvent.Saved) launch {
                snackbar?.currentSnackbarData?.dismiss()
                snackbar?.showSnackbar(vibe.tube.ui.components.IconSnackbarVisuals(savedText, VIcon.CheckCircle))
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    SegmentedListItem(
        onClick = { keyState.clearText(); show = true },
        shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = segmentIndex, count = segmentCount),
        colors = vibe.tube.ui.components.vibeSegmentedColors(),
        modifier = Modifier.heightIn(min = 68.dp),
        leadingContent = {
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = if (state.configured) cs.primaryContainer else cs.surfaceContainerHighest,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    VIconImage(
                        if (state.configured) VIcon.CheckCircle else VIcon.Lock,
                        null,
                        Modifier.size(19.dp),
                        tint = if (state.configured) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    )
                }
            }
        },
        trailingContent = { VIconImage(VIcon.ChevronRight, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant) },
    ) {
        Text(
            stringResource(if (state.configured) R.string.ai_key_configured else R.string.ai_key_configure),
            style = MaterialTheme.typography.bodyLarge,
            color = if (state.configured) cs.onSurface else cs.primary,
        )
    }
    if (show) AlertDialog(
        onDismissRequest = { if (!state.busy) { show = false; keyState.clearText() } },
        title = { Text(stringResource(R.string.summary_key)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (state.configured) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                VIconImage(VIcon.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.ai_key_configured))
            }
            OutlinedSecureTextField(
                state = keyState,
                label = { Text(stringResource(R.string.summary_key)) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                inputTransformation = InputTransformation.maxLengthTrim(256),
                textObfuscationMode = TextObfuscationMode.Hidden,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            TextButton(onClick = { uri.openUri("https://aistudio.google.com/apikey") }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.summary_get_key)) }
            if (state.configured) TextButton(onClick = model::forget, enabled = !state.busy, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.summary_forget_key)) }
            if (state.failed) Text(stringResource(R.string.ai_key_error), color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(enabled = !state.busy && keyText.trim().length in 20..256 && keyText.trim().none { it.isWhitespace() },
            onClick = { model.save(keyText) }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) {
                if (state.busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    CircularWavyProgressIndicator(Modifier.size(18.dp))
                    Text(stringResource(R.string.ai_key_saving))
                } else Text(stringResource(R.string.action_save))
            } },
        dismissButton = { TextButton(onClick = { show = false; keyState.clearText() }, enabled = !state.busy, shapes = androidx.compose.material3.ButtonDefaults.shapes()) { Text(stringResource(R.string.action_close)) } },
    )
}
