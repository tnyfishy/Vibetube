package vibe.tube.ui

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vibe.tube.ui.components.dominantColor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArtworkColorTest {
    private fun rgb(r: Int, g: Int, b: Int) = android.graphics.Color.rgb(r, g, b)

    @Test fun theVividHueWinsOverAWashOfGrey() {
        val pixels = IntArray(100) { if (it < 30) rgb(220, 40, 40) else rgb(128, 128, 128) }
        val c = dominantColor(pixels)
        assertTrue(android.graphics.Color.red(c) > 180 && android.graphics.Color.green(c) < 80)
    }

    @Test fun aGreyscaleCoverGivesItsAverageRatherThanAnInventedHue() {
        val c = dominantColor(IntArray(64) { if (it % 2 == 0) rgb(40, 40, 40) else rgb(200, 200, 200) })
        assertEquals(android.graphics.Color.red(c), android.graphics.Color.green(c))
        assertEquals(android.graphics.Color.green(c), android.graphics.Color.blue(c))
    }

    @Test fun anArtworkSchemeKeepsTextReadableInLightAndDark() {
        for (dark in listOf(false, true)) {
            val s = vibe.tube.ui.theme.seedScheme(androidx.compose.ui.graphics.Color(0xFF1E88E5), dark)
            val contrast = (maxOf(s.onSurface.luminance(), s.surface.luminance()) + 0.05f) / (minOf(s.onSurface.luminance(), s.surface.luminance()) + 0.05f)
            assertTrue("contrast $contrast", contrast >= 4.5f)
            val onPrimary = (maxOf(s.onPrimary.luminance(), s.primary.luminance()) + 0.05f) / (minOf(s.onPrimary.luminance(), s.primary.luminance()) + 0.05f)
            assertTrue("button contrast $onPrimary", onPrimary >= 3f)
        }
    }
}
