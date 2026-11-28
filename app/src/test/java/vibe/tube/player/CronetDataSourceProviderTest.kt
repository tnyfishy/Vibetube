package vibe.tube.player

import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import org.chromium.net.BidirectionalStream
import org.chromium.net.CronetEngine
import org.chromium.net.UrlRequest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandlerFactory
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CronetDataSourceProviderTest {

    @Test
    fun returnsOkHttpFactoryWhenCronetEngineUnavailable() {
        val provider = CronetDataSourceProvider(engineProvider = { null })
        val source = provider.createFactory(OkHttpClient(), "ua", mapOf("Referer" to "https://www.youtube.com/"))
            .createDataSource()
        assertTrue(source is OkHttpDataSource)
    }

    @Test
    fun returnsCronetDataSourceWhenCronetEngineIsAvailable() {
        val fakeEngine = object : CronetEngine() {
            override fun getVersionString(): String = "fake"
            override fun shutdown() = Unit
            override fun startNetLogToFile(fileName: String?, logAll: Boolean) = Unit
            override fun stopNetLog() = Unit
            override fun getGlobalMetricsDeltas(): ByteArray = ByteArray(0)
            override fun openConnection(url: URL?): URLConnection = throw UnsupportedOperationException()
            override fun createURLStreamHandlerFactory(): URLStreamHandlerFactory = throw UnsupportedOperationException()
            override fun newUrlRequestBuilder(url: String?, callback: UrlRequest.Callback?, executor: Executor?): UrlRequest.Builder =
                throw UnsupportedOperationException()
        }
        val provider = CronetDataSourceProvider(engineProvider = { fakeEngine })
        val source = provider.createFactory(OkHttpClient(), "ua", mapOf("Referer" to "https://www.youtube.com/"))
            .createDataSource()
        assertTrue(source is CronetDataSource)
    }
}
