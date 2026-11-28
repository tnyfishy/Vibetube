package vibe.tube.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Uniform segmented shapes for VibeTube option groups: outer corners use [outerRadius] (20.dp),
 * inner joints use [innerRadius] (4.dp), and selected/checked states keep the exact same aligned
 * geometry instead of morphing into a protruding 50% pill next to rectangular neighbors.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun vibeSegmentedShapes(
    index: Int,
    count: Int,
    outerRadius: Dp = 20.dp,
    innerRadius: Dp = 4.dp,
): ListItemShapes {
    val base = when {
        count <= 1 -> RoundedCornerShape(outerRadius)
        index == 0 -> RoundedCornerShape(topStart = outerRadius, topEnd = outerRadius, bottomStart = innerRadius, bottomEnd = innerRadius)
        index == count - 1 -> RoundedCornerShape(topStart = innerRadius, topEnd = innerRadius, bottomStart = outerRadius, bottomEnd = outerRadius)
        else -> RoundedCornerShape(innerRadius)
    }
    return ListItemDefaults.shapes(
        shape = base,
        selectedShape = base,
        pressedShape = RoundedCornerShape(12.dp),
    )
}

/**
 * SegmentedListItem colors tuned for VibeTube's `surface` canvas: uses `surfaceContainer`
 * (instead of M3's default `surfaceContainerLowest`, which blends into light white and AMOLED black)
 * so grouped items always display crisp M3 Expressive surface depth and 2dp seams.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun vibeSegmentedColors(
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    selectedContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = containerColor,
    selectedContainerColor = selectedContainerColor,
)

/**
 * Switch/toggle row colors: keeps the same neutral container color whether ON or OFF so active
 * switch rows align seamlessly with adjacent action rows while the M3 Switch carries the state.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun vibeSwitchRowColors(
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = containerColor,
    selectedContainerColor = containerColor,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberVibeBottomSheetState(skipPartiallyExpanded: Boolean = true): SheetState =
    rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = if (skipPartiallyExpanded) {
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        } else {
            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
        },
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VibeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val coerced = value.coerceIn(valueRange)
    val state = remember(steps, valueRange) {
        SliderState(value = coerced, steps = steps, trackRange = valueRange)
    }
    LaunchedEffect(coerced, state) {
        if (!state.isDragging && state.value != coerced) {
            state.value = coerced
        }
    }
    Slider(
        state = state,
        onValueChange = { next ->
            state.value = next
            onValueChange(next)
        },
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VibeRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val start = value.start.coerceIn(valueRange)
    val end = value.endInclusive.coerceIn(start..valueRange.endInclusive)
    val state = remember(steps, valueRange) {
        RangeSliderState(startValue = start, endValue = end, steps = steps, trackRange = valueRange)
    }
    LaunchedEffect(start, end, state) {
        if (state.startValue != start) state.startValue = start
        if (state.endValue != end) state.endValue = end
    }
    RangeSlider(
        state = state,
        onValueChange = { next ->
            state.startValue = next.start
            state.endValue = next.endInclusive
            onValueChange(next)
        },
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
    )
}
