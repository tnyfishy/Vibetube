package vibe.tube.feature.shorts

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import vibe.tube.ui.components.AppSnackbarHost
import vibe.tube.ui.components.LocalAppSnackbar

/** The modal owns a window above the app; notices must be rendered in this window too. */
@Composable
internal fun ShortsCommentsWindow(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val snackbar = LocalAppSnackbar.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = vibe.tube.ui.components.rememberVibeBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
            content()
            snackbar?.let { AppSnackbarHost(it, Modifier.align(Alignment.BottomCenter).imePadding()) }
        }
    }
}
