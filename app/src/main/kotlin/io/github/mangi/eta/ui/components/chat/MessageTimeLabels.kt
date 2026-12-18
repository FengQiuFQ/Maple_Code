package io.github.mangi.eta.ui.components.chat

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Calendar-week labels, based on the local date rather than a rolling seven-day window. */
internal object MessageTimeLabels {
    fun label(
        timestampMillis: Long,
        nowMillis: Long,
        locale: Locale,
        zoneId: ZoneId,
        timePattern: String,
        weekPattern: String,
        datePattern: String,
    ): String {
        if (timestampMillis <= 0L) return ""
        val sent = Instant.ofEpochMilli(timestampMillis).atZone(zoneId)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val date = sent.toLocalDate()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val pattern = when {
            date == today -> timePattern
            !date.isBefore(monday) && date.isBefore(monday.plusWeeks(1)) -> weekPattern
            else -> datePattern
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(sent)
    }
}
