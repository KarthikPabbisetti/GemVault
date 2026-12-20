package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import kotlinx.coroutines.flow.Flow

@Dao
interface DailyUsageSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: DailyUsageSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(snapshots: List<DailyUsageSnapshotEntity>)

    @Query("SELECT * FROM daily_usage_snapshots WHERE dayKey = :dayKey ORDER BY foregroundMs DESC")
    fun observeForDay(dayKey: String): Flow<List<DailyUsageSnapshotEntity>>

    @Query("SELECT * FROM daily_usage_snapshots WHERE dayKey = :dayKey AND packageName = :packageName")
    suspend fun getSnapshot(dayKey: String, packageName: String): DailyUsageSnapshotEntity?

    @Query("SELECT COALESCE(SUM(foregroundMs), 0) FROM daily_usage_snapshots WHERE dayKey = :dayKey")
    fun observeTotalScreenTimeMsForDay(dayKey: String): Flow<Long>

    @Query(
        "SELECT COALESCE(SUM(foregroundMs), 0) FROM daily_usage_snapshots " +
            "WHERE dayKey = :dayKey AND bucketSnapshot = :bucket"
    )
    fun observeBucketMsForDay(dayKey: String, bucket: AppBucket): Flow<Long>

    @Query(
        "SELECT * FROM daily_usage_snapshots " +
            "WHERE dayKey BETWEEN :startDayKey AND :endDayKey ORDER BY dayKey ASC, foregroundMs DESC"
    )
    fun observeBetweenDays(startDayKey: String, endDayKey: String): Flow<List<DailyUsageSnapshotEntity>>

    @Query(
        "INSERT INTO daily_usage_snapshots " +
            "(dayKey, packageName, foregroundMs, launchCount, blockedAttemptCount, bucketSnapshot, lastSyncedMs) " +
            "VALUES (:dayKey, :packageName, :foregroundMs, :launchCount, 0, :bucketSnapshot, :lastSyncedMs) " +
            "ON CONFLICT(dayKey, packageName) DO UPDATE SET " +
            "foregroundMs = :foregroundMs, " +
            "launchCount = :launchCount, " +
            "bucketSnapshot = :bucketSnapshot, " +
            "lastSyncedMs = :lastSyncedMs"
    )
    suspend fun upsertUsagePreservingBlockedAttempts(
        dayKey: String,
        packageName: String,
        foregroundMs: Long,
        launchCount: Int,
        bucketSnapshot: AppBucket,
        lastSyncedMs: Long
    )

    @Transaction
    suspend fun upsertAllUsagePreservingBlockedAttempts(snapshots: List<DailyUsageSnapshotEntity>) {
        for (snapshot in snapshots) {
            upsertUsagePreservingBlockedAttempts(
                dayKey = snapshot.dayKey,
                packageName = snapshot.packageName,
                foregroundMs = snapshot.foregroundMs,
                launchCount = snapshot.launchCount,
                bucketSnapshot = snapshot.bucketSnapshot,
                lastSyncedMs = snapshot.lastSyncedMs
            )
        }
    }

    @Query("UPDATE daily_usage_snapshots SET bucketSnapshot = :bucket WHERE packageName = :packageName")
    suspend fun updateBucketForPackage(packageName: String, bucket: AppBucket)

    @Query(
        "INSERT INTO daily_usage_snapshots " +
            "(dayKey, packageName, foregroundMs, launchCount, blockedAttemptCount, bucketSnapshot, lastSyncedMs) " +
            "VALUES (:dayKey, :packageName, 0, 0, 1, :bucket, :nowMs) " +
            "ON CONFLICT(dayKey, packageName) DO UPDATE SET blockedAttemptCount = blockedAttemptCount + 1"
    )
    suspend fun incrementBlockedAttemptRaw(
        dayKey: String,
        packageName: String,
        bucket: AppBucket,
        nowMs: Long
    )

    suspend fun incrementBlockedAttempt(
        dayKey: String,
        packageName: String,
        bucket: AppBucket = AppBucket.OTHERS,
        nowMs: Long = System.currentTimeMillis()
    ) {
        incrementBlockedAttemptRaw(dayKey, packageName, bucket, nowMs)
    }
}
