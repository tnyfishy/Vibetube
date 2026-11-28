package vibe.tube

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import vibe.tube.account.SessionManager
import vibe.tube.core.ApplicationScope
import vibe.tube.data.repo.FeedCache
import vibe.tube.data.settings.SettingsRepository
import vibe.tube.data.settings.ThemeMode
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class VibetubeApp : Application(), SingletonImageLoader.Factory {

    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var feedCache: FeedCache
    @Inject lateinit var okHttp: OkHttpClient
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // Always keep AppCompat on FOLLOW_SYSTEM so AppCompatDelegate never overrides Android's live
        // Configuration.uiMode when the user switches ThemeMode to System or toggles OS dark mode.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        runBlocking { settings.prime() }
        sessionManager.restore()
        if (!"robolectric".equals(android.os.Build.FINGERPRINT, ignoreCase = true)) {
            vibe.tube.player.PlayerCache.openAsync(this)
            vibe.tube.player.CronetSupport.initAsync(this)
            vibe.tube.player.PlayerEngine.warmCodecsAsync()
        }
        appScope.launch {
            feedCache.purgeOlderThan(System.currentTimeMillis() - CACHE_RETENTION_MS)
            if (sessionManager.currentSession() != null) sessionManager.verifyActive(force = false)
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttp }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.30)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(128L * 1024 * 1024)
                    .build()
            }
            .crossfade(100)
            .build()

    private companion object {
        const val CACHE_RETENTION_MS = 7L * 24 * 60 * 60 * 1000
    }
}
