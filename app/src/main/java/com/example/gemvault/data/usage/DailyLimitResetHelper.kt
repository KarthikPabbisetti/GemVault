package com.example.gemvault.data.usage

import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.model.AppLimitPolicy
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure calendar-day midnight reset logic ensuring daily usage counters, emergency uses,
 * and daily strict locks reset strictly on [LocalDate] calendar-day boundaries at 00:00 local time,
 * never on a rolling 24-hour cycle.
 */
object DailyLimitResetHelper {

    fun nextMidnightEpochMs(
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long = today.plusDays(1)
        .atStartOfDay(zoneId)
        .toInstant()
        .toEpochMilli()

    fun isNewCalendarDay(lastResetDayKey: String, today: LocalDate = LocalDate.now()): Boolean =
        lastResetDayKey.isBlank() || today.toString() > lastResetDayKey

    fun reconcileAppLimit(
        limit: AppLimitEntity,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis()
    ): AppLimitEntity {
        val todayKey = today.toString()
        val shouldResetDay = limit.lastResetDayKey.isBlank() || todayKey > limit.lastResetDayKey
        val shouldClearLock = limit.strictLockedUntilMs > 0L && nowMs >= limit.strictLockedUntilMs
        return when {
            shouldResetDay -> limit.copy(
                emergencyMinutesUsedToday = 0,
                strictLockedUntilMs = if (shouldClearLock) 0L else limit.strictLockedUntilMs,
                lastResetDayKey = todayKey
            )
            shouldClearLock -> limit.copy(strictLockedUntilMs = 0L)
            else -> limit
        }
    }

    fun reconcileShortFormRule(
        rule: ShortFormRuleEntity,
        today: LocalDate = LocalDate.now()
    ): ShortFormRuleEntity {
        val todayKey = today.toString()
        return if (rule.lastResetDayKey.isBlank() || todayKey > rule.lastResetDayKey) {
            rule.copy(
                usedTodayMs = 0L,
                lastResetDayKey = todayKey
            )
        } else {
            rule
        }
    }

    fun effectiveDailyBudgetMs(
        limit: AppLimitEntity,
        today: LocalDate = LocalDate.now()
    ): Long {
        val reconciled = reconcileAppLimit(limit, today)
        val bonusMs = reconciled.emergencyMinutesUsedToday.coerceAtLeast(0).toLong() * 60_000L
        return reconciled.dailyBudgetMs.coerceAtLeast(0L) + bonusMs
    }

    fun isLimitReached(
        limit: AppLimitEntity,
        usedTodayMs: Long,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        if (!limit.isEnabled) return false
        return usedTodayMs >= effectiveDailyBudgetMs(limit, today)
    }

    fun isStrictLockedForToday(
        limit: AppLimitEntity,
        policy: AppLimitPolicy?,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val reconciled = reconcileAppLimit(limit, today, nowMs)
        return (reconciled.strictLockedUntilMs > nowMs) || (policy?.strictMode == true && reconciled.isEnabled)
    }

    /**
     * Prevents deleting, disabling, or raising budget on a Strict Mode limit once locked today
     * (`strictLockedUntilMs > nowMs`) or after reaching its daily limit on a subsequent day.
     */
    fun isLimitModificationLockedToday(
        limit: AppLimitEntity,
        policy: AppLimitPolicy?,
        usedTodayMs: Long,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val reconciled = reconcileAppLimit(limit, today, nowMs)
        if (reconciled.strictLockedUntilMs > nowMs) return true
        return policy?.strictMode == true &&
            reconciled.isEnabled &&
            usedTodayMs >= effectiveDailyBudgetMs(reconciled, today)
    }
}
