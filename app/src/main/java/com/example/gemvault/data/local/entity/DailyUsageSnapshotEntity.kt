package com.example.gemvault.data.local.entity

import androidx.room.Entity
import com.example.gemvault.data.local.model.AppBucket

@Entity(
    tableName = "daily_usage_snapshots",
    primaryKeys = ["dayKey", "packageName"]
)
data class DailyUsageSnapshotEntity(
    val dayKey: String,
    val packageName: String,
    val foregroundMs: Long,
    val launchCount: Int = 0,
    val blockedAttemptCount: Int = 0,
    val bucketSnapshot: AppBucket,
    val lastSyncedMs: Long
)
