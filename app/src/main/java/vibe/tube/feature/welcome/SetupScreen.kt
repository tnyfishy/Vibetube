@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package vibe.tube.feature.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.data.settings.AppFont
import vibe.tube.data.settings.AppSettings
import vibe.tube.data.settings.ThemeMode
import vibe.tube.feature.settings.PalettePicker
import vibe.tube.feature.settings.SettingsViewModel
import vibe.tube.feature.settings.fontLabel
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.components.VibeLinearProgress
import vibe.tube.ui.components.vibeSegmentedShapes
import vibe.tube.ui.components.vibeSwitchRowColors
import vibe.tube.ui.theme.FontStyleSettings
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.fontFamilyFor
import java.util.Locale

@Composable
fun SetupChoices(contentColor: Color, modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(top = Spacing.sm, bottom = Spacing.xl),
    ) {
        Text(
            stringResource(R.string.setup_title),
            style = MaterialTheme.typography.headlineMediumEmphasized,
            color = contentColor,
            modifier = Modifier.padding(horizontal = Spacing.lg),
        )
        Text(
            stringResource(R.string.setup_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.xs, bottom = Spacing.md),
        )

        // Live M3 Expressive Preview Card reacting immediately to Theme, Palette, and Font changes
        LiveSetupPreviewCard(settings, Modifier.padding(horizontal = Spacing.lg))

        Spacer(Modifier.height(Spacing.lg))
        SetupHeading(R.string.settings_theme)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            val modes = ThemeMode.entries
            modes.forEachIndexed { index, mode ->
                ToggleButton(
                    checked = settings.themeMode == mode,
                    onCheckedChange = { if (it) viewModel.update { s -> s.copy(themeMode = mode) } },
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                    shapes = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                ) {
                    Text(
                        stringResource(
                            when (mode) {
                                ThemeMode.System -> R.string.theme_system
                                ThemeMode.Light -> R.string.theme_light
                                ThemeMode.Dark -> R.string.theme_dark
                                ThemeMode.Amoled -> R.string.theme_amoled
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(Spacing.lg))
        SetupHeading(R.string.setup_color)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
        ) {
            PalettePicker(
                settings,
                onPick = { dyn, pal -> viewModel.update { it.copy(dynamicColor = dyn, palette = pal) } },
                modifier = Modifier.padding(vertical = Spacing.xs),
            )
        }

        Spacer(Modifier.height(Spacing.lg))
        SetupHeading(R.string.settings_ui_language)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            val languages = listOf(AppSettings.SYSTEM, "en", "vi")
            languages.forEachIndexed { index, code ->
                ToggleButton(
                    checked = settings.uiLanguage == code,
                    onCheckedChange = { if (it) viewModel.update { s -> s.copy(uiLanguage = code) } },
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    shapes = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        languages.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                ) {
                    Text(
                        if (code == AppSettings.SYSTEM) stringResource(R.string.settings_system_default)
                        else Locale.forLanguageTag(code).let { l -> l.getDisplayLanguage(l).replaceFirstChar { c -> c.titlecase(l) } },
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(Spacing.lg))
        SetupHeading(R.string.settings_font)
        val fonts = listOf(AppFont.GoogleSansFlex, AppFont.TikTokSans, AppFont.BeVietnamPro, AppFont.System)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            fonts.chunked(2).forEach { rowFonts ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowFonts.forEach { f ->
                        val selected = settings.font == f
                        val family = remember(f) {
                            fontFamilyFor(
                                FontStyleSettings(f, 0, if (f == AppFont.GoogleSansFlex) 100 else f.minWidth.toInt(), 100),
                                14f,
                            )
                        }
                        ToggleButton(
                            checked = selected,
                            onCheckedChange = { if (it) viewModel.update { s -> s.copy(font = f) } },
                            modifier = Modifier.weight(1f).height(46.dp).semantics { role = Role.RadioButton },
                            shapes = ToggleButtonShapes(
                                shape = RoundedCornerShape(16.dp),
                                pressedShape = RoundedCornerShape(12.dp),
                                checkedShape = CircleShape,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Text(
                                fontLabel(f),
                                fontFamily = family,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.lg))
        SetupHeading(R.string.setup_features)
        val showShorts = !settings.hideShorts
        Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg)) {
            SegmentedListItem(
                checked = showShorts,
                onCheckedChange = { viewModel.update { s -> s.copy(hideShorts = !it) } },
                shapes = vibeSegmentedShapes(0, 1),
                colors = vibeSwitchRowColors(),
                modifier = Modifier.heightIn(min = 68.dp),
                leadingContent = {
                    Surface(
                        shape = CircleShape,
                        color = if (showShorts) cs.primaryContainer else cs.surfaceContainerHighest,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            VIconImage(
                                VIcon.Shorts,
                                null,
                                Modifier.size(20.dp),
                                tint = if (showShorts) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                },
                supportingContent = {
                    Text(
                        stringResource(R.string.setup_shorts_desc),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = { Switch(checked = showShorts, onCheckedChange = null) },
            ) {
                Text(
                    stringResource(R.string.setup_shorts),
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(Spacing.md))
        vibe.tube.feature.settings.AiFeatureSettings(settings.aiEnabled) { v -> viewModel.update { it.copy(aiEnabled = v) } }
    }
}

@Composable
private fun LiveSetupPreviewCard(settings: AppSettings, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .background(cs.primaryContainer, MaterialShapes.Cookie9Sided.toShape()),
                    contentAlignment = Alignment.Center,
                ) {
                    VIconImage(VIcon.PlayArrowFilled, null, Modifier.size(22.dp), tint = cs.onPrimaryContainer)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.setup_preview_title),
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.setup_preview_sample),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(12.dp).background(cs.primary, CircleShape))
                    Box(Modifier.size(12.dp).background(cs.secondary, CircleShape))
                    Box(Modifier.size(12.dp).background(cs.tertiary, CircleShape))
                }
            }
            VibeLinearProgress(
                progress = { 0.62f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SetupHeading(title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmallEmphasized,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.sm),
    )
}
