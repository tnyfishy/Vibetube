package vibe.tube.feature.library

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import vibe.tube.R
import vibe.tube.ui.components.looksLikeShort
import vibe.tube.youtube.model.VideoItem
import vibe.tube.youtube.model.FeedItem

internal data class HistoryDisplayItem(val entry: HistoryEntry, val heading: String?)
internal data class HistoryDisplay(
    val source: List<HistoryEntry>,
    val selected: LocalDate?,
    val shorts: Boolean,
    val items: List<HistoryDisplayItem> = emptyList(),
    val videos: List<VideoItem> = emptyList(),
)

// A search reuses parsed dates across pages, tabs and selected days. Unknown labels are cached too.
internal class HistoryDateIndex(val today: LocalDate, val zone: ZoneId, val locale: Locale) {
    private val dates = HashMap<String, LocalDate?>()
    @Synchronized fun remote(label: String?): LocalDate? {
        if (label == null) return null
        if (!dates.containsKey(label)) dates[label] = HistoryDates.remoteDate(label, today, locale)
        return dates[label]
    }
    fun date(entry: HistoryEntry): LocalDate? = entry.watchedAt?.let {
        HistoryDates.watchDate(it, null, today, zone, locale)
    } ?: remote(entry.dateLabel)
}

internal fun needsOlderHistoryPages(selected: LocalDate, items: List<FeedItem>, index: HistoryDateIndex): Boolean {
    val seen = HashSet<String?>()
    for (i in items.indices.reversed()) {
        val label = (items[i] as? VideoItem)?.historyGroup ?: continue
        if (seen.add(label) && index.remote(label)?.isBefore(selected) == true) return false
    }
    return true
}

internal fun buildHistoryDisplay(source: List<HistoryEntry>, selected: LocalDate?, shorts: Boolean,
    index: HistoryDateIndex, todayLabel: String, yesterdayLabel: String, unknown: String,
    checkCancelled: () -> Unit = {}): HistoryDisplay {
    val labels = HashMap<LocalDate, String>()
    var previous: String? = null
    val items = buildList {
        source.forEachIndexed { position, entry ->
            if (position % 128 == 0) checkCancelled()
            if (entry.video.looksLikeShort() != shorts) return@forEachIndexed
            val date = index.date(entry)
            if (selected != null && date != selected) return@forEachIndexed
            val label = date?.let { labels.getOrPut(it) {
                HistoryDates.label(remoteLabel = it.toString(), todayLabel = todayLabel, yesterdayLabel = yesterdayLabel,
                    unknownLabel = unknown, today = index.today, zone = index.zone, locale = index.locale)
            } } ?: entry.dateLabel?.takeIf { it.isNotBlank() } ?: unknown
            add(HistoryDisplayItem(entry, label.takeIf { it != previous }))
            previous = label
        }
    }
    return HistoryDisplay(source, selected, shorts, items, items.map { it.entry.video })
}

@Composable
internal fun rememberHistoryDisplay(source: List<HistoryEntry>, selected: LocalDate?, shorts: Boolean): HistoryDisplay {
    val locale = LocalConfiguration.current.locales[0]
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val index = remember(today, zone, locale) { HistoryDateIndex(today, zone, locale) }
    val todayLabel = stringResource(R.string.history_today)
    val yesterdayLabel = stringResource(R.string.history_yesterday)
    val unknown = stringResource(R.string.history_unknown_date)
    val result by produceState(HistoryDisplay(emptyList(), selected, shorts), source, selected, shorts, index,
        todayLabel, yesterdayLabel, unknown) {
        value = withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            buildHistoryDisplay(source, selected, shorts, index, todayLabel, yesterdayLabel, unknown) { context.ensureActive() }
        }
    }
    // Keep existing results while appending pages; never flash a different day's results.
    return if (result.selected == selected && result.shorts == shorts) result
        else HistoryDisplay(emptyList(), selected, shorts)
}

@Composable
internal fun historyResultsFade(selectedDay: Long?, tab: Int, firstVideoId: String?): Modifier {
    val opacity = remember { Animatable(1f) }
    val fadeSpec = vibe.tube.ui.theme.VibeMotion.fastEffects<Float>()
    LaunchedEffect(selectedDay, tab, firstVideoId) {
        if (firstVideoId != null) {
            opacity.snapTo(0.6f)
            opacity.animateTo(1f, fadeSpec)
        }
    }
    return Modifier.graphicsLayer { alpha = opacity.value; compositingStrategy = CompositingStrategy.ModulateAlpha }
}
