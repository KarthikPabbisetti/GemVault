package com.example.gemvault.data.local

import com.example.gemvault.data.local.entity.StreakRecordEntity
import java.time.LocalDate

/**
 * Pure streak credit and continuity helpers shared across focus sessions, schedule completion
 * tracking, ViewModel state projection, and Glance home-screen widgets.
 */
object StreakCalculator {

    fun hasActiveDayCredit(record: StreakRecordEntity?): Boolean =
        record != null && !record.wasResetByEmergency && (record.goalMet || record.freezeUsed || record.repaired)

    fun computeBaseStreak(yesterday: StreakRecordEntity?): Int =
        if (hasActiveDayCredit(yesterday)) yesterday!!.currentStreakCount else 0

    fun computeEffectiveDisplayStreak(
        recordsByDay: Map<String, StreakRecordEntity>,
        latestRecord: StreakRecordEntity?,
        today: LocalDate = LocalDate.now()
    ): Int {
        val todayKey = today.toString()
        val yesterdayKey = today.minusDays(1).toString()
        val todayRecord = recordsByDay[todayKey]
        val yesterdayRecord = recordsByDay[yesterdayKey]

        if (todayRecord != null) {
            if (todayRecord.wasResetByEmergency) return 0
            return if (todayRecord.currentStreakCount > 0) {
                todayRecord.currentStreakCount
            } else {
                computeBaseStreak(yesterdayRecord)
            }
        }
        if (yesterdayRecord != null) {
            return computeBaseStreak(yesterdayRecord)
        }
        if (latestRecord != null && latestRecord.dayKey == todayKey) {
            return if (latestRecord.wasResetByEmergency) 0 else latestRecord.currentStreakCount
        }
        if (latestRecord != null && latestRecord.dayKey == yesterdayKey) {
            return computeBaseStreak(latestRecord)
        }
        return 0
    }
}
