package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "strict_lock_state")
data class StrictLockStateEntity(
    @PrimaryKey
    val lockId: String,
    val sourceType: String,
    val sourceId: String,
    val startWallMs: Long,
    val startElapsedRealtimeMs: Long,
    val durationMs: Long,
    val bootCountAtStart: Int,
    val accumulatedPreRebootMs: Long = 0L,
    val hideHomeScreen: Boolean = false,
    val blockSplitScreen: Boolean = false,
    val blockFloatingWindow: Boolean = false,
    val uninstallProtected: Boolean = false
)
