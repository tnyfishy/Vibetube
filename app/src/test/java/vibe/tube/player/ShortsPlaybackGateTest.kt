package vibe.tube.player

import org.junit.Assert.*
import org.junit.Test

class ShortsPlaybackGateTest {
    @Test fun outgoingLifecycleCannotResumeShortsAfterNavigation() {
        val gate = ShortsPlaybackGate()
        gate.tabActive = true; gate.resumed = true
        assertTrue(gate.canPlay)
        gate.tabActive = false
        assertFalse(gate.canPlay)
        // Navigation animations may deliver a stale resume before disposal.
        gate.resumed = true
        assertFalse(gate.canPlay)
        gate.resumed = false
        gate.tabActive = true
        assertFalse(gate.canPlay)
        gate.resumed = true
        assertTrue(gate.canPlay)
    }
    @Test fun backgroundedShortsDoNotPlayEvenWhenTheTabIsStillSelected() {
        val gate = ShortsPlaybackGate()
        gate.tabActive = true; gate.resumed = false
        assertFalse(gate.canPlay)
    }
}
