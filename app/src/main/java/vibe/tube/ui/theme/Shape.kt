package vibe.tube.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val VibeShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    largeIncreased = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

object VibeShape {
    val thumbnail: Shape @Composable get() = MaterialTheme.shapes.large
    val card: Shape @Composable get() = MaterialTheme.shapes.largeIncreased
    val badge: Shape @Composable get() = MaterialTheme.shapes.small
    val chip: Shape @Composable get() = MaterialTheme.shapes.medium
    val miniPlayer: Shape = RoundedCornerShape(24.dp)
    val sheet: Shape @Composable get() = MaterialTheme.shapes.extraLarge
    val dialog: Shape @Composable get() = MaterialTheme.shapes.extraLarge
    /** Every dropdown and pop-up menu shares this one rounding. */
    val menu: Shape = RoundedCornerShape(22.dp)
    val avatar: Shape = CircleShape
    /** M3E geometric shapes (internally memoized by Material 3 `toShape()`). */
    val expressiveBadge: Shape @Composable get() = MaterialShapes.Cookie7Sided.toShape()
    val expressiveAvatar: Shape @Composable get() = MaterialShapes.Cookie9Sided.toShape()
    val expressiveSoftBurst: Shape @Composable get() = MaterialShapes.SoftBurst.toShape()
}
