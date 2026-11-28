package vibe.tube.feature.watch

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.player.dlna.DlnaCastManager

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CastDependencies {
    fun extractor(): vibe.tube.youtube.extractor.NewPipeAdapter
}

@Composable
internal fun CastDialog(videoId: String?, title: String, pauseLocal: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val devices by DlnaCastManager.devices.collectAsStateWithLifecycle()
    val scanning by DlnaCastManager.isDiscovering.collectAsStateWithLifecycle()
    val connected by DlnaCastManager.currentDevice.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val latestPauseLocal by rememberUpdatedState(pauseLocal)
    LaunchedEffect(connected) { if (connected != null) latestPauseLocal() }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val failedMessage = stringResource(R.string.cast_failed)
    DisposableEffect(Unit) {
        DlnaCastManager.startDiscovery(context.applicationContext)
        onDispose { DlnaCastManager.stopDiscovery(); if (!DlnaCastManager.isCasting) DlnaCastManager.disconnect() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cast_title)) },
        text = {
            Column {
                if (scanning || loading) vibe.tube.ui.components.VibeLinearProgress()
                if (!scanning && devices.isEmpty()) Text(stringResource(R.string.cast_no_devices))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                devices.forEach { device ->
                    TextButton(
                        enabled = !loading && videoId != null,
                        onClick = {
                            val id = videoId ?: return@TextButton
                            scope.launch {
                                loading = true
                                try {
                                    val deps = dagger.hilt.android.EntryPointAccessors.fromApplication(
                                        context.applicationContext,
                                        CastDependencies::class.java,
                                    )
                                    val info = deps.extractor().stream(id, vibe.tube.youtube.model.ContentLocale.Default)
                                    DlnaCastManager.castStreamInfo(device, title, info, null)
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = failedMessage
                                } finally {
                                    loading = false
                                }
                            }
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(device.friendlyName) }
                }
                connected?.let { device ->
                    Text(device.friendlyName)
                    TextButton(onClick = DlnaCastManager::pause, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.action_pause))
                    }
                    TextButton(onClick = DlnaCastManager::disconnect, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.cast_disconnect))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { DlnaCastManager.startDiscovery(context.applicationContext) },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.cast_rescan)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}
