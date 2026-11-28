package vibe.tube.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vibe.tube.ui.components.bouncyClickable
import vibe.tube.ui.theme.LocalReducedMotion

/**
 * A quick tap on a card still shows the whole press: it dips to its pressed size and then springs back, as one motion
 * (no timer holds it), and the click is delivered at once, so the player can grow out of the dipped thumbnail.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PressDipTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun aQuickTapDipsFullyThenSettles() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(200.dp).testTag("card").bouncyClickable(RoundedCornerShape(12.dp)) { clicks++ })
            }
        }
        val full = rule.onNodeWithTag("card").getBoundsInRoot().let { it.right - it.left }.value
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("card").performTouchInput { click() }
        assertEquals("delivered at once", 1, clicks)
        val widths = (0 until 40).map {
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("card").getBoundsInRoot().let { b -> b.right - b.left }.value
        }
        assertEquals("delivered at once", 1, clicks)
        val deepest = widths.min()
        assertTrue("dips to ~0.97: $deepest of $full", deepest <= full * 0.972f)
        assertTrue("settles back: ${widths.last()}", kotlin.math.abs(widths.last() - full) < 0.5f)
    }

    @Test
    fun holdingDipsImmediatelyAndStaysPressedUntilRelease() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(200.dp).testTag("card").bouncyClickable(RoundedCornerShape(12.dp)) { clicks++ })
            }
        }
        val card = rule.onNodeWithTag("card")
        val full = card.getBoundsInRoot().let { (it.right - it.left).value }
        rule.mainClock.autoAdvance = false
        card.performTouchInput { down(center) }
        val widths = (0 until 40).map {
            rule.mainClock.advanceTimeByFrame()
            card.getBoundsInRoot().let { (it.right - it.left).value }
        }
        assertTrue("moves on down: ${widths.take(5)}", widths.take(5).any { it < full * 0.99f })
        assertTrue("full dip without release", widths.min() <= full * 0.972f)
        assertEquals("stays dipped while held", full * 0.97f, widths.last(), 0.1f)
        assertEquals("holding does not click", 0, clicks)
        card.performTouchInput { up() }
        val releaseWidths = (0 until 40).map {
            rule.mainClock.advanceTimeByFrame()
            card.getBoundsInRoot().let { (it.right - it.left).value }
        }
        assertTrue("rebounds after release", releaseWidths.max() > full)
        assertEquals("returns to rest", full, releaseWidths.last(), 0.5f)
        rule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun cancellingReturnsToRestWithoutClicking() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(200.dp).testTag("card").bouncyClickable(RoundedCornerShape(12.dp)) { clicks++ })
            }
        }
        val card = rule.onNodeWithTag("card")
        val full = card.getBoundsInRoot().let { (it.right - it.left).value }
        rule.mainClock.autoAdvance = false
        card.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(48)
        card.performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(640)
        assertEquals(full, card.getBoundsInRoot().let { (it.right - it.left).value }, 0.5f)
        assertEquals(0, clicks)
    }

    @Test
    fun reducedMotionKeepsTheButtonStillAndClickable() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    Box(Modifier.size(200.dp).testTag("card").bouncyClickable(RoundedCornerShape(12.dp)) { clicks++ })
                }
            }
        }
        val card = rule.onNodeWithTag("card")
        val full = card.getBoundsInRoot().let { (it.right - it.left).value }
        rule.mainClock.autoAdvance = false
        card.performTouchInput { down(center) }
        repeat(12) {
            rule.mainClock.advanceTimeByFrame()
            assertEquals(full, card.getBoundsInRoot().let { (it.right - it.left).value }, 0.01f)
        }
        card.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, clicks)
    }
}
