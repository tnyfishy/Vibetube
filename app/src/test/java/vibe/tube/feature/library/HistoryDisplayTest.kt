package vibe.tube.feature.library

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import vibe.tube.support.video

class HistoryDisplayTest {
    @Test fun obsoleteFilterWorkStopsBeforeProcessingTheRestOfTheHistory() {
        val source = (0 until 10_000).map { HistoryEntry(video("v$it"), false, dateLabel = "Today") }
        var checkpoints = 0
        try {
            buildHistoryDisplay(source, today, false, index, "Today", "Yesterday", "Unknown") {
                if (++checkpoints == 2) throw kotlinx.coroutines.CancellationException("new date selected")
            }
            fail("Expected cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) { assertEquals(2, checkpoints) }
    }

    private val today = LocalDate.of(2026, 11, 2)
    private val index = HistoryDateIndex(today, ZoneId.of("Asia/Ho_Chi_Minh"), Locale.US)

    @Test fun largeHistoryFiltersBothTabsAndGroupsOnlyMatchingDays() {
        val source = (0 until 10_000).map { i -> HistoryEntry(
            video("v$i").copy(isShort = i % 2 == 0, durationSeconds = 300), false,
            dateLabel = if (i < 5000) "Today" else "2026-09-01") }
        val selected = LocalDate.of(2026, 9, 1)
        val videos = buildHistoryDisplay(source, selected, false, index, "Today", "Yesterday", "Unknown")
        val shorts = buildHistoryDisplay(source, selected, true, index, "Today", "Yesterday", "Unknown")
        assertEquals(2500, videos.items.size)
        assertEquals(2500, shorts.items.size)
        assertEquals("v5001", videos.videos.first().id)
        assertEquals("v5000", shorts.videos.first().id)
        assertEquals(listOf("01/09/2026"), videos.items.mapNotNull { it.heading })
        assertEquals(listOf("01/09/2026"), shorts.items.mapNotNull { it.heading })
    }

    @Test fun clearingFilterRestoresUnknownDatesAndLocalDatesUseTheDeviceZone() {
        val source = listOf(
            HistoryEntry(video("local").copy(durationSeconds = 300), true,
                watchedAt = java.time.Instant.parse("2026-11-01T18:00:00Z").toEpochMilli()),
            HistoryEntry(video("remote").copy(durationSeconds = 300), false, dateLabel = "Today"),
            HistoryEntry(video("unknown").copy(durationSeconds = 300), false),
        )
        val filtered = buildHistoryDisplay(source, today, false, index, "Today", "Yesterday", "Unknown")
        assertEquals(listOf("local", "remote"), filtered.videos.map { it.id })
        assertEquals(1, filtered.items.count { it.heading != null })
        val all = buildHistoryDisplay(source, null, false, index, "Today", "Yesterday", "Unknown")
        assertEquals(3, all.items.size)
        assertEquals("Unknown", all.items.last().heading)
    }
}
