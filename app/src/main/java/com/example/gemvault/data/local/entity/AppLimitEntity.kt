package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_limits")
data class AppLimitEntity(
    @PrimaryKey
    val packageName: String,
    val dailyBudgetMs: Long,
    val isEnabled: Boolean = true,
    val mindfulPauseEnabled: Boolean = true,
    val pauseDurationSec: Int = 5,
    val strictLockedUntilMs: Long = 0L,
    val emergencyMinutesUsedToday: Int = 0,
    val lastResetDayKey: String
)
