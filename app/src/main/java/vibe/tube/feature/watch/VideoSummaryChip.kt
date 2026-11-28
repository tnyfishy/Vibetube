package vibe.tube.feature.watch

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.data.ai.SummaryFailure
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.VibeLinearProgress
import vibe.tube.ui.metadata.interactiveText
import vibe.tube.ui.theme.Spacing

@Composable
internal fun VideoSummaryChip(videoId: String?, isLive: Boolean, onOpen: () -> Unit) {
    if (!vibe.tube.ui.components.LocalAiEnabled.current) return
    AssistChip(
        onClick = { if (videoId != null && !isLive) onOpen() },
        enabled = videoId != null && !isLive,
        label = { Text(stringResource(R.string.summary_action), maxLines = 1) },
        leadingIcon = { VIconImage(R.drawable.ic_sparkles, null, Modifier.size(18.dp)) },
        shape = androidx.compose.foundation.shape.CircleShape,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
            leadingIconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        border = null,
    )
}

@Composable
internal fun VideoSummaryPanel(
    tr: CommentsTransition,
    videoId: String?,
    isLive: Boolean,
    model: VideoSummaryViewModel = hiltViewModel(),
) {
    val scope = rememberCoroutineScope()
    val state by model.state.collectAsStateWithLifecycle()
    val language = LocalConfiguration.current.locales[0].displayLanguage
    val seek = LocalMediaSeek.current
    val uri = LocalUriHandler.current
    val keyState = remember(videoId) { TextFieldState() }
    val keyText = keyState.text.toString()

    LaunchedEffect(tr.open, videoId) {
        if (tr.open && videoId != null) model.open(videoId)
    }
    LaunchedEffect(videoId, isLive) {
        if (isLive && tr.open) tr.hide()
    }
    DisposableEffect(videoId) { onDispose { model.dismiss() } }

    DockedWatchPanel(
        tr = tr,
        header = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                VIconImage(R.drawable.ic_sparkles, null, tint = MaterialTheme.colorScheme.primary)
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text(stringResource(R.string.summary_action), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.summary_experimental),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                TooltipIconButton(VIcon.Close, stringResource(R.string.action_close), { scope.launch { tr.hide() } })
            }
            HorizontalDivider()
        },
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Spacing.gutter, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                stringResource(R.string.summary_provider),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.text == null) {
                Text(stringResource(R.string.summary_notice), style = MaterialTheme.typography.bodySmall)
            }
            if (!state.configured) {
                OutlinedSecureTextField(
                    state = keyState,
                    label = { Text(stringResource(R.string.summary_key)) },
                    modifier = Modifier.fillMaxWidth(),
                    inputTransformation = InputTransformation.maxLengthTrim(256),
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !state.loading,
                )
                TextButton(
                    onClick = { uri.openUri("https://aistudio.google.com/apikey") },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.summary_get_key))
                }
            }
            if (state.loading) {
                VibeLinearProgress(Modifier.fillMaxWidth().preferredFrameRate(30f))
                Text(stringResource(R.string.summary_loading))
            }
            state.text?.let { body ->
                val rich = remember(body, seek) { interactiveText(body, onSeek = seek) }
                SelectionContainer { Text(rich, style = MaterialTheme.typography.bodyLarge) }
            }
            state.failure?.let { failure ->
                Text(
                    stringResource(
                        when (failure) {
                            SummaryFailure.Disabled -> R.string.ai_disabled
                            SummaryFailure.Key -> R.string.summary_error_key
                            SummaryFailure.Quota -> R.string.summary_error_quota
                            SummaryFailure.Video -> R.string.summary_error_video
                            SummaryFailure.Network -> R.string.summary_error_network
                            SummaryFailure.Empty -> R.string.summary_error_empty
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (!state.loading && state.text == null && videoId != null) {
                Button(
                    onClick = { model.generate(videoId, language, keyText.takeIf { !state.configured }); keyState.clearText() },
                    enabled = state.configured || (keyText.trim().length in 20..256 && keyText.trim().none { it.isWhitespace() }),
                    modifier = Modifier.fillMaxWidth(),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(if (state.configured) R.string.summary_generate else R.string.summary_save_generate))
                }
            }
            if (state.configured && !state.loading) {
                TextButton(onClick = model::forgetKey, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.summary_forget_key))
                }
            }
        }
    }
}
