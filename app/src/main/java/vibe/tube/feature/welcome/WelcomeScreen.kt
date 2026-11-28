@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package vibe.tube.feature.welcome

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.MutableCubic
import androidx.graphics.shapes.RoundedPolygon
import kotlinx.coroutines.launch
import vibe.tube.R
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.WordmarkRed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

private const val REVEAL_START = -0.25f

private enum class Page { Brand, AdFree, Playback, Background, Offline, Privacy, Setup, Done }

private val Pages = Page.entries

/** Single clean morphing hero per page (all radial-symmetric MaterialShapes for silky morphs). Setup shrinks it away. */
private class HeroSpec(val polygon: RoundedPolygon, val icon: Int, val tone: Int)

private data class FeatureChipSpec(val icon: Int, val labelRes: Int)

private fun heroFor(page: Page): HeroSpec? = when (page) {
    Page.Setup -> null
    Page.Brand -> HeroSpec(MaterialShapes.Cookie9Sided, VIcon.PlayArrowFilled, 3)
    Page.AdFree -> HeroSpec(MaterialShapes.SoftBurst, VIcon.VerifiedFilled, 0)
    Page.Playback -> HeroSpec(MaterialShapes.Sunny, VIcon.Speed, 2)
    Page.Background -> HeroSpec(MaterialShapes.Clover4Leaf, VIcon.PictureInPicture, 1)
    Page.Offline -> HeroSpec(MaterialShapes.Cookie6Sided, VIcon.Download, 0)
    Page.Privacy -> HeroSpec(MaterialShapes.Cookie7Sided, VIcon.Shield, 2)
    Page.Done -> HeroSpec(MaterialShapes.Cookie12Sided, VIcon.Check, 0)
}

private val HeroArea = 252.dp

@Composable
fun WelcomeScreen(onStart: () -> Unit, buttonModifier: Modifier, enabled: Boolean) {
    var ready by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { Pages.size }
    val scope = rememberCoroutineScope()
    val reduced = vibe.tube.ui.theme.LocalReducedMotion.current
    val cs = MaterialTheme.colorScheme
    val background = cs.surface
    val foreground = cs.onSurface
    val exit = LocalWelcomeExit.current
    // Stable lambda: read only inside draw/graphicsLayer phases so swiping never recomposes the screen.
    val position: () -> Float = remember(pager) { { pager.currentPage + pager.currentPageOffsetFraction } }
    val last = Pages.lastIndex
    val motion = MaterialTheme.motionScheme
    val pageSpec = motion.slowSpatialSpec<Float>()

    fun goTo(page: Int) {
        val clamped = page.coerceIn(0, last)
        scope.launch {
            if (reduced) pager.scrollToPage(clamped) else pager.animateScrollToPage(clamped, animationSpec = pageSpec)
        }
    }

    val canGoBack by remember(pager) { derivedStateOf { pager.currentPage > 0 } }
    BackHandler(enabled = enabled && canGoBack) { goTo(pager.currentPage - 1) }

    Box(Modifier.fillMaxSize().drawBehind { drawRect(background.copy(alpha = 1f - (exit?.invoke() ?: 0f))) }) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = (exit?.invoke() ?: 0f).coerceIn(0f, 1f)
                val s = 1f - .1f * p
                scaleX = s
                scaleY = s
                alpha = (1f - p * 1.6f).coerceIn(0f, 1f)
            },
        ) {
            val nonSetupVisibility: () -> Float = remember(position) { { abs(position() - Page.Setup.ordinal).coerceIn(0f, 1f) } }
            WelcomeShapes(position = position)
            FloatingShapes(position, visibility = nonSetupVisibility)
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                WelcomeTopBar(
                    pager = pager,
                    position = position,
                    ready = ready,
                    enabled = enabled,
                    last = last,
                    onSkip = { goTo(last) },
                )

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    HorizontalPager(
                        state = pager,
                        userScrollEnabled = enabled && ready,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val offset: () -> Float = remember(position, index) { { position() - index } }
                        when (Pages[index]) {
                            Page.Brand -> BrandIntro(enabled, ready, foreground, offset) { ready = true }
                            Page.AdFree -> IntroText(
                                tag = R.string.welcome_tag_adfree,
                                title = R.string.welcome_title_adfree,
                                body = R.string.welcome_body_adfree,
                                tone = 0,
                                chips = listOf(
                                    FeatureChipSpec(VIcon.PlayArrowFilled, R.string.welcome_chip_instant),
                                    FeatureChipSpec(VIcon.CheckCircle, R.string.welcome_chip_clean_feed),
                                ),
                                color = foreground,
                                offset = offset,
                            )
                            Page.Playback -> IntroText(
                                tag = R.string.welcome_tag_playback,
                                title = R.string.welcome_title_2,
                                body = R.string.welcome_body_2,
                                tone = 2,
                                chips = listOf(
                                    FeatureChipSpec(VIcon.Speed, R.string.welcome_chip_speed_pitch),
                                    FeatureChipSpec(VIcon.Subtitles, R.string.welcome_chip_ai_subs),
                                    FeatureChipSpec(VIcon.Bedtime, R.string.welcome_chip_sleep),
                                ),
                                color = foreground,
                                offset = offset,
                            )
                            Page.Background -> IntroText(
                                tag = R.string.welcome_tag_background,
                                title = R.string.welcome_title_background,
                                body = R.string.welcome_body_background,
                                tone = 1,
                                chips = listOf(
                                    FeatureChipSpec(VIcon.Headphones, R.string.welcome_chip_bg_audio),
                                    FeatureChipSpec(VIcon.PictureInPicture, R.string.welcome_chip_pip),
                                ),
                                color = foreground,
                                offset = offset,
                            )
                            Page.Offline -> IntroText(
                                tag = R.string.welcome_tag_offline,
                                title = R.string.welcome_title_3,
                                body = R.string.welcome_body_3,
                                tone = 0,
                                chips = listOf(
                                    FeatureChipSpec(VIcon.HighQuality, R.string.welcome_chip_video_dl),
                                    FeatureChipSpec(VIcon.MusicNote, R.string.welcome_chip_audio_dl),
                                ),
                                color = foreground,
                                offset = offset,
                            )
                            Page.Privacy -> IntroText(
                                tag = R.string.welcome_tag_privacy,
                                title = R.string.welcome_title_privacy,
                                body = R.string.welcome_body_privacy,
                                tone = 2,
                                chips = listOf(
                                    FeatureChipSpec(VIcon.VisibilityOff, R.string.welcome_chip_hide_ch),
                                    FeatureChipSpec(VIcon.History, R.string.welcome_chip_local_hist),
                                ),
                                color = foreground,
                                offset = offset,
                            )
                            Page.Setup -> SetupChoices(foreground, Modifier.fillMaxSize().parallax(offset, .28f))
                            Page.Done -> IntroText(
                                tag = R.string.welcome_tag_done,
                                title = R.string.setup_done_title,
                                body = R.string.setup_done_body,
                                tone = 0,
                                chips = emptyList(),
                                color = foreground,
                                offset = offset,
                            )
                        }
                    }
                    HeroMorph(
                        position = position,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp).size(204.dp),
                    )
                }

                WelcomeBottomBar(
                    pager = pager,
                    position = position,
                    foreground = foreground,
                    ready = ready,
                    enabled = enabled,
                    last = last,
                    buttonModifier = buttonModifier,
                    onGoTo = ::goTo,
                    onStart = onStart,
                )
            }
        }
    }
}

@Composable
private fun WelcomeTopBar(
    pager: PagerState,
    position: () -> Float,
    ready: Boolean,
    enabled: Boolean,
    last: Int,
    onSkip: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val targetPage by remember(pager) { derivedStateOf { pager.targetPage } }
    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp)) {
        androidx.compose.animation.AnimatedVisibility(
            visible = ready && targetPage > 0,
            modifier = Modifier.align(Alignment.CenterStart),
            enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = .88f),
            exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = .88f),
        ) {
            Surface(
                shape = CircleShape,
                color = cs.surfaceContainerHigh,
                contentColor = cs.onSurfaceVariant,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.welcome_step_of, targetPage + 1, Pages.size),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    // Pure draw-phase pill progress track: zero layout thrash during swipes.
                    val trackColor = cs.outlineVariant.copy(alpha = 0.5f)
                    val activeColor = cs.primary
                    Box(
                        Modifier
                            .width(42.dp)
                            .height(5.dp)
                            .drawBehind {
                                val r = CornerRadius(size.height / 2f)
                                drawRoundRect(trackColor, cornerRadius = r)
                                val frac = ((position() + 1f) / Pages.size).coerceIn(0f, 1f)
                                drawRoundRect(
                                    activeColor,
                                    size = Size(size.width * frac, size.height),
                                    cornerRadius = r,
                                )
                            },
                    )
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = ready && targetPage < last,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = .85f),
            exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = .85f),
        ) {
            TextButton(
                onClick = onSkip,
                enabled = enabled,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.textButtonColors(contentColor = cs.onSurfaceVariant),
            ) {
                Text(
                    stringResource(R.string.welcome_skip),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            }
        }
    }
}

@Composable
private fun WelcomeBottomBar(
    pager: PagerState,
    position: () -> Float,
    foreground: Color,
    ready: Boolean,
    enabled: Boolean,
    last: Int,
    buttonModifier: Modifier,
    onGoTo: (Int) -> Unit,
    onStart: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val controls = androidx.compose.animation.core.animateFloatAsState(if (ready) 1f else 0f, motion.slowEffectsSpec(), label = "controls")
    val controlsRise = androidx.compose.animation.core.animateFloatAsState(if (ready) 1f else 0f, motion.slowSpatialSpec(), label = "controlsRise")
    val targetPage by remember(pager) { derivedStateOf { pager.targetPage } }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 18.dp)
            .height(64.dp)
            .graphicsLayer {
                alpha = controls.value
                translationY = (1f - controlsRise.value) * 24.dp.toPx()
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageDots(
            count = Pages.size,
            position = position,
            color = foreground,
            enabled = enabled && ready,
            onSelect = onGoTo,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = ready && targetPage > 0,
                enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f),
                exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.7f),
            ) {
                FilledTonalIconButton(
                    onClick = { onGoTo(pager.currentPage - 1) },
                    enabled = enabled && ready,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(52.dp),
                ) {
                    VIconImage(
                        VIcon.ArrowBack,
                        stringResource(R.string.welcome_back),
                        Modifier.size(22.dp),
                    )
                }
            }
            NextButton(
                isLast = targetPage == last,
                position = position,
                enabled = enabled && ready,
                modifier = buttonModifier,
                onClick = { if (pager.currentPage == last) onStart() else onGoTo(pager.currentPage + 1) },
            )
        }
    }
}

/** Content trails the pager by [amount] of its travel and fades as it leaves, so pages slide in layers. */
private fun Modifier.parallax(offset: () -> Float, amount: Float) = graphicsLayer {
    val o = offset()
    translationX = o * size.width * amount
    alpha = (1f - abs(o) * 1.4f).coerceIn(0f, 1f)
    val s = 1f - .05f * abs(o).coerceAtMost(1f)
    scaleX = s
    scaleY = s
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntroText(
    tag: Int,
    title: Int,
    body: Int,
    tone: Int,
    chips: List<FeatureChipSpec>,
    color: Color,
    offset: () -> Float,
) {
    val cs = MaterialTheme.colorScheme
    val tagBg = when (tone) {
        1 -> cs.secondaryContainer
        2 -> cs.tertiaryContainer
        else -> cs.primaryContainer
    }
    val tagFg = when (tone) {
        1 -> cs.onSecondaryContainer
        2 -> cs.onTertiaryContainer
        else -> cs.onPrimaryContainer
    }
    Column(
        Modifier.fillMaxSize().padding(top = HeroArea, start = 28.dp, end = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = CircleShape,
            color = tagBg,
            contentColor = tagFg,
            modifier = Modifier.parallax(offset, .14f),
        ) {
            Text(
                stringResource(tag),
                style = MaterialTheme.typography.labelLargeEmphasized,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            stringResource(title),
            style = MaterialTheme.typography.headlineLargeEmphasized,
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.parallax(offset, .22f),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyLarge,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.parallax(offset, .36f),
        )
        if (chips.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            FlowRow(
                modifier = Modifier.parallax(offset, .48f),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chips.forEach { chip ->
                    Surface(
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        contentColor = cs.onSurface,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            VIconImage(chip.icon, null, Modifier.size(16.dp), tint = tagFg)
                            Text(
                                stringResource(chip.labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandIntro(active: Boolean, ready: Boolean, color: Color, offset: () -> Float, onFinished: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(top = HeroArea, start = 28.dp, end = 28.dp).parallax(offset, .35f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandPage(active, Modifier.fillMaxWidth().height(74.dp), onFinished = onFinished)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.height(72.dp), contentAlignment = Alignment.TopCenter) {
            val motion = MaterialTheme.motionScheme
            androidx.compose.animation.AnimatedVisibility(
                visible = ready,
                enter = fadeIn(motion.slowEffectsSpec()) + slideInVertically(motion.slowSpatialSpec()) { it / 3 },
            ) {
                Text(
                    stringResource(R.string.welcome_body_1),
                    style = MaterialTheme.typography.titleMedium,
                    color = color.copy(alpha = .76f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Single crisp M3 Expressive hero shape that morphs continuously at 120fps with zero per-frame allocations
 * and zero sudden snap jumps at page settle. Tapping gives a tactile spring squish.
 */
@Composable
private fun HeroMorph(position: () -> Float, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val specs = remember { Pages.map(::heroFor) }
    val morphs = remember {
        List(Pages.size - 1) { i ->
            val a = specs[i]?.polygon ?: specs[i + 1]?.polygon
            val b = specs[i + 1]?.polygon ?: a
            if (a != null && b != null) Morph(a.normalized(), b.normalized()) else null
        }
    }
    val containers = remember(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer) {
        listOf(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer, WordmarkRed)
    }
    val contents = remember(scheme.onPrimaryContainer, scheme.onSecondaryContainer, scheme.onTertiaryContainer) {
        listOf(scheme.onPrimaryContainer, scheme.onSecondaryContainer, scheme.onTertiaryContainer, Color.White)
    }
    val reduced = vibe.tube.ui.theme.LocalReducedMotion.current
    val spin = remember { Animatable(0f) }
    val tapSpin = remember { Animatable(0f) }
    val tapBounce = remember { Animatable(1f) }
    val motion = MaterialTheme.motionScheme
    val bounce = motion.slowSpatialSpec<Float>()
    val squish = motion.fastSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(reduced) {
        if (reduced) return@LaunchedEffect
        while (true) {
            spin.animateTo(spin.value + 360f, tween(28_000, easing = LinearEasing))
        }
    }
    fun presence(pos: Float): Float {
        val i = floor(pos).toInt().coerceIn(0, Pages.lastIndex - 1)
        val f = (pos - i).coerceIn(0f, 1f)
        val a = if (specs[i] == null) 0f else 1f
        val b = if (specs[i + 1] == null) 0f else 1f
        return a + (b - a) * f
    }

    Box(
        modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) {
            if (reduced || presence(position()) < 0.5f) return@clickable
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            scope.launch {
                tapBounce.animateTo(0.88f, squish)
                tapBounce.animateTo(1f, bounce)
            }
            scope.launch {
                tapSpin.animateTo(tapSpin.value + 36f, bounce)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val mainPath = Path()
                val scratch = MutableCubic()
                onDrawBehind {
                    val pos = position().coerceIn(0f, Pages.lastIndex.toFloat())
                    val shown = presence(pos)
                    if (shown <= .005f) return@onDrawBehind
                    val i = floor(pos).toInt().coerceIn(0, Pages.lastIndex - 1)
                    val f = (pos - i).coerceIn(0f, 1f)
                    val morph = morphs[i] ?: return@onDrawBehind
                    val from = (specs[i] ?: specs[i + 1])?.tone ?: return@onDrawBehind
                    val to = (specs[i + 1] ?: specs[i])?.tone ?: return@onDrawBehind
                    val fill = lerp(containers[from], containers[to], f)
                    val side = size.minDimension * .84f
                    morph.toComposePath(f, Size(side, side), mainPath, scratch)
                    val pivot = Offset(side / 2f, side / 2f)
                    // Continuous breath scale across swipe (1.0 -> 0.94 -> 1.0) with zero settle discontinuity.
                    val swipeBreath = 1f - 0.06f * sin(f * PI).toFloat()
                    val finalScale = shown * swipeBreath * tapBounce.value
                    val angle = spin.value + tapSpin.value + pos * 45f
                    translate((size.width - side) / 2f, (size.height - side) / 2f) {
                        scale(finalScale, pivot) {
                            rotate(angle, pivot) {
                                drawPath(mainPath, fill)
                            }
                        }
                    }
                }
            },
        )
        specs.forEachIndexed { index, spec ->
            if (spec == null) return@forEachIndexed
            VIconImage(
                spec.icon,
                null,
                Modifier.size(64.dp).graphicsLayer {
                    val d = position() - index
                    val a = (1f - abs(d) * 1.35f).coerceIn(0f, 1f)
                    alpha = a
                    val s = (0.76f + 0.24f * a) * tapBounce.value
                    scaleX = s
                    scaleY = s
                    rotationZ = -d * 28f
                },
                tint = contents[spec.tone],
            )
        }
    }
}

@Composable
private fun PageDots(
    count: Int,
    position: () -> Float,
    color: Color,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = WordmarkRed
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            Box(
                Modifier
                    .clip(CircleShape)
                    .clickable(enabled = enabled, role = Role.Tab) { onSelect(i) }
                    .padding(vertical = 8.dp)
                    .layout { measurable, constraints ->
                        val near = (1f - abs(position() - i)).coerceIn(0f, 1f)
                        val w = (8.dp + 18.dp * near).roundToPx()
                        val h = 8.dp.roundToPx()
                        val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w, minHeight = h, maxHeight = h))
                        layout(w, h) { placeable.place(0, 0) }
                    }
                    .drawBehind {
                        val near = (1f - abs(position() - i)).coerceIn(0f, 1f)
                        drawRoundRect(
                            lerp(color.copy(alpha = .24f), active, near),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                    },
            )
        }
    }
}

@Composable
private fun NextButton(isLast: Boolean, position: () -> Float, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val motion = MaterialTheme.motionScheme
    val width by animateDpAsState(if (isLast) 204.dp else 64.dp, motion.defaultSpatialSpec(), label = "nextWidth")
    val restCorner by animateDpAsState(if (isLast) 32.dp else 20.dp, motion.defaultSpatialSpec(), label = "nextCorner")
    val label = stringResource(if (isLast) R.string.welcome_enter else R.string.welcome_next)
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(restCorner),
            pressedShape = RoundedCornerShape(14.dp),
        ),
        contentPadding = PaddingValues(0.dp),
        interactionSource = press,
        modifier = modifier.width(width).height(64.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = WordmarkRed,
            contentColor = Color.White,
            disabledContainerColor = WordmarkRed,
            disabledContentColor = Color.White,
        ),
    ) {
        AnimatedContent(
            targetState = isLast,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), .8f)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), .8f))
            },
            label = "nextContent",
        ) { last ->
            if (last) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(8.dp))
                    VIconImage(VIcon.ArrowForward, null, Modifier.size(22.dp))
                }
            } else {
                VIconImage(
                    VIcon.ArrowForward,
                    label,
                    Modifier.size(28.dp).graphicsLayer {
                        val frac = position() - floor(position())
                        translationX = sin(frac * PI).toFloat() * 6.dp.toPx()
                    },
                )
            }
        }
    }
}

@Composable
private fun BrandPage(active: Boolean, modifier: Modifier = Modifier, onFinished: () -> Unit = {}) {
    val reveal = remember { Animatable(0f) }
    val reduced = vibe.tube.ui.theme.LocalReducedMotion.current
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (reduced) {
            reveal.snapTo(1f)
            onFinished()
            return@LaunchedEffect
        }
        reveal.snapTo(REVEAL_START)
        reveal.animateTo(1f, tween(980, easing = LinearEasing))
        onFinished()
    }
    val style = MaterialTheme.typography.displaySmall.copy(
        fontFamily = vibe.tube.ui.components.BrandFont,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        color = WordmarkRed,
    )
    val rest = "ibeTube"
    Box(modifier, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("V", style = style, maxLines = 1, softWrap = false)
            rest.forEachIndexed { i, ch ->
                Text(
                    ch.toString(),
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Int.MAX_VALUE))
                            val p = FastOutSlowInEasing.transform(((reveal.value - i * 0.1f) / 0.4f).coerceIn(0f, 1f))
                            val width = (placeable.width * p).toInt()
                            layout(width, placeable.height) { placeable.place(0, 0) }
                        }
                        .graphicsLayer {
                            clip = true
                            alpha = ((reveal.value - i * 0.1f) / 0.3f).coerceIn(0f, 1f)
                        },
                )
            }
        }
    }
}
