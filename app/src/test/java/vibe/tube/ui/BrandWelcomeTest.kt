package vibe.tube.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vibe.tube.feature.welcome.WelcomeScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class BrandWelcomeTest {
    @get:Rule val rule = createComposeRule()
    @Test fun controlsOnlyAppearAfterTheWordmarkFinishes() {
        var starts = 0
        rule.mainClock.autoAdvance = false
        rule.setContent { WelcomeScreen({ starts++ }, Modifier, true) }
        rule.onNodeWithContentDescription("Next").assertIsNotEnabled()
        rule.onNodeWithText("Skip").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1600)
        rule.onNodeWithText("Skip").assertIsDisplayed()
        rule.onNodeWithContentDescription("Next").assertIsDisplayed().performClick()
        rule.mainClock.advanceTimeBy(1500)
        // Next moves through the intro; only the final page's button enters the app.
        rule.onNodeWithText("No ads").assertIsDisplayed()
        assertEquals(0, starts)
    }

    @Test fun capturesWelcomeExpressiveVisuals() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            vibe.tube.ui.theme.VibetubeTheme(vibe.tube.data.settings.ThemeMode.Dark, false) {
                androidx.compose.runtime.CompositionLocalProvider(vibe.tube.ui.theme.LocalReducedMotion provides true) {
                    WelcomeScreen({}, Modifier, true)
                }
            }
        }
        rule.mainClock.advanceTimeBy(1200)
        val dir = java.io.File("build/screenshots").apply { mkdirs() }
        fun snap(name: String) {
            val bmp = rule.onNode(androidx.compose.ui.test.isRoot()).captureToImage().asAndroidBitmap()
            java.io.File(dir, name).outputStream().use {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        snap("welcome_brand_dark.png")
        rule.onNodeWithContentDescription("Next").performClick()
        rule.mainClock.advanceTimeBy(1200)
        snap("welcome_adfree_dark.png")
        rule.onNodeWithContentDescription("Next").performClick()
        rule.mainClock.advanceTimeBy(1200)
        snap("welcome_playback_dark.png")
    }
}
