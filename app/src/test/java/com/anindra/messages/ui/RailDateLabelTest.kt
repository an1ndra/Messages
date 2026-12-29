package com.anindra.messages.ui

import com.anindra.messages.data.CalendarSystem
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The scroll rail bubble shows the date alone — no weekday name — and keeps the
 * year for older rows: "December 23, 2023", not "Monday, December 23".
 */
class RailDateLabelTest {

    private val zone = ZoneId.systemDefault()

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun railLabelShowsDateWithYearAndNoWeekday() {
        val now = at(2026, 12, 29)
        var used: DateStyle? = null
        val older = railDateLabel(
            at(2023, 12, 23), now, "Today", "Yesterday", CalendarSystem.GREGORIAN
        ) { _, style, _ ->
            used = style
            "December 23, 2023"
        }
        assertEquals(DateStyle.DayLongWithYear, used)
        assertEquals("December 23, 2023", older)
        assertFalse(
            "rail date label must not contain a weekday",
            older.contains("Monday") || older.contains("Sunday") || older.contains("Saturday")
        )
        assertEquals("Today", railDateLabel(at(2026, 12, 29, 8), now, "Today", "Yesterday", CalendarSystem.GREGORIAN))
        assertEquals("Yesterday", railDateLabel(at(2026, 12, 28, 23), now, "Today", "Yesterday", CalendarSystem.GREGORIAN))
        assertEquals("", railDateLabel(0L, now, "Today", "Yesterday", CalendarSystem.GREGORIAN))
    }
}
