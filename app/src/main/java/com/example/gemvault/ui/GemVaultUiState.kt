package com.example.gemvault.ui

import com.example.gemvault.DetoxShieldUiState
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.StartFocusLauncherState
import com.example.gemvault.health.ServiceHealthSnapshot

data class ScreenTimeSummary(
    val totalMs: Long = 0L,
    val productiveMs: Long = 0L,
    val distractingMs: Long = 0L,
    val othersMs: Long = 0L
)

data class BlocksCountsSummary(
    val activeAppLimitsCount: Int = 0,
    val websiteRulesCount: Int = 0,
    val whitelistedChannelsCount: Int = 0
)

data class GemVaultAppUiState(
    val isLoaded: Boolean = false,
    val userPreferences: UserPreferences = UserPreferences(),
    val todayDayKey: String = "",
    val focusedTodayMs: Long = 0L,
    val currentStreakCount: Int = 0,
    val tags: List<FocusTagEntity> = emptyList(),
    val schedules: List<ScheduleEntity> = emptyList(),
    val upcomingSchedule: ScheduleEntity? = null,
    val screenTimeSummary: ScreenTimeSummary = ScreenTimeSummary(),
    val todayUsageSnapshots: List<DailyUsageSnapshotEntity> = emptyList(),
    val weeklyUsageSnapshots: List<DailyUsageSnapshotEntity> = emptyList(),
    val recentUsageSnapshots: List<DailyUsageSnapshotEntity> = emptyList(),
    val isSyncingUsage: Boolean = false,
    val appCategories: Map<String, AppCategoryEntity> = emptyMap(),
    val appLimits: List<AppLimitEntity> = emptyList(),
    val recentFocusSessions: List<FocusSessionEntity> = emptyList(),
    val completedSessionsHistory: List<FocusSessionEntity> = emptyList(),
    val recentStreaks: List<StreakRecordEntity> = emptyList(),
    val allStreaks: List<StreakRecordEntity> = emptyList(),
    val shortFormRules: List<ShortFormRuleEntity> = emptyList(),
    val websiteRules: List<WebsiteRuleEntity> = emptyList(),
    val ytWhitelistedChannels: List<YtChannelWhitelistEntity> = emptyList(),
    val blocksCounts: BlocksCountsSummary = BlocksCountsSummary(),
    val installedApps: List<InstalledAppItem> = emptyList(),
    val hasDndPermission: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasUsagePermission: Boolean = false,
    val hasExactAlarmPermission: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = true,
    val activeFocusRuntime: FocusRuntimeState? = null,
    val detoxState: DetoxShieldUiState = DetoxShieldUiState(),
    val isStrictModeActiveNow: Boolean = false,
    val focusLauncherState: StartFocusLauncherState = StartFocusLauncherState(),
    val serviceHealth: ServiceHealthSnapshot? = null
) {
    val isFocusModeActive: Boolean get() = activeFocusRuntime != null

    val dailyGoalMs: Long get() = userPreferences.dailyFocusGoalMinutes.toLong() * 60_000L

    val totalFocusedTodayMs: Long
        get() = focusedTodayMs + (activeFocusRuntime?.totalFocusElapsedMs ?: 0L)

    val dailyGoalProgress: Float
        get() {
            val totalMs = totalFocusedTodayMs
            val goal = dailyGoalMs
            return if (goal <= 0L) 0f else (totalMs.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
        }
}
