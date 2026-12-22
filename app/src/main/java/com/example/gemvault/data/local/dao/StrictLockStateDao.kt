package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StrictLockStateDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lockState: StrictLockStateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(lockState: StrictLockStateEntity): Long

    @Query("DELETE FROM strict_lock_state WHERE lockId = :lockId")
    suspend fun deleteById(lockId: String)

    @Query(
        "DELETE FROM strict_lock_state " +
            "WHERE lockId = :lockId AND sourceType = :sourceType AND sourceId = :sourceId AND startWallMs = :startWallMs"
    )
    suspend fun deleteIfOwnerMatches(
        lockId: String,
        sourceType: String,
        sourceId: String,
        startWallMs: Long
    ): Int

    @Query(
        "DELETE FROM strict_lock_state " +
            "WHERE lockId = :lockId AND sourceType = :sourceType AND sourceId = :sourceId " +
            "AND startWallMs = :startWallMs AND startElapsedRealtimeMs = :startElapsedRealtimeMs " +
            "AND durationMs = :durationMs AND bootCountAtStart = :bootCountAtStart " +
            "AND accumulatedPreRebootMs = :accumulatedPreRebootMs"
    )
    suspend fun deleteIfClockMatches(
        lockId: String,
        sourceType: String,
        sourceId: String,
        startWallMs: Long,
        startElapsedRealtimeMs: Long,
        durationMs: Long,
        bootCountAtStart: Int,
        accumulatedPreRebootMs: Long
    ): Int

    @Query(
        "UPDATE strict_lock_state " +
            "SET startElapsedRealtimeMs = :newStartElapsedMs, " +
            "bootCountAtStart = :newBootCount, " +
            "accumulatedPreRebootMs = :newAccumulatedMs " +
            "WHERE lockId = :lockId AND sourceType = :sourceType AND sourceId = :sourceId " +
            "AND startWallMs = :expectedStartWallMs " +
            "AND startElapsedRealtimeMs = :expectedStartElapsedMs " +
            "AND durationMs = :expectedDurationMs " +
            "AND bootCountAtStart = :expectedBootCount " +
            "AND accumulatedPreRebootMs = :expectedAccumulatedMs"
    )
    suspend fun updateClockIfUnchanged(
        lockId: String,
        sourceType: String,
        sourceId: String,
        expectedStartWallMs: Long,
        expectedStartElapsedMs: Long,
        expectedDurationMs: Long,
        expectedBootCount: Int,
        expectedAccumulatedMs: Long,
        newStartElapsedMs: Long,
        newBootCount: Int,
        newAccumulatedMs: Long
    ): Int

    @Query("SELECT * FROM strict_lock_state")
    fun observeAllActive(): Flow<List<StrictLockStateEntity>>

    @Query("SELECT * FROM strict_lock_state")
    suspend fun getAllActive(): List<StrictLockStateEntity>

    @Query("SELECT * FROM strict_lock_state WHERE lockId = :lockId")
    suspend fun getById(lockId: String): StrictLockStateEntity?

    @Query("SELECT COUNT(*) > 0 FROM strict_lock_state")
    fun observeAnyActive(): Flow<Boolean>
}
