package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "streak_records")
data class StreakRecordEntity(
    @PrimaryKey
    val dayKey: String,
    val focusMinutesLogged: Int = 0,
    val dailyGoalMinutes: Int = 480,
    val goalMet: Boolean = false,
    val limitsRespected: Boolean = true,
    val schedulesCompleted: Int = 0,
    val currentStreakCount: Int = 0,
    val freezeUsed: Boolean = false,
    val repaired: Boolean = false,
    val wasResetByEmergency: Boolean = false
)
