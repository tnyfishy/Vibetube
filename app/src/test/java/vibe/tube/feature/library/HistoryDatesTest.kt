package vibe.tube.feature.library

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class HistoryDatesTest {
    @Test fun youtubeHeadingsResolveWeekdaysAndDatesWithoutYears() {
        assertEquals(LocalDate.of(2026, 10, 31), HistoryDates.remoteDate("Thứ Bảy", today, Locale.US))
        assertEquals(LocalDate.of(2026, 10, 31), HistoryDates.remoteDate("Saturday", today, Locale.US))
        assertEquals(LocalDate.of(2026, 10, 26), HistoryDates.remoteDate("Monday", today, Locale.US))
        assertEquals(LocalDate.of(2026, 10, 16), HistoryDates.remoteDate("Thứ Sáu, 16 thg 10", today, Locale.US))
        assertEquals(LocalDate.of(2025, 12, 31), HistoryDates.remoteDate("December 31", today, Locale.US))
        assertFalse(HistoryDates.needsOlderPages(today.minusDays(1), listOf("Hôm nay", "Hôm qua", "Thứ Bảy"), today))
    }

    @Test fun pickerDatesStayOnTheSelectedCalendarDay() {
        val date = LocalDate.of(2026, 11, 1)
        assertEquals(Instant.parse("2026-11-01T00:00:00Z").toEpochMilli(), HistoryDates.pickerMillis(date))
        assertEquals(date, HistoryDates.pickerDate(HistoryDates.pickerMillis(date)))
    }

    @Test fun filteringUsesWatchDatesAndLeavesUnknownDatesOut() {
        val local = Instant.parse("2026-11-01T18:00:00Z").toEpochMilli()
        assertEquals(today, HistoryDates.watchDate(local, "Yesterday", today, zone, Locale.US))
        assertEquals(today.minusDays(1), HistoryDates.watchDate(null, "Hôm qua", today, zone, Locale.US))
        assertNull(HistoryDates.watchDate(null, "unknown", today, zone, Locale.US))
    }

    @Test fun dateSearchLoadsPastTheSelectedDayBoundary() {
        assertTrue(HistoryDates.needsOlderPages(today.minusDays(1), listOf("Today"), today, Locale.US))
        assertTrue(HistoryDates.needsOlderPages(today.minusDays(1), listOf("Today", "Yesterday"), today, Locale.US))
        assertFalse(HistoryDates.needsOlderPages(today, listOf("Today", "Yesterday"), today, Locale.US))
        assertTrue(HistoryDates.needsOlderPages(today, listOf(null), today, Locale.US))
    }

    private val today = LocalDate.of(2026, 11, 2)
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun label(timestamp: Long? = null, remote: String? = null) = HistoryDates.label(
        watchedAt = timestamp,
        remoteLabel = remote,
        todayLabel = "Hôm nay",
        yesterdayLabel = "Hôm qua",
        unknownLabel = "Chưa rõ ngày",
        today = today,
        zone = zone,
        locale = Locale.forLanguageTag("vi"),
    )

    @Test fun localDatesUseDeviceTimeZoneAndAlwaysIncludeTheYear() {
        assertEquals("Hôm nay · 02/11/2026", label(Instant.parse("2026-11-01T18:00:00Z").toEpochMilli()))
        assertEquals("Hôm qua · 01/11/2026", label(Instant.parse("2026-11-01T16:59:00Z").toEpochMilli()))
        assertEquals("31/12/2025", label(Instant.parse("2025-12-31T05:00:00Z").toEpochMilli()))
    }

    @Test fun remoteAndLocalEntriesShareTheSameDayHeading() {
        val timestamp = Instant.parse("2026-11-02T05:00:00Z").toEpochMilli()
        assertEquals(label(timestamp), label(remote = "Today"))
        assertEquals(label(timestamp), label(remote = "Hôm nay"))
        assertEquals("Hôm qua · 01/11/2026", label(remote = "Yesterday"))
        assertEquals("31/12/2025", label(remote = "2025-12-31"))
    }

    @Test fun missingDatesDoNotInventWatchDates() {
        assertEquals("Chưa rõ ngày", label())
        assertEquals("Chưa rõ ngày", label(remote = "  "))
        assertEquals("Tháng trước", label(remote = "Tháng trước"))
    }

    @Test fun relativeDaysCrossMonthBoundariesWithoutInventingUnknownDates() {
        val today = LocalDate.of(2026, 3, 1)
        assertEquals(today, HistoryDates.remoteDate("Hôm nay", today))
        assertEquals(LocalDate.of(2026, 2, 28), HistoryDates.remoteDate("Yesterday", today))
        assertEquals(LocalDate.of(2025, 12, 31), HistoryDates.remoteDate("2025-12-31", today, Locale.US))
        assertNull(HistoryDates.remoteDate("long ago", today))
    }
}
