package vibe.tube.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.BuildConfig
import vibe.tube.R
import vibe.tube.data.settings.AppSettings
import vibe.tube.data.settings.QualityCap
import vibe.tube.data.settings.ThemeMode
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeMotion
import java.util.Locale

data class Choice<T>(val value: T, val label: String)

@Composable
fun <T> ChoiceDialog(
    title: String,
    choices: List<Choice<T>>,
    selected: T,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.selectableGroup()) {
                items(
                    count = choices.size,
                    key = { index -> choices[index].label },
                    contentType = { "choice_row" },
                ) { index ->
                    val choice = choices[index]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(choice.value == selected, role = Role.RadioButton) { onSelect(choice.value) }
                            .padding(vertical = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice.value == selected, onClick = null)
                        Text(choice.label, Modifier.padding(start = Spacing.md))
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

private val contentLanguages = listOf("en", "vi", "ja", "ko", "zh", "es", "fr", "de", "pt", "ru", "id", "th", "hi", "ar", "it", "tr")
private val contentRegions = listOf("US", "VN", "GB", "JP", "KR", "DE", "FR", "ES", "BR", "IN", "ID", "TH", "RU", "AU", "CA", "SG", "TW", "PH", "MY")

private enum class Dialog { ThumbnailQuality, AudioQuality, SeekSeconds, Theme, Font, DisplaySize, NavBar, HiddenChannels, DownloadDir, UiLanguage, ContentLanguage, Region, WifiQuality, MobileQuality, ShortsWifiQuality, ShortsMobileQuality, ClearCache, ClearHistory, ClearSearch }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onLicenses: () -> Unit,
    onDebug: (() -> Unit)?,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var versionOpen by remember { mutableStateOf(false) }
    var versionOrigin by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val systemLabel = stringResource(R.string.settings_system_default)
    val displayLocale = Locale.getDefault()
    val context = LocalContext.current
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.update { it.copy(downloadDir = uri.toString()) }
        }
    }

    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) viewModel.update { it.copy(notifyNewVideos = true) } }
    // The settings open on a card per group; each card leads to a page holding just that group's options.
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    val overviewListState = rememberLazyListState()
    val reduced = vibe.tube.ui.theme.LocalReducedMotion.current
    val slideSpec = remember(reduced) {
        if (reduced) snap() else spring<IntOffset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f)
    }
    val fadeInSpec = VibeMotion.fastEffects<Float>()
    val fadeOutSpec = VibeMotion.fastEffects<Float>()
    val surfaceColor = MaterialTheme.colorScheme.surface

    AnimatedContent(
        targetState = page,
        modifier = Modifier.fillMaxSize().background(surfaceColor),
        transitionSpec = {
            if (reduced) {
                (fadeIn(snap()) togetherWith fadeOut(snap())).using(SizeTransform(clip = false))
            } else {
                val forward = targetState != null
                val enter = fadeIn(fadeInSpec) + slideInHorizontally(slideSpec) { w ->
                    if (forward) (w * 0.22f).toInt() else -(w * 0.12f).toInt()
                }
                val exit = fadeOut(fadeOutSpec) + slideOutHorizontally(slideSpec) { w ->
                    if (forward) -(w * 0.12f).toInt() else (w * 0.22f).toInt()
                }
                (enter togetherWith exit).apply {
                    targetContentZIndex = if (forward) 1f else 0f
                }.using(SizeTransform(clip = false))
            }
        },
        label = "settingsPage",
    ) { current ->
        // Each page owns its own Scaffold + TopAppBar so subtitle height differences never cause a vertical/diagonal shift.
        val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val listState = if (current == null) overviewListState else rememberLazyListState()
        Scaffold(
            modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = surfaceColor,
            topBar = {
                MediumFlexibleTopAppBar(
                    title = { Text(stringResource(current?.title ?: R.string.settings_title)) },
                    subtitle = current?.let { p -> { Text(stringResource(p.summary)) } },
                    navigationIcon = {
                        TooltipIconButton(
                            VIcon.ArrowBack,
                            stringResource(R.string.action_back),
                            { if (current != null) page = null else if (page == null) onBack() },
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { inner ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(inner),
                contentPadding = PaddingValues(top = Spacing.xs, bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                when (current) {
                null -> {
                    SETTINGS_GROUPS.forEachIndexed { index, group ->
                        item(key = "group-$index") { SettingsGroupCard(group) { page = it } }
                    }
                }
                SettingsPage.Appearance -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.Palette, R.string.settings_theme, themeLabel(settings.themeMode)) { dialog = Dialog.Theme },
                            ),
                        )
                    }
                    item {
                        PalettePicker(settings, onPick = { dyn, pal -> viewModel.update { it.copy(dynamicColor = dyn, palette = pal) } })
                    }
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.TextFields, R.string.settings_font, fontLabel(settings.font)) { dialog = Dialog.Font },
                                SegEntry.Action(VIcon.Visibility, R.string.settings_display_size, stringResource(R.string.settings_display_size_value, settings.displayScale, settings.textScale)) { dialog = Dialog.DisplaySize },
                                SegEntry.Action(VIcon.Tune, R.string.settings_navbar, stringResource(if (settings.navFloating) R.string.settings_navbar_floating else R.string.settings_navbar_docked)) { dialog = Dialog.NavBar },
                            ),
                        )
                    }
                }
                SettingsPage.Language -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.Language, R.string.settings_ui_language, languageLabel(settings.uiLanguage, systemLabel, displayLocale)) { dialog = Dialog.UiLanguage },
                                SegEntry.Action(VIcon.Lyrics, R.string.settings_content_language, languageLabel(settings.contentLanguage, systemLabel, displayLocale)) { dialog = Dialog.ContentLanguage },
                                SegEntry.Action(VIcon.Public, R.string.settings_content_region, regionLabel(settings.contentRegion, systemLabel, displayLocale)) { dialog = Dialog.Region },
                            ),
                        )
                    }
                    item { NoteText(R.string.settings_region_note) }
                }
                SettingsPage.Quality -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.HighQuality, R.string.settings_quality_wifi, qualityLabel(settings.wifiQuality)) { dialog = Dialog.WifiQuality },
                                SegEntry.Action(VIcon.HighQuality, R.string.settings_quality_mobile, qualityLabel(settings.mobileQuality)) { dialog = Dialog.MobileQuality },
                                SegEntry.Action(VIcon.Shorts, R.string.settings_quality_shorts_wifi, qualityLabel(settings.shortsWifiQuality)) { dialog = Dialog.ShortsWifiQuality },
                                SegEntry.Action(VIcon.Shorts, R.string.settings_quality_shorts_mobile, qualityLabel(settings.shortsMobileQuality)) { dialog = Dialog.ShortsMobileQuality },
                            ),
                        )
                    }
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.GraphicEq, R.string.audio_quality, stringResource(audioQualityLabel(settings.audioQuality))) { dialog = Dialog.AudioQuality },
                                SegEntry.Action(VIcon.VideoLibrary, R.string.settings_thumbnail_quality, stringResource(thumbnailQualityLabel(settings.thumbnailQuality))) { dialog = Dialog.ThumbnailQuality },
                            ),
                        )
                    }
                }
                SettingsPage.Playback -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.FastForward, R.string.settings_seek_seconds, stringResource(R.string.settings_seek_value, settings.seekSeconds)) { dialog = Dialog.SeekSeconds },
                                SegEntry.Toggle(VIcon.MusicNote, R.string.settings_autoplay_headphones, R.string.settings_autoplay_headphones_desc, settings.autoplayOnHeadphones) { v -> viewModel.update { it.copy(autoplayOnHeadphones = v) } },
                            ),
                        )
                    }
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Toggle(VIcon.Fullscreen, R.string.settings_fullscreen_gestures, R.string.settings_fullscreen_gestures_desc, settings.fullscreenGestures) { v -> viewModel.update { it.copy(fullscreenGestures = v) } },
                                SegEntry.Toggle(VIcon.Fullscreen, R.string.settings_fullscreen_swipe, R.string.settings_fullscreen_swipe_desc, settings.fullscreenSwipeToggle) { v -> viewModel.update { it.copy(fullscreenSwipeToggle = v) } },
                            ),
                        )
                    }
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Toggle(VIcon.MusicNote, R.string.settings_background, R.string.settings_background_desc, settings.backgroundPlayback) { v -> viewModel.update { it.copy(backgroundPlayback = v) } },
                                SegEntry.Toggle(VIcon.Headphones, R.string.settings_listen_only, R.string.settings_listen_only_desc, settings.listenOnly) { v -> viewModel.update { it.copy(listenOnly = v) } },
                                SegEntry.Toggle(VIcon.PictureInPicture, R.string.settings_pip, R.string.settings_pip_desc, settings.pictureInPicture) { v -> viewModel.update { it.copy(pictureInPicture = v) } },
                                SegEntry.Toggle(VIcon.ClosedCaption, R.string.settings_subtitles, R.string.settings_subtitles_desc, settings.subtitlesEnabled) { v -> viewModel.update { it.copy(subtitlesEnabled = v) } },
                            ),
                        )
                    }
                }
                SettingsPage.Features -> {
                    item { AiFeatureSettings(settings.aiEnabled) { v -> viewModel.update { it.copy(aiEnabled = v) } } }
                }
                SettingsPage.Content -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(
                                    VIcon.VisibilityOff,
                                    R.string.settings_hidden_channels,
                                    if (settings.hiddenChannels.isEmpty()) stringResource(R.string.settings_hidden_channels_none)
                                    else stringResource(R.string.settings_hidden_channels_count, settings.hiddenChannels.size),
                                ) { dialog = Dialog.HiddenChannels },
                                SegEntry.Toggle(VIcon.Notifications, R.string.settings_notify_new, R.string.settings_notify_new_desc, settings.notifyNewVideos) { v ->
                                    viewModel.update { it.copy(notifyNewVideos = v) }
                                    if (v && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                    ) {
                                        askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                SegEntry.Toggle(VIcon.VisibilityOff, R.string.settings_hide_shorts, R.string.settings_hide_shorts_desc, settings.hideShorts) { v -> viewModel.update { it.copy(hideShorts = v) } },
                            ),
                        )
                    }
                }
                SettingsPage.Privacy -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Toggle(VIcon.History, R.string.settings_local_history, R.string.settings_local_history_desc, settings.saveLocalHistory) { v -> viewModel.update { it.copy(saveLocalHistory = v) } },
                                SegEntry.Action(VIcon.DeleteSweep, R.string.settings_clear_device_history, null) { dialog = Dialog.ClearHistory },
                                SegEntry.Action(VIcon.DeleteSweep, R.string.settings_clear_search_history, null) { dialog = Dialog.ClearSearch },
                            ),
                        )
                    }
                    item { NoteText(R.string.settings_history_note) }
                }
                SettingsPage.Storage -> {
                    item {
                        SegmentedSettingsColumn(
                            listOf(
                                SegEntry.Action(VIcon.Download, R.string.settings_download_dir, downloadDirLabel(settings.downloadDir)) { dialog = Dialog.DownloadDir },
                                SegEntry.Action(VIcon.Storage, R.string.settings_clear_cache, stringResource(R.string.settings_clear_cache_desc)) { dialog = Dialog.ClearCache },
                            ),
                        )
                    }
                }
                SettingsPage.About -> {
                    item { AboutCard() }
                    item {
                        val aboutEntries = buildList {
                            add(SegEntry.Action(VIcon.Info, R.string.settings_version, "v" + BuildConfig.VERSION_NAME, onBounds = { versionOrigin = it }) { versionOpen = true })
                            add(SegEntry.Action(VIcon.Lock, R.string.settings_licenses, null) { onLicenses() })
                            if (onDebug != null) {
                                add(SegEntry.Action(VIcon.Tune, R.string.settings_debug_tools, null) { onDebug() })
                            }
                        }
                        SegmentedSettingsColumn(aboutEntries)
                    }
                }
            }
        }
        }
    }

    if (versionOpen) VersionCard(versionOrigin) { versionOpen = false }
    when (dialog) {
        Dialog.ThumbnailQuality -> ChoiceDialog(stringResource(R.string.settings_thumbnail_quality),
            vibe.tube.data.settings.ThumbnailQuality.entries.map { Choice(it, stringResource(thumbnailQualityLabel(it))) }, settings.thumbnailQuality,
            { dialog = null }) { v -> viewModel.update { it.copy(thumbnailQuality = v) }; dialog = null }
        Dialog.AudioQuality -> ChoiceDialog(stringResource(R.string.audio_quality),
            vibe.tube.data.settings.AudioQuality.entries.map { Choice(it, stringResource(audioQualityLabel(it))) }, settings.audioQuality,
            { dialog = null }) { v -> viewModel.update { it.copy(audioQuality = v) }; dialog = null }
        Dialog.Theme -> ChoiceDialog(
            stringResource(R.string.settings_theme),
            ThemeMode.entries.map { Choice(it, themeLabel(it)) },
            settings.themeMode,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(themeMode = v) }; dialog = null }
        Dialog.DownloadDir -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.settings_download_dir)) },
            text = {
                Column {
                    Text(downloadDirLabel(settings.downloadDir), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.settings_download_dir_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.sm),
                    )
                }
            },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null; pickFolder.launch(null) }) {
                    Text(stringResource(R.string.settings_download_dir_choose))
                }
            },
            dismissButton = {
                Row {
                    if (settings.downloadDir.isNotBlank()) {
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { viewModel.update { it.copy(downloadDir = "") }; dialog = null }) {
                            Text(stringResource(R.string.settings_download_dir_default))
                        }
                    }
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(R.string.action_close)) }
                }
            },
        )
        Dialog.HiddenChannels -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.settings_hidden_channels)) },
            text = {
                if (settings.hiddenChannels.isEmpty()) {
                    Text(stringResource(R.string.settings_hidden_channels_none))
                } else {
                    androidx.compose.foundation.lazy.LazyColumn {
                        val entries = settings.hiddenChannels.toList().sortedBy { it.substringAfter('|').lowercase() }
                        items(
                            count = entries.size,
                            key = { index -> entries[index] },
                            contentType = { "hidden_channel" },
                        ) { index ->
                            val entry = entries[index]
                            Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.substringAfter('|'), Modifier.weight(1f), maxLines = 2)
                                TextButton(
                                    shapes = ButtonDefaults.shapes(),
                                    onClick = { viewModel.update { it.copy(hiddenChannels = it.hiddenChannels - entry) } },
                                ) { Text(stringResource(R.string.action_show_again)) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(R.string.action_close)) } },
        )
        Dialog.Font -> FontSheet(settings, { change -> viewModel.update { it.change() } }) { dialog = null }
        Dialog.DisplaySize -> DisplaySizeSheet(settings, { change -> viewModel.update { it.change() } }) { dialog = null }
        Dialog.NavBar -> NavBarSheet(settings, { change -> viewModel.update { it.change() } }) { dialog = null }
        Dialog.UiLanguage -> ChoiceDialog(
            stringResource(R.string.settings_ui_language),
            listOf(AppSettings.SYSTEM, "en", "vi").map { Choice(it, languageLabel(it, systemLabel, displayLocale)) },
            settings.uiLanguage,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(uiLanguage = v) }; dialog = null }
        Dialog.ContentLanguage -> ChoiceDialog(
            stringResource(R.string.settings_content_language),
            (listOf(AppSettings.SYSTEM) + contentLanguages).map { Choice(it, languageLabel(it, systemLabel, displayLocale)) },
            settings.contentLanguage,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(contentLanguage = v) }; dialog = null }
        Dialog.Region -> ChoiceDialog(
            stringResource(R.string.settings_content_region),
            (listOf(AppSettings.SYSTEM) + contentRegions).map { Choice(it, regionLabel(it, systemLabel, displayLocale)) },
            settings.contentRegion,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(contentRegion = v) }; dialog = null }
        Dialog.SeekSeconds -> ChoiceDialog(
            stringResource(R.string.settings_seek_seconds),
            listOf(5, 10, 15, 20, 30, 45, 60).map { Choice(it, stringResource(R.string.settings_seek_value, it)) },
            settings.seekSeconds,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(seekSeconds = v) }; dialog = null }
        Dialog.WifiQuality -> ChoiceDialog(
            stringResource(R.string.settings_quality_wifi),
            QualityCap.entries.map { Choice(it, qualityLabel(it)) },
            settings.wifiQuality,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(wifiQuality = v) }; dialog = null }
        Dialog.MobileQuality -> ChoiceDialog(
            stringResource(R.string.settings_quality_mobile),
            QualityCap.entries.map { Choice(it, qualityLabel(it)) },
            settings.mobileQuality,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(mobileQuality = v) }; dialog = null }
        Dialog.ShortsWifiQuality -> ChoiceDialog(
            stringResource(R.string.settings_quality_shorts_wifi),
            QualityCap.entries.filter { it.maxHeight == null || it.maxHeight <= 1080 }.map { Choice(it, qualityLabel(it)) },
            settings.shortsWifiQuality,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(shortsWifiQuality = v) }; dialog = null }
        Dialog.ShortsMobileQuality -> ChoiceDialog(
            stringResource(R.string.settings_quality_shorts_mobile),
            QualityCap.entries.filter { it.maxHeight == null || it.maxHeight <= 1080 }.map { Choice(it, qualityLabel(it)) },
            settings.shortsMobileQuality,
            { dialog = null },
        ) { v -> viewModel.update { it.copy(shortsMobileQuality = v) }; dialog = null }
        Dialog.ClearCache -> ConfirmDialog(R.string.settings_clear_cache, R.string.dialog_clear_cache_body, { dialog = null }) { viewModel.clearCache() }
        Dialog.ClearHistory -> ConfirmDialog(R.string.dialog_clear_device_history_title, R.string.dialog_clear_device_history_body, { dialog = null }) { viewModel.clearPlaybackHistory() }
        Dialog.ClearSearch -> ConfirmDialog(R.string.dialog_clear_search_title, R.string.dialog_clear_search_body, { dialog = null }) { viewModel.clearSearchHistory() }
        null -> Unit
    }
}

@Composable
private fun downloadDirLabel(dir: String): String {
    if (dir.isBlank()) return stringResource(R.string.settings_download_dir_default_label)
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(dir)) }.getOrNull()
    return id?.substringAfter(':')?.ifBlank { null } ?: id ?: dir
}

@Composable
private fun ConfirmDialog(title: Int, body: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(body)) },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { onDismiss(); onConfirm() }) { Text(stringResource(R.string.action_confirm)) } },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private sealed interface SegEntry {
    data class Action(
        val icon: Int,
        val title: Int,
        val summary: String?,
        val onBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
        val onClick: () -> Unit,
    ) : SegEntry

    data class Toggle(
        val icon: Int,
        val title: Int,
        val summary: Int,
        val checked: Boolean,
        val onChange: (Boolean) -> Unit,
    ) : SegEntry
}

@Composable
private fun SegmentedSettingsColumn(entries: List<SegEntry>) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        entries.forEachIndexed { index, entry ->
            val shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = entries.size)
            when (entry) {
                is SegEntry.Action -> SegmentedListItem(
                    onClick = entry.onClick,
                    shapes = shapes,
                    colors = vibe.tube.ui.components.vibeSegmentedColors(),
                    modifier = Modifier
                        .heightIn(min = 68.dp)
                        .then(
                            if (entry.onBounds != null) {
                                Modifier.onGloballyPositioned { entry.onBounds.invoke(it.boundsInWindow()) }
                            } else Modifier,
                        ),
                    leadingContent = {
                        Surface(shape = CircleShape, color = cs.surfaceContainerHighest, modifier = Modifier.size(36.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                VIconImage(entry.icon, null, Modifier.size(19.dp), tint = cs.onSurfaceVariant)
                            }
                        }
                    },
                    supportingContent = entry.summary?.let { s ->
                        { Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                    trailingContent = {
                        VIconImage(VIcon.ChevronRight, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                    },
                ) {
                    Text(
                        stringResource(entry.title),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                is SegEntry.Toggle -> SegmentedListItem(
                    checked = entry.checked,
                    onCheckedChange = entry.onChange,
                    shapes = shapes,
                    colors = vibe.tube.ui.components.vibeSwitchRowColors(),
                    modifier = Modifier.heightIn(min = 68.dp),
                    leadingContent = {
                        Surface(
                            shape = CircleShape,
                            color = if (entry.checked) cs.primaryContainer else cs.surfaceContainerHighest,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                VIconImage(
                                    entry.icon,
                                    null,
                                    Modifier.size(19.dp),
                                    tint = if (entry.checked) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    supportingContent = {
                        Text(stringResource(entry.summary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = { Switch(checked = entry.checked, onCheckedChange = null) },
                ) {
                    Text(
                        stringResource(entry.title),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun themeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.System -> R.string.theme_system
        ThemeMode.Light -> R.string.theme_light
        ThemeMode.Dark -> R.string.theme_dark
        ThemeMode.Amoled -> R.string.theme_amoled
    },
)

@Composable
private fun qualityLabel(cap: QualityCap): String = when (cap) {
    QualityCap.Auto -> stringResource(R.string.quality_auto)
    else -> cap.label.orEmpty()
}

private fun languageLabel(code: String, systemLabel: String, display: Locale): String =
    if (code == AppSettings.SYSTEM) systemLabel
    else Locale.forLanguageTag(code).getDisplayLanguage(display).replaceFirstChar { it.titlecase(display) }

private fun regionLabel(code: String, systemLabel: String, display: Locale): String =
    if (code == AppSettings.SYSTEM) systemLabel else Locale.Builder().setRegion(code).build().getDisplayCountry(display)

private fun audioQualityLabel(q: vibe.tube.data.settings.AudioQuality): Int = when (q) {
    vibe.tube.data.settings.AudioQuality.Highest -> R.string.audio_high
    vibe.tube.data.settings.AudioQuality.Medium -> R.string.audio_medium
    vibe.tube.data.settings.AudioQuality.Lowest -> R.string.audio_low
}

private fun thumbnailQualityLabel(q: vibe.tube.data.settings.ThumbnailQuality): Int = when (q) {
    vibe.tube.data.settings.ThumbnailQuality.Highest -> R.string.thumbnail_highest
    vibe.tube.data.settings.ThumbnailQuality.Medium -> R.string.thumbnail_medium
    vibe.tube.data.settings.ThumbnailQuality.Low -> R.string.thumbnail_low
}

private enum class SettingsPage(val title: Int, val summary: Int) {
    Appearance(R.string.settings_section_appearance, R.string.settings_group_appearance_summary),
    Language(R.string.settings_section_language, R.string.settings_group_language_summary),
    Quality(R.string.settings_section_quality, R.string.settings_group_quality_summary),
    Playback(R.string.settings_section_playback, R.string.settings_group_playback_summary),
    Features(R.string.settings_section_features, R.string.settings_group_features_summary),
    Content(R.string.settings_section_content, R.string.settings_group_content_summary),
    Privacy(R.string.settings_section_privacy, R.string.settings_group_privacy_summary),
    Storage(R.string.settings_section_storage, R.string.settings_group_storage_summary),
    About(R.string.settings_section_about, R.string.settings_group_about_summary),
    ;

    val icon: Int get() = when (this) {
        Appearance -> VIcon.Palette
        Language -> VIcon.Language
        Quality -> VIcon.HighQuality
        Playback -> VIcon.PlayArrowFilled
        Features -> R.drawable.ic_sparkles
        Content -> VIcon.Notifications
        Privacy -> VIcon.PrivacyTip
        Storage -> VIcon.Storage
        About -> VIcon.Info
    }
}

/** Related groups share one card on the overview. */
private val SETTINGS_GROUPS = listOf(
    listOf(SettingsPage.Appearance, SettingsPage.Language),
    listOf(SettingsPage.Quality, SettingsPage.Playback, SettingsPage.Content),
    listOf(SettingsPage.Features),
    listOf(SettingsPage.Privacy, SettingsPage.Storage),
    listOf(SettingsPage.About),
)

@Composable
private fun SettingsGroupCard(pages: List<SettingsPage>, onOpen: (SettingsPage) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        pages.forEachIndexed { index, page ->
            val (badgeBg, badgeFg) = when (page) {
                SettingsPage.Appearance, SettingsPage.Language -> cs.primaryContainer to cs.onPrimaryContainer
                SettingsPage.Features -> cs.tertiaryContainer to cs.onTertiaryContainer
                SettingsPage.About -> cs.surfaceContainerHighest to cs.onSurfaceVariant
                else -> cs.secondaryContainer to cs.onSecondaryContainer
            }
            SegmentedListItem(
                onClick = { onOpen(page) },
                shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = pages.size),
                colors = vibe.tube.ui.components.vibeSegmentedColors(),
                modifier = Modifier.heightIn(min = 76.dp),
                leadingContent = {
                    Surface(shape = CircleShape, color = badgeBg, modifier = Modifier.size(40.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            VIconImage(page.icon, null, Modifier.size(20.dp), tint = badgeFg)
                        }
                    }
                },
                supportingContent = {
                    Text(stringResource(page.summary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                trailingContent = {
                    VIconImage(VIcon.ChevronRight, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                },
            ) {
                Text(
                    stringResource(page.title),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NoteText(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
    )
}
