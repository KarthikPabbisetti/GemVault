package com.example.gemvault.ui.common

import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

object ScheduleDayBits {
    const val MON = 1 shl 0
    const val TUE = 1 shl 1
    const val WED = 1 shl 2
    const val THU = 1 shl 3
    const val FRI = 1 shl 4
    const val SAT = 1 shl 5
    const val SUN = 1 shl 6
    const val WEEKDAYS = MON or TUE or WED or THU or FRI
    const val ALL_DAYS = WEEKDAYS or SAT or SUN

    fun bitForDayOfWeek(dayOfWeek: DayOfWeek): Int = when (dayOfWeek) {
        DayOfWeek.MONDAY -> MON
        DayOfWeek.TUESDAY -> TUE
        DayOfWeek.WEDNESDAY -> WED
        DayOfWeek.THURSDAY -> THU
        DayOfWeek.FRIDAY -> FRI
        DayOfWeek.SATURDAY -> SAT
        DayOfWeek.SUNDAY -> SUN
    }

    fun includes(bitmask: Int, dayOfWeek: DayOfWeek): Boolean =
        (bitmask and bitForDayOfWeek(dayOfWeek)) != 0

    fun formatDaysSummary(bitmask: Int): String {
        if (bitmask == ALL_DAYS) return "Every day"
        if (bitmask == WEEKDAYS) return "Weekdays"
        if (bitmask == (SAT or SUN)) return "Weekends"
        val labels = listOf(
            MON to "Mon",
            TUE to "Tue",
            WED to "Wed",
            THU to "Thu",
            FRI to "Fri",
            SAT to "Sat",
            SUN to "Sun"
        )
        val active = labels.filter { (bit, _) -> (bitmask and bit) != 0 }.map { it.second }
        return if (active.isEmpty()) "No days" else active.joinToString(", ")
    }
}

fun defaultMorningStudySchedule(
    startMinuteOfDay: Int = 360,
    endMinuteOfDay: Int = 480,
    tagId: Long = 1L
): ScheduleEntity = ScheduleEntity(
    id = 1L,
    title = "Morning Study",
    emoji = "📚",
    type = ScheduleType.RECURRING,
    daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
    oneTimeDateKey = null,
    startMinuteOfDay = startMinuteOfDay,
    endMinuteOfDay = endMinuteOfDay,
    tagId = tagId,
    isStrict = false,
    ringStartAlarm = true,
    isEnabled = true,
    status = ScheduleStatus.SCHEDULED
)

fun formatCompactMinutes(totalMinutes: Int): String {
    val safe = totalMinutes.coerceAtLeast(0)
    val hours = safe / 60
    val mins = safe % 60
    return when {
        hours == 0 -> "${mins}m"
        mins == 0 -> "${hours}h"
        else -> "${hours}h ${mins}m"
    }
}

fun formatCompactDurationMs(durationMs: Long): String {
    val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L).toInt()
    return formatCompactMinutes(totalMinutes)
}

fun formatHmsTimer(totalMillis: Long): String {
    val safeSeconds = ((totalMillis.coerceAtLeast(0L) + 999L) / 1000L)
    val h = safeSeconds / 3600L
    val m = (safeSeconds % 3600L) / 60L
    val s = safeSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

fun formatMsTimer(totalMillis: Long): String {
    val safeSeconds = ((totalMillis.coerceAtLeast(0L) + 999L) / 1000L)
    val h = safeSeconds / 3600L
    val m = (safeSeconds % 3600L) / 60L
    val s = safeSeconds % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatMinuteOfDayAmPm(minuteOfDay: Int): String {
    val safe = minuteOfDay.mod(1440)
    val hour24 = safe / 60
    val minute = safe % 60
    val period = if (hour24 < 12) "AM" else "PM"
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    return String.format(Locale.US, "%02d:%02d %s", hour12, minute, period)
}

fun formatScheduleTimeRange(schedule: ScheduleEntity): String =
    "${formatMinuteOfDayAmPm(schedule.startMinuteOfDay)} - ${formatMinuteOfDayAmPm(schedule.endMinuteOfDay)}"

fun isScheduleSnoozed(
    schedule: ScheduleEntity,
    now: LocalDateTime = LocalDateTime.now(),
    zone: ZoneId = ZoneId.systemDefault()
): Boolean {
    val snoozedUntil = schedule.snoozedUntilMs ?: return false
    val nowMs = now.atZone(zone).toInstant().toEpochMilli()
    return snoozedUntil > nowMs
}

fun isScheduleWindowActiveNow(
    schedule: ScheduleEntity,
    now: LocalDateTime = LocalDateTime.now(),
    zone: ZoneId = ZoneId.systemDefault()
): Boolean {
    if (!schedule.isEnabled) return false
    if (isScheduleSnoozed(schedule, now, zone)) return false
    if (schedule.startMinuteOfDay == schedule.endMinuteOfDay) return false

    val startTime = LocalTime.of(
        (schedule.startMinuteOfDay / 60).coerceIn(0, 23),
        (schedule.startMinuteOfDay % 60).coerceIn(0, 59)
    )
    val endTime = LocalTime.of(
        (schedule.endMinuteOfDay / 60).coerceIn(0, 23),
        (schedule.endMinuteOfDay % 60).coerceIn(0, 59)
    )
    val wrapsMidnight = schedule.endMinuteOfDay < schedule.startMinuteOfDay

    if (schedule.type == ScheduleType.ONE_TIME) {
        val date = schedule.oneTimeDateKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: now.toLocalDate()
        val targetStart = LocalDateTime.of(date, startTime)
        val targetEnd = LocalDateTime.of(if (wrapsMidnight) date.plusDays(1) else date, endTime)
        return !now.isBefore(targetStart) && now.isBefore(targetEnd)
    }

    val bitmask = if (schedule.daysOfWeekBitmask == 0) {
        ScheduleDayBits.ALL_DAYS
    } else {
        schedule.daysOfWeekBitmask
    }
    val today = now.toLocalDate()
    val currentTime = now.toLocalTime()
    if (ScheduleDayBits.includes(bitmask, today.dayOfWeek)) {
        val inToday = if (wrapsMidnight) {
            !currentTime.isBefore(startTime)
        } else {
            !currentTime.isBefore(startTime) && currentTime.isBefore(endTime)
        }
        if (inToday) return true
    }
    if (wrapsMidnight && ScheduleDayBits.includes(bitmask, today.minusDays(1).dayOfWeek)) {
        if (currentTime.isBefore(endTime)) return true
    }
    return false
}

fun computeStartsInLabel(
    schedule: ScheduleEntity,
    now: LocalDateTime = LocalDateTime.now(),
    ignoreStatus: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault()
): String {
    if (!schedule.isEnabled) return "Paused"
    val snoozedUntil = schedule.snoozedUntilMs
    if (snoozedUntil != null) {
        val nowMs = now.atZone(zone).toInstant().toEpochMilli()
        if (snoozedUntil > nowMs) {
            val minsLeft = (((snoozedUntil - nowMs) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            return "Snoozed • ${formatCompactMinutes(minsLeft)}"
        }
    }
    if (!ignoreStatus && schedule.status == ScheduleStatus.ACTIVE) return "Active now"
    if (isScheduleWindowActiveNow(schedule, now, zone)) return "Active now"

    val today = now.toLocalDate()
    val startTime = LocalTime.of(
        (schedule.startMinuteOfDay / 60).coerceIn(0, 23),
        (schedule.startMinuteOfDay % 60).coerceIn(0, 59)
    )

    if (schedule.type == ScheduleType.ONE_TIME) {
        val date = schedule.oneTimeDateKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: today
        val targetStart = LocalDateTime.of(date, startTime)
        val secondsUntil = ChronoUnit.SECONDS.between(now, targetStart)
        return if (secondsUntil > 0L) {
            val minsCeil = ((secondsUntil + 59L) / 60L).toInt().coerceAtLeast(1)
            "Starts in ${formatCompactMinutes(minsCeil)}"
        } else {
            "Completed"
        }
    }

    val bitmask = if (schedule.daysOfWeekBitmask == 0) ScheduleDayBits.ALL_DAYS else schedule.daysOfWeekBitmask
    for (offsetDays in 0..7) {
        val candidateDate = today.plusDays(offsetDays.toLong())
        if (!ScheduleDayBits.includes(bitmask, candidateDate.dayOfWeek)) continue
        val candidateStart = LocalDateTime.of(candidateDate, startTime)
        val secondsUntil = ChronoUnit.SECONDS.between(now, candidateStart)
        if (secondsUntil > 0L) {
            val minutesUntil = ((secondsUntil + 59L) / 60L).toInt().coerceAtLeast(1)
            return when {
                minutesUntil < 24 * 60 -> "Starts in ${formatCompactMinutes(minutesUntil)}"
                offsetDays == 1 -> "Starts tomorrow • ${formatMinuteOfDayAmPm(schedule.startMinuteOfDay)}"
                else -> "Starts in ${offsetDays}d"
            }
        }
    }
    return "Scheduled"
}

fun selectUpcomingSchedule(
    schedules: List<ScheduleEntity>,
    now: LocalDateTime = LocalDateTime.now(),
    zone: ZoneId = ZoneId.systemDefault()
): ScheduleEntity? {
    val enabled = schedules.filter { it.isEnabled }
    if (enabled.isEmpty()) return null
    val nowMs = now.atZone(zone).toInstant().toEpochMilli()
    return enabled.minByOrNull { schedule ->
        val snoozedUntil = schedule.snoozedUntilMs
        if (snoozedUntil != null && snoozedUntil > nowMs) {
            (snoozedUntil - nowMs).coerceAtLeast(0L)
        } else if (isScheduleWindowActiveNow(schedule, now, zone)) {
            -1L
        } else {
            val startTime = LocalTime.of(
                (schedule.startMinuteOfDay / 60).coerceIn(0, 23),
                (schedule.startMinuteOfDay % 60).coerceIn(0, 59)
            )
            if (schedule.type == ScheduleType.ONE_TIME) {
                val date = schedule.oneTimeDateKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: now.toLocalDate()
                val start = LocalDateTime.of(date, startTime)
                val diffMs = ChronoUnit.MILLIS.between(now, start)
                if (diffMs > 0L) diffMs else Long.MAX_VALUE
            } else {
                val today = now.toLocalDate()
                val bitmask = if (schedule.daysOfWeekBitmask == 0) ScheduleDayBits.ALL_DAYS else schedule.daysOfWeekBitmask
                var best = Long.MAX_VALUE
                for (offset in 0..7) {
                    val date = today.plusDays(offset.toLong())
                    if (!ScheduleDayBits.includes(bitmask, date.dayOfWeek)) continue
                    val start = LocalDateTime.of(date, startTime)
                    val diffMs = ChronoUnit.MILLIS.between(now, start)
                    if (diffMs > 0L) {
                        best = diffMs
                        break
                    }
                }
                best
            }
        }
    }
}
