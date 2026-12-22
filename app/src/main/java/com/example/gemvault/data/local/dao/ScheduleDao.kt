package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.model.ScheduleStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduleDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(schedule: ScheduleEntity): Long

    @Update
    suspend fun update(schedule: ScheduleEntity)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM schedules ORDER BY startMinuteOfDay ASC, id ASC")
    fun observeAll(): Flow<List<ScheduleEntity>>

    @Query("SELECT * FROM schedules ORDER BY startMinuteOfDay ASC, id ASC")
    suspend fun getAll(): List<ScheduleEntity>

    @Query("SELECT * FROM schedules WHERE isEnabled = 1 ORDER BY startMinuteOfDay ASC, id ASC")
    fun observeEnabled(): Flow<List<ScheduleEntity>>

    @Query("SELECT * FROM schedules WHERE isEnabled = 1 ORDER BY startMinuteOfDay ASC, id ASC")
    suspend fun getEnabled(): List<ScheduleEntity>

    @Query("SELECT * FROM schedules WHERE id = :id")
    suspend fun getById(id: Long): ScheduleEntity?

    @Query("UPDATE schedules SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE schedules SET status = :status, snoozedUntilMs = :snoozedUntilMs WHERE id = :id")
    suspend fun updateStatus(id: Long, status: ScheduleStatus, snoozedUntilMs: Long? = null)

    @Query(
        "UPDATE schedules SET isEnabled = :enabled, status = :newStatus, snoozedUntilMs = NULL " +
            "WHERE id = :id AND isEnabled = :expectedEnabled"
    )
    suspend fun setEnabledIfCurrent(
        id: Long,
        expectedEnabled: Boolean,
        enabled: Boolean,
        newStatus: ScheduleStatus
    ): Int

    @Query(
        "UPDATE schedules SET status = 'ACTIVE', snoozedUntilMs = NULL " +
            "WHERE id = :id AND isEnabled = 1 AND status = :expectedStatus " +
            "AND (snoozedUntilMs IS NULL OR snoozedUntilMs <= :nowMs)"
    )
    suspend fun activateIfEligible(
        id: Long,
        expectedStatus: ScheduleStatus,
        nowMs: Long
    ): Int

    @Query(
        "UPDATE schedules SET status = 'SCHEDULED', snoozedUntilMs = NULL " +
            "WHERE id = :id AND status = 'ACTIVE' AND isEnabled = 1 AND type <> 'ONE_TIME' " +
            "AND (snoozedUntilMs IS NULL OR snoozedUntilMs <= :nowMs)"
    )
    suspend fun completeRecurringIfActive(id: Long, nowMs: Long): Int

    @Query(
        "UPDATE schedules SET status = 'ENDED', isEnabled = 0, snoozedUntilMs = NULL " +
            "WHERE id = :id AND status = 'ACTIVE' AND isEnabled = 1 AND type = 'ONE_TIME' " +
            "AND (snoozedUntilMs IS NULL OR snoozedUntilMs <= :nowMs)"
    )
    suspend fun completeOneTimeIfActive(id: Long, nowMs: Long): Int

    @Query(
        "UPDATE schedules SET status = 'PAUSED', snoozedUntilMs = :snoozedUntilMs " +
            "WHERE id = :id AND isEnabled = 1 AND status = :expectedStatus"
    )
    suspend fun snoozeIfCurrent(
        id: Long,
        expectedStatus: ScheduleStatus,
        snoozedUntilMs: Long
    ): Int

    @Query(
        "DELETE FROM schedules " +
            "WHERE id = :id AND status = :expectedStatus AND isEnabled = :expectedEnabled"
    )
    suspend fun deleteIfCurrent(
        id: Long,
        expectedStatus: ScheduleStatus,
        expectedEnabled: Boolean
    ): Int

    @Query("SELECT COUNT(*) FROM schedules")
    suspend fun count(): Int
}
