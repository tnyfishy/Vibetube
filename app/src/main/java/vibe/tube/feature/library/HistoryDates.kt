package vibe.tube.feature.library

import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.DayOfWeek
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal object HistoryDates {
    private val weekdays = mapOf(
        "monday" to DayOfWeek.MONDAY, "thứ hai" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "thứ ba" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "thứ tư" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thứ năm" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "thứ sáu" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "thứ bảy" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "chủ nhật" to DayOfWeek.SUNDAY,
    )
    fun watchDate(watchedAt: Long?, remoteLabel: String?, today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): LocalDate? =
        watchedAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            ?: remoteDate(remoteLabel, today, locale)

    // Material date pickers represent calendar dates at UTC midnight, regardless of device zone.
    fun pickerDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    fun pickerMillis(date: LocalDate): Long = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

    fun needsOlderPages(selected: LocalDate, labels: List<String?>, today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault()): Boolean {
        val oldest = labels.distinct().mapNotNull { remoteDate(it, today, locale) }.minOrNull()
        return oldest == null || !oldest.isBefore(selected)
    }

    fun label(
        watchedAt: Long? = null,
        remoteLabel: String? = null,
        todayLabel: String,
        yesterdayLabel: String,
        unknownLabel: String,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val date = watchDate(watchedAt, remoteLabel, today, zone, locale)
            ?: return remoteLabel?.takeIf { it.isNotBlank() } ?: unknownLabel
        val exactDate = date.format(DateTimeFormatter.ofPattern("dd/MM/uuuu", locale))
        return when (date) {
            today -> "$todayLabel · $exactDate"
            today.minusDays(1) -> "$yesterdayLabel · $exactDate"
            else -> exactDate
        }
    }

    fun remoteDate(label: String?, today: LocalDate = LocalDate.now(), locale: Locale = Locale.getDefault()): LocalDate? {
        var text = label?.trim() ?: return null
        val lower = text.lowercase(Locale.ROOT)
        when (lower) {
            "today", "hôm nay" -> return today
            "yesterday", "hôm qua" -> return today.minusDays(1)
        }
        // YouTube uses weekday-only headings for recent days, then month/day headings.
        weekdays[lower]?.let { return today.with(TemporalAdjusters.previous(it)) }
        weekdays.keys.firstOrNull { lower.startsWith("$it,") }?.let { text = text.substringAfter(',').trim() }
        val locales = listOf(locale, Locale.forLanguageTag("vi"), Locale.US).distinct()
        val formats = listOf(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu")) +
            locales.flatMap { language -> listOf(FormatStyle.MEDIUM, FormatStyle.LONG).map {
                DateTimeFormatter.ofLocalizedDate(it).withLocale(language)
            } }
        formats.firstNotNullOfOrNull { format -> runCatching { LocalDate.parse(text, format) }.getOrNull() }?.let { return it }
        val withoutYear = listOf("d 'thg' M", "d 'tháng' M", "MMM d", "MMMM d", "d MMM", "d MMMM")
        return locales.firstNotNullOfOrNull { language -> withoutYear.firstNotNullOfOrNull { pattern ->
            runCatching {
                val day = MonthDay.parse(text, DateTimeFormatter.ofPattern(pattern, language))
                day.atYear(today.year).let { if (it.isAfter(today)) day.atYear(today.year - 1) else it }
            }.getOrNull()
        } }
    }
}
