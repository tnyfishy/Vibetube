package vibe.tube

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import vibe.tube.data.settings.AppSettings
import vibe.tube.data.settings.SettingsRepository
import vibe.tube.data.settings.ThemeMode
import vibe.tube.feature.AppRoot
import vibe.tube.feature.AppViewModel
import vibe.tube.player.PlayerController
import vibe.tube.ui.theme.FontStyleSettings
import vibe.tube.ui.theme.VibetubeTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var controller: PlayerController
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var uiEvents: vibe.tube.feature.common.UiEvents
    @Inject lateinit var newVideoPoller: vibe.tube.notifications.NewVideoPoller
    @Inject lateinit var updatePoller: vibe.tube.update.UpdatePoller
    @Inject lateinit var updateNotifier: vibe.tube.update.UpdateNotifier
    @Inject lateinit var youtubeResume: vibe.tube.data.repo.YouTubeResume

    private var systemDark by mutableStateOf(false)

    private fun readSystemDark(config: Configuration = resources.configuration): Boolean {
        val mask = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return when (mask) {
            Configuration.UI_MODE_NIGHT_YES -> true
            Configuration.UI_MODE_NIGHT_NO -> false
            else -> (application.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }

    override fun onStart() {
        super.onStart()
        systemDark = readSystemDark()
        // Back in front: whatever was watched elsewhere since leads the mini player.
        youtubeResume.refresh(maxAgeMs = 15_000L)
    }

    override fun onResume() {
        super.onResume()
        systemDark = readSystemDark()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) systemDark = readSystemDark()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bootTheme = SettingsRepository.readBootTheme(this)
        systemDark = readSystemDark()
        when (bootTheme) {
            ThemeMode.Amoled -> window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            ThemeMode.Dark -> window.setBackgroundDrawable(ColorDrawable(0xFF141218.toInt()))
            ThemeMode.Light -> window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
            ThemeMode.System -> Unit
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        preferHighestRefreshRate()

        if (savedInstanceState == null) handleIntent(intent)
        lifecycleScope.launch {
            settingsRepository.settings.map { it.uiLanguage }.distinctUntilChanged().collect { language ->
                val wanted = if (language == AppSettings.SYSTEM) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(language)
                if (AppCompatDelegate.getApplicationLocales() != wanted) AppCompatDelegate.setApplicationLocales(wanted)
            }
        }
        lifecycleScope.launch {
            settingsRepository.settings.map { it.notifyNewVideos }.distinctUntilChanged().collect { newVideoPoller.sync(it) }
        }
        updatePoller.schedule()
        if (savedInstanceState == null) lifecycleScope.launch {
            // While the app is open, a new release shows as a snackbar instead of a system notification.
            val manifest = updateNotifier.unannounced(vibe.tube.update.UpdateNotifier.MIN_FOREGROUND_INTERVAL) ?: return@launch
            uiEvents.post(
                vibe.tube.feature.common.UiMessage(
                    R.string.update_available_message,
                    listOf(manifest.versionName),
                    actionResId = R.string.update_view,
                    onAction = uiEvents::requestOpenUpdate,
                ),
            )
        }
        lifecycleScope.launch {
            controller.state.map { it.fullscreen && it.visible && it.expanded }.distinctUntilChanged().collect { applyFullscreen(it) }
        }
        lifecycleScope.launch {
            controller.state.map { it.isPlaying && it.visible && it.expanded }.distinctUntilChanged().collect { updatePipParams(it) }
        }

        setContent {
            val appViewModel: AppViewModel = hiltViewModel()
            val settings by appViewModel.settings.collectAsStateWithLifecycle()
            androidx.compose.runtime.SideEffect {
                vibe.tube.ui.components.ThumbnailPreference.quality = settings.thumbnailQuality
            }
            val playerVisible by remember { controller.state.map { it.visible && !it.staged }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) lifecycleScope.launch { settingsRepository.update { it.copy(notifyNewVideos = true) } }
            }
            var notificationPrompted by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
            LaunchedEffect(playerVisible) {
                if (playerVisible && !notificationPrompted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPrompted = true
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            val fontStyle = remember(settings.font, settings.fontWeightOffset, settings.fontWidth, settings.fontRoundness, settings.fontSlant) {
                FontStyleSettings(settings.font, settings.fontWeightOffset, settings.fontWidth, settings.fontRoundness, settings.fontSlant)
            }
            VibetubeTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
                palette = settings.palette,
                fontStyle = fontStyle,
                displayScale = settings.displayScale,
                textScale = settings.textScale,
                systemDarkOverride = systemDark,
            ) {
                AppRoot(onEnterPip = if (supportsPip()) ::enterPip else null)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_VIEW) {
            vibe.tube.youtube.model.NotificationTarget.fromUrl(intent.dataString)?.let {
                uiEvents.requestOpenTarget(vibe.tube.feature.common.UiEvents.OpenTarget(it))
                intent.action = null
            }
            return
        }

        if (intent?.action == vibe.tube.download.DownloadService.ACTION_OPEN_DOWNLOADS) {
            intent.action = null
            uiEvents.requestOpenDownloads()
        } else if (intent?.action == vibe.tube.update.UpdateNotifier.ACTION_OPEN_UPDATE) {
            intent.action = null
            uiEvents.requestOpenUpdate()
        } else if (intent?.action == vibe.tube.notifications.NewVideoNotifier.ACTION_OPEN_NOTIFICATIONS) {
            intent.action = null
            uiEvents.requestOpenNotifications()
        } else if (intent?.action == vibe.tube.notifications.NewVideoNotifier.ACTION_OPEN_TARGET) {
            
            intent.action = null
            val target = vibe.tube.youtube.model.NotificationTarget.fromUrl(intent.dataString)
            if (target != null) {
                val safeTitle = intent.getStringExtra(vibe.tube.notifications.NewVideoNotifier.EXTRA_TITLE)
                    ?.trim()?.take(200)?.ifEmpty { null }
                val rawThumb = intent.getStringExtra(vibe.tube.notifications.NewVideoNotifier.EXTRA_THUMBNAIL)
                val safeThumb = rawThumb?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length <= 2048 }
                uiEvents.requestOpenTarget(
                    vibe.tube.feature.common.UiEvents.OpenTarget(
                        target,
                        title = safeTitle,
                        thumbnail = safeThumb,
                    ),
                )
            } else {
                uiEvents.requestOpenNotifications()
            }
        }
    }

    private fun preferHighestRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
            val currentMode = activeDisplay?.mode ?: return
            val fastest = activeDisplay.supportedModes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: return
            if (fastest.refreshRate > currentMode.refreshRate) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = fastest.modeId
                    preferredRefreshRate = fastest.refreshRate
                }
            } else if (fastest.refreshRate >= 90f) {
                window.attributes = window.attributes.apply {
                    preferredRefreshRate = fastest.refreshRate
                }
            }
        }
    }

    private fun supportsPip(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(true)
        return builder.build()
    }

    private fun updatePipParams(playing: Boolean) {
        if (!supportsPip()) return
        runCatching { setPictureInPictureParams(pipParams(playing && !settingsRepository.latest.value.listenOnly && settingsRepository.latest.value.pictureInPicture)) }
    }

    private fun enterPip() {
        if (supportsPip()) runCatching { enterPictureInPictureMode(pipParams(true)) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val s = controller.state.value
        if (s.visible && s.expanded && s.isPlaying && !settingsRepository.latest.value.listenOnly && settingsRepository.latest.value.pictureInPicture) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        controller.setInPip(isInPictureInPictureMode)
    }

    private var portraitHold: android.view.OrientationEventListener? = null

    private fun autoRotateEnabled(): Boolean =
        runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrDefault(false)

    // With auto-rotate on, releasing to UNSPECIFIED while the device is still held sideways keeps the
    // window landscape, so the player keeps rendering as fullscreen and exit never happens. Pin portrait
    // until the device is physically upright again, then hand orientation back to the sensor.
    private fun holdPortraitUntilUpright() {
        releasePortraitHold()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val listener = object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                if (degrees <= 25 || degrees >= 335) {
                    releasePortraitHold()
                    if (!controller.state.value.fullscreen) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
        if (listener.canDetectOrientation()) {
            portraitHold = listener
            listener.enable()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun releasePortraitHold() {
        portraitHold?.disable()
        portraitHold = null
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        systemDark = readSystemDark(newConfig)
        // Rotating a phone to landscape while the player is open enters real fullscreen so the
        // system bars are hidden and the exit controls are wired to an actual fullscreen state.
        val s = controller.state.value
        if (newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            newConfig.screenHeightDp < 480 && portraitHold == null && autoRotateEnabled() &&
            s.visible && s.expanded && !s.fullscreen && !s.inPip
        ) controller.setFullscreen(true)
    }

    override fun onDestroy() {
        releasePortraitHold()
        super.onDestroy()
    }

    private var wasFullscreen = false

    private fun applyFullscreen(fullscreen: Boolean) {
        val leaving = wasFullscreen && !fullscreen
        wasFullscreen = fullscreen
        // Entering and leaving fullscreen turns the screen; a cross-fade between the two layouts reads as one smooth
        // change, where the default rotation spins a snapshot of the old layout and then jumps to the new one.
        window.attributes = window.attributes.apply {
            rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_CROSSFADE
        }
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        if (fullscreen) {
            releasePortraitHold()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
            val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            if (leaving && autoRotateEnabled() && (landscape || requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) && !isInPictureInPictureMode) {
                holdPortraitUntilUpright()
            } else {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}
