package vibe.tube.feature

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import vibe.tube.data.ai.AiKeyStore
import vibe.tube.feature.settings.AiKeyEvent
import vibe.tube.feature.settings.AiKeyViewModel

/** The key dialog closes and says "configured" only on a save that just succeeded, exactly once. */
@OptIn(ExperimentalCoroutinesApi::class)
class AiKeyViewModelTest {
    private class FakeStore(var fail: Boolean = false, var key: String? = null) : AiKeyStore {
        var saves = 0
        override suspend fun hasKey() = key != null
        override suspend fun saveKey(value: String) { saves++; if (fail) throw java.io.IOException("disk"); key = value }
        override suspend fun forgetKey() { key = null }
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun aSuccessfulSaveIsAnnouncedOnceAndAReadKeyNeverIs() = runBlocking {
        val store = FakeStore(key = "already-there-key-1234567")
        val model = AiKeyViewModel(store)
        model.refresh()
        assertTrue(model.state.value.configured)
        // Reading an existing key (opening the screen, refreshing, rotating) is a state, not an event.
        assertNull(withTimeoutOrNull(100) { model.events.first() })
        model.save("AIzaSy-test-key-with-enough-length")
        assertEquals(AiKeyEvent.Saved, withTimeoutOrNull(1_000) { model.events.first() })
        assertNull("delivered once", withTimeoutOrNull(100) { model.events.first() })
        assertTrue(model.state.value.configured)
        assertFalse(model.state.value.busy)
    }

    @Test fun aFailedSaveReportsTheErrorAndAnnouncesNothing() = runBlocking {
        val store = FakeStore(fail = true)
        val model = AiKeyViewModel(store)
        model.save("AIzaSy-test-key-with-enough-length")
        assertNull(withTimeoutOrNull(100) { model.events.first() })
        assertTrue(model.state.value.failed)
        assertFalse(model.state.value.busy)
        assertFalse(model.state.value.configured)
    }

    @Test fun aSaveInProgressIgnoresASecondTap() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var saves = 0
        val store = object : AiKeyStore {
            var key: String? = null
            override suspend fun hasKey() = key != null
            override suspend fun saveKey(value: String) { saves++; gate.await(); key = value }
            override suspend fun forgetKey() { key = null }
        }
        val model = AiKeyViewModel(store)
        model.save("AIzaSy-test-key-with-enough-length")
        assertTrue(model.state.value.busy)
        model.save("AIzaSy-test-key-with-enough-length")
        gate.complete(Unit)
        assertEquals(AiKeyEvent.Saved, withTimeoutOrNull(1_000) { model.events.first() })
        assertEquals(1, saves)
    }
}
