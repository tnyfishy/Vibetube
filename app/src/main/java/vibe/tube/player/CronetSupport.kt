@file:OptIn(UnstableApi::class)

package vibe.tube.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.datasource.cronet.CronetUtil
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.google.android.gms.net.CronetProviderInstaller
import okhttp3.OkHttpClient
import org.chromium.net.CronetEngine
import org.chromium.net.CronetProvider
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Provides HTTP/2 + QUIC [CronetDataSource.Factory] instances backed by Play Services / system Cronet,
 * falling back seamlessly to [OkHttpDataSource.Factory] when Cronet is unavailable or fails mid-request.
 */
class CronetDataSourceProvider(
    private val engineProvider: () -> CronetEngine? = { CronetSupport.engineOrNull() },
    private val executor: Executor = CronetSupport.executor,
) {
    fun createFactory(
        http: OkHttpClient,
        userAgent: String,
        headers: Map<String, String>,
    ): HttpDataSource.Factory {
        val okHttpFactory = OkHttpDataSource.Factory(http)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
        val engine = engineProvider() ?: return okHttpFactory
        return CronetDataSource.Factory(engine, executor)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
            .setConnectionTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setResetTimeoutOnRedirects(true)
            .setFallbackFactory(okHttpFactory)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
    }
}

object CronetSupport {
    private val engineRef = AtomicReference<CronetEngine?>(null)
    private val initStarted = AtomicBoolean(false)
    private val threadIds = AtomicInteger(1)

    val executor: Executor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "vibetube-cronet-${threadIds.getAndIncrement()}").apply { isDaemon = true }
    }

    val provider: CronetDataSourceProvider = CronetDataSourceProvider()

    fun engineOrNull(): CronetEngine? = engineRef.get()

    fun initAsync(context: Context) {
        if (engineRef.get() != null || !initStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        executor.execute {
            val installAttempted = runCatching {
                CronetProviderInstaller.installProvider(appContext)
                    .addOnCompleteListener(executor) { buildAndStoreEngine(appContext) }
            }.isSuccess
            if (!installAttempted) buildAndStoreEngine(appContext)
        }
    }

    private fun buildAndStoreEngine(context: Context) {
        if (engineRef.get() != null) return
        val built = buildQuicEngine(context)
            ?: runCatching { CronetUtil.buildCronetEngine(context, null, true) }.getOrNull()
            ?: return
        if (!engineRef.compareAndSet(null, built)) {
            runCatching { built.shutdown() }
        }
    }

    private fun buildQuicEngine(context: Context): CronetEngine? {
        val providers = runCatching { CronetProvider.getAllProviders(context) }.getOrNull().orEmpty()
            .filter { it.isEnabled && it.name != CronetProvider.PROVIDER_NAME_FALLBACK }
            .sortedByDescending { it.name.contains("Google-Play-Services", ignoreCase = true) }
        val storageDir = runCatching {
            File(context.cacheDir, "cronet_quic").apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() }
        }.getOrNull()
        for (provider in providers) {
            val engine = buildFromProvider(provider, storageDir) ?: buildFromProvider(provider, null)
            if (engine != null) {
                Log.d(TAG, "Cronet initialized via ${provider.name} (${provider.version}) quicCache=${storageDir != null}")
                return engine
            }
        }
        return null
    }

    private fun buildFromProvider(provider: CronetProvider, storageDir: File?): CronetEngine? = runCatching {
        val builder = provider.createBuilder()
            .enableQuic(true)
            .enableHttp2(true)
            .enableBrotli(true)
        for (host in QUIC_HINT_HOSTS) {
            builder.addQuicHint(host, 443, 443)
        }
        if (storageDir != null) {
            builder.setStoragePath(storageDir.absolutePath)
                .enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK_NO_HTTP, QUIC_CACHE_BYTES)
        }
        builder.build()
    }.getOrNull()

    private const val TAG = "CronetSupport"
    private const val QUIC_CACHE_BYTES = 1024L * 1024L
    private val QUIC_HINT_HOSTS = listOf(
        "googlevideo.com",
        "www.youtube.com",
        "m.youtube.com",
        "youtubei.googleapis.com",
        "i.ytimg.com",
    )
}
