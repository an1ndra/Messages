package com.anindra.messages.ui

import com.anindra.messages.data.CalendarSystem
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ListTimeDateYearTest {

    private val utc = ZoneId.of("UTC")

    private fun ts(year: Int, month: Int, day: Int): Long =
        ZonedDateTime.of(year, month, day, 10, 0, 0, 0, utc).toInstant().toEpochMilli()

    @Test
    fun aMessageFromAnEarlierYearShowsTheYear() {
        val now = ts(2026, 12, 28)
        assertEquals(DateStyle.DayWithYear, listDateStyle(ts(2025, 12, 28), now, CalendarSystem.GREGORIAN, utc))
        assertEquals(DateStyle.DayWithYear, listDateStyle(ts(2023, 1, 23), now, CalendarSystem.GREGORIAN, utc))
    }

    @Test
    fun aMessageFromThisYearKeepsDayAndMonthOnly() {
        val now = ts(2026, 12, 28)
        assertEquals(DateStyle.Day, listDateStyle(ts(2026, 1, 23), now, CalendarSystem.GREGORIAN, utc))
    }

    @Test
    fun theFormattedOldDateIncludesTheYear() {
        clearDateFormatterCache()
        val formatter = dateFormatter(
            DateStyle.DayWithYear,
            Locale.ENGLISH,
            SkeletonResolver { _, _ -> "MMM d, y" }
        )
        val zone = utc
        assertEquals(
            "Dec 28, 2025",
            formatter.format(java.time.Instant.ofEpochMilli(ts(2025, 12, 28)).atZone(zone))
        )
        assertEquals(
            "Jan 23, 2023",
            formatter.format(java.time.Instant.ofEpochMilli(ts(2023, 1, 23)).atZone(zone))
        )
    }

    @Test
    fun inboxTimeUsesTheYearAwareStyle() {
        val source = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/ui/Components.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("Components.kt not found")
        assertTrue(source.contains("formatDate(ts, listDateStyle(ts, now, calendar), calendar)"))
    }
}
