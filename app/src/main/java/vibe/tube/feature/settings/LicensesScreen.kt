package vibe.tube.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vibe.tube.R
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.TooltipIconButton
import vibe.tube.ui.theme.Spacing

private data class Entry(val name: String, val license: String)

private val entries = listOf(
    Entry("NewPipeExtractor v0.26.5 — Team NewPipe", "GPL-3.0-or-later"),
    Entry("Rhino — Mozilla", "MPL-2.0"),
    Entry("jsoup", "MIT License"),
    Entry("nanojson — Team NewPipe", "MIT License"),
    Entry("Flow — aedev (adapted DLNA, codec, equalizer, ambient and gesture code)", "GPL-3.0"),
    Entry("Google Sans Flex, TikTok Sans, Be Vietnam Pro (fonts)", "SIL Open Font License 1.1"),
    Entry("Material Symbols Rounded (icons)", "Apache License 2.0"),
    Entry("AndroidX: Core, AppCompat, Activity, Lifecycle, Navigation, Room, DataStore, Media3", "Apache License 2.0"),
    Entry("Jetpack Compose and Material 3", "Apache License 2.0"),
    Entry("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache License 2.0"),
    Entry("Dagger / Hilt", "Apache License 2.0"),
    Entry("OkHttp, Okio", "Apache License 2.0"),
    Entry("Coil", "Apache License 2.0"),
    Entry("Brotli decoder — Google", "MIT License"),
    Entry("Brand icons — theSVG", "MIT License"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val licenseTexts by produceState<Triple<String, String, String>?>(null, context) {
        value = withContext(Dispatchers.IO) {
            val res = context.resources
            Triple(
                res.openRawResource(R.raw.license_ofl_google_sans_flex).bufferedReader().use { it.readText() },
                res.openRawResource(R.raw.license_newpipe_gpl3).bufferedReader().use { it.readText() },
                res.openRawResource(R.raw.license_apache_2_0).bufferedReader().use { it.readText() },
            )
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.settings_licenses)) },
                navigationIcon = { TooltipIconButton(VIcon.ArrowBack, stringResource(R.string.action_back), onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                entries.forEachIndexed { index, entry ->
                    SegmentedListItem(
                        onClick = {},
                        enabled = false,
                        shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = entries.size),
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            disabledContentColor = MaterialTheme.colorScheme.onSurface,
                            disabledSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        supportingContent = { Text(entry.license) },
                    ) {
                        Text(entry.name)
                    }
                }
            }
            val loaded = licenseTexts
            if (loaded == null) {
                Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) {
                    ContainedLoadingIndicator()
                }
            } else {
                val (ofl, gpl, apache) = loaded
                Text(
                    "SIL Open Font License 1.1 — Google Sans Flex",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(Spacing.lg),
                )
                Text(ofl, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Spacing.lg))
                Text("NewPipeExtractor, Flow — GNU GPL 3.0", Modifier.padding(Spacing.lg), style = MaterialTheme.typography.titleSmall)
                Text(gpl, Modifier.padding(horizontal = Spacing.lg), style = MaterialTheme.typography.bodySmall)
                Text(
                    "Apache License 2.0",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(Spacing.lg),
                )
                Text(apache, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm))
            }
        }
    }
}
