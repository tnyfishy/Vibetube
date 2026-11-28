package vibe.tube.data.ai

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiAccessGateTest {
    @Test fun offBlocksRequestsBeforeExecutingAnyWork() = runTest {
        var called = false
        try { AiAccessGate(MutableStateFlow(false)).run { called = true; "cached or network" }; fail("Must be disabled") }
        catch (e: SummaryException) { assertEquals(SummaryFailure.Disabled, e.failure) }
        assertFalse(called)
    }
    @Test fun switchingOffCancelsInFlightAiWork() = runTest {
        val enabled = MutableStateFlow(true)
        val gate = AiAccessGate(enabled)
        var cancelled = false
        val result = async { runCatching { gate.run {
            try { awaitCancellation() } finally { cancelled = true }
        } } }
        runCurrent()
        enabled.value = false
        advanceUntilIdle()
        assertTrue(cancelled)
        assertEquals(SummaryFailure.Disabled, (result.await().exceptionOrNull() as SummaryException).failure)
    }
    @Test fun enabledReturnsTheResultWithoutReplayingTheRequest() = runTest {
        var calls = 0
        assertEquals("ok", AiAccessGate(MutableStateFlow(true)).run { calls++; "ok" })
        assertEquals(1, calls)
    }
}
