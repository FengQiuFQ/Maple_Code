package io.github.mangi.eta.ui.components.chat

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageTimeLabelsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = millis("2026-12-18T21:50:00+08:00[Asia/Shanghai]")

    @Test
    fun todayShowsOnlyTheClock() {
        assertEquals("09:05", label(millis("2026-12-18T09:05:00+08:00[Asia/Shanghai]")))
    }

    @Test
    fun currentCalendarWeekUsesTheFullWeekdayAndClock() {
        assertEquals("星期一 10:00", label(millis("2026-12-14T10:00:00+08:00[Asia/Shanghai]")))
        assertEquals("星期四 23:59", label(millis("2026-12-17T23:59:00+08:00[Asia/Shanghai]")))
        val sunday = millis("2026-12-20T21:00:00+08:00[Asia/Shanghai]")
        assertEquals("星期一 10:00", label(millis("2026-12-14T10:00:00+08:00[Asia/Shanghai]"), now = sunday))
        assertEquals("10:00", label(millis("2026-12-20T10:00:00+08:00[Asia/Shanghai]"), now = sunday))
    }

    @Test
    fun previousSundayIsADateEvenWhenLessThanSevenDaysAgo() {
        assertEquals("2026-12-13 10:00", label(millis("2026-12-13T10:00:00+08:00[Asia/Shanghai]")))
        assertEquals("2025-12-31 08:03", label(millis("2025-12-31T08:03:00+08:00[Asia/Shanghai]")))
    }

    @Test
    fun aWeekAcrossNewYearIsStillOneCalendarWeek() {
        assertEquals("星期三 22:10", label(millis("2025-12-31T22:10:00+08:00[Asia/Shanghai]"),
            now = millis("2026-01-01T10:00:00+08:00[Asia/Shanghai]")))
    }

    @Test
    fun dateClassificationUsesTheSelectedLocalTimezone() {
        val timestamp = millis("2026-12-18T00:30:00Z")
        val instantNow = millis("2026-12-18T12:00:00Z")
        assertEquals("08:30", label(timestamp, instantNow))
        assertEquals("Thursday 16:30", label(timestamp, instantNow, Locale.US, ZoneId.of("America/Los_Angeles")))
    }

    @Test
    fun daylightSavingAndMissingTimesDoNotInventDates() {
        val losAngeles = ZoneId.of("America/Los_Angeles")
        val monday = millis("2026-03-09T00:30:00-07:00[America/Los_Angeles]")
        assertEquals("2026-03-08 00:30", label(millis("2026-03-08T00:30:00-08:00[America/Los_Angeles]"),
            monday, Locale.US, losAngeles))
        assertEquals("", label(0L))
        assertEquals("", label(-1L))
    }

    @Test
    fun weekdayUsesTheApplicationLocale() {
        val monday = millis("2026-12-14T10:00:00+08:00[Asia/Shanghai]")
        assertEquals("Monday 10:00", label(monday, locale = Locale.US))
        assertEquals("星期一 10:00", label(monday, locale = Locale.TRADITIONAL_CHINESE))
    }

    private fun label(timestamp: Long, now: Long = this.now, locale: Locale = Locale.SIMPLIFIED_CHINESE,
        zone: ZoneId = this.zone): String = MessageTimeLabels.label(timestamp, now, locale, zone,
        timePattern = "HH:mm", weekPattern = "EEEE HH:mm", datePattern = "yyyy-MM-dd HH:mm")

    private fun millis(value: String): Long = ZonedDateTime.parse(value).toInstant().toEpochMilli()
}
