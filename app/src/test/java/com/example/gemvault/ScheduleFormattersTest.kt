package com.example.gemvault

import com.example.gemvault.ui.common.computeStartsInLabel
import com.example.gemvault.ui.common.defaultMorningStudySchedule
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.formatHmsTimer
import com.example.gemvault.ui.common.formatMinuteOfDayAmPm
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class ScheduleFormattersTest {

    @Test
    fun formatCompactMinutes_formatsZeroHoursAndMixedCorrectly() {
        assertEquals("0m", formatCompactMinutes(0))
        assertEquals("45m", formatCompactMinutes(45))
        assertEquals("8h", formatCompactMinutes(480))
        assertEquals("8h 30m", formatCompactMinutes(510))
    }

    @Test
    fun formatMinuteOfDayAmPm_formatsBoundariesCorrectly() {
        assertEquals("12:00 AM", formatMinuteOfDayAmPm(0))
        assertEquals("06:00 AM", formatMinuteOfDayAmPm(360))
        assertEquals("08:00 AM", formatMinuteOfDayAmPm(480))
        assertEquals("12:00 PM", formatMinuteOfDayAmPm(720))
        assertEquals("11:00 PM", formatMinuteOfDayAmPm(1380))
    }

    @Test
    fun formatHmsTimer_usesCeilingSeconds() {
        assertEquals("00:00:00", formatHmsTimer(0L))
        assertEquals("00:00:01", formatHmsTimer(1L))
        assertEquals("00:01:00", formatHmsTimer(60_000L))
        assertEquals("01:00:00", formatHmsTimer(3_600_000L))
    }

    @Test
    fun computeStartsInLabel_reportsUpcomingAndActiveWindows() {
        val schedule = defaultMorningStudySchedule(startMinuteOfDay = 360, endMinuteOfDay = 480)
        val beforeMorning = LocalDateTime.of(2026, 12, 7, 5, 15)
        assertEquals("Starts in 45m", computeStartsInLabel(schedule, beforeMorning))

        val duringMorning = LocalDateTime.of(2026, 12, 7, 6, 30)
        assertEquals("Active now", computeStartsInLabel(schedule, duringMorning))

        val afternoon = LocalDateTime.of(2026, 12, 7, 14, 0)
        assertEquals("Starts in 16h", computeStartsInLabel(schedule, afternoon))
    }
}
