package vibe.tube.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vibe.tube.data.settings.ThemeMode
import vibe.tube.feature.search.SearchCapsule
import vibe.tube.ui.components.SearchHeaderRow
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeLightColorScheme
import vibe.tube.ui.theme.VibetubeTheme
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SearchHeaderGeometryTest {
    @get:Rule val rule = createComposeRule()

    private val capsule = VibeLightColorScheme.surfaceContainerHigh.toArgb()

    private fun bounds(bmp: Bitmap): IntArray {
        var minX = Int.MAX_VALUE
        var maxX = -1
        var minY = Int.MAX_VALUE
        var maxY = -1
        for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
            if (bmp.getPixel(x, y) == capsule) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return intArrayOf(minX, minY, maxX, maxY)
    }

    private fun shot(name: String, bmp: Bitmap) {
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun band(bmp: Bitmap, from: Int, to: Int): IntArray {
        val part = Bitmap.createBitmap(bmp, 0, from, bmp.width, to - from)
        return bounds(part)
    }

    /**
     * The search field grows out of the search that was tapped: at the start of the opening it is that 48 dp circle
     * (with no origin given, the circle at the field's end), and once open it fills the row.
     */
    @Test
    fun searchFieldGrowsFromTheTappedCircleToTheWholeRow() {
        val reveal = androidx.compose.runtime.mutableFloatStateOf(0f)
        rule.setContent {
            VibetubeTheme(ThemeMode.Light, dynamicColor = false) {
                Box(Modifier.fillMaxWidth().height(120.dp).background(MaterialTheme.colorScheme.surface)) {
                    SearchCapsule(
                        query = "",
                        onQueryChange = {},
                        onSearch = {},
                        onBack = {},
                        focus = FocusRequester(),
                        reveal = { reveal.floatValue },
                        modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.xs, bottom = Spacing.xs),
                    )
                }
            }
        }
        rule.waitForIdle()
        val closed = bounds(rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false))
        reveal.floatValue = 1f
        rule.waitForIdle()
        val open = bounds(rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false))
        val height = closed[3] - closed[1]
        assertTrue("starts as a circle: ${closed.toList()}", kotlin.math.abs((closed[2] - closed[0]) - height) <= 2)
        assertEquals("the circle sits at the field's end", open[2], closed[2])
        assertEquals("same height", open[3] - open[1], height)
        assertTrue("opens across the row: ${open.toList()}", open[2] - open[0] > 6 * height)
        // The row's left edge in px moves with UI_SCALE (≈48 px at 1.05, ≈45 px at 0.945).
        assertTrue("field starts at the row's left edge: ${open[0]}", open[0] in 42..50)
    }

    @Test
    fun externalQueryUpdateFromSuggestionDoesNotEchoOnQueryChange() {
        val query = androidx.compose.runtime.mutableStateOf("")
        var submitted: String? = null
        val echoed = mutableListOf<String>()
        rule.setContent {
            VibetubeTheme(ThemeMode.Light, dynamicColor = false) {
                Box(Modifier.fillMaxWidth().height(120.dp).background(MaterialTheme.colorScheme.surface)) {
                    SearchCapsule(
                        query = query.value,
                        onQueryChange = { echoed += it; query.value = it; submitted = null },
                        onSearch = {},
                        onBack = {},
                        focus = FocusRequester(),
                        reveal = { 1f },
                        modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.xs, bottom = Spacing.xs),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            query.value = "lofi hip hop"
            submitted = "lofi hip hop"
        }
        rule.waitForIdle()
        assertTrue("programmatic suggestion tap must not echo onQueryChange: $echoed", echoed.isEmpty())
        assertEquals("submitted search must remain active", "lofi hip hop", submitted)

        rule.runOnIdle {
            query.value = ""
            submitted = null
        }
        rule.waitForIdle()
        rule.runOnIdle {
            query.value = "nhạc chill"
            submitted = "nhạc chill"
        }
        rule.waitForIdle()
        assertTrue("second suggestion tap must not echo onQueryChange: $echoed", echoed.isEmpty())
        assertEquals("nhạc chill", submitted)
    }
}
