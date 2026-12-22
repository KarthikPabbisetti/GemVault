package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.model.FocusSessionStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusSessionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: FocusSessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNew(session: FocusSessionEntity): Long

    @Update
    suspend fun update(session: FocusSessionEntity)

    @Query(
        "UPDATE focus_sessions " +
            "SET tagId = :tagId, " +
            "targetDurationMs = :targetDurationMs, " +
            "actualDurationMs = :actualDurationMs, " +
            "pauseCount = :pauseCount, " +
            "completedPomodoroRounds = :completedPomodoroRounds, " +
            "isStrictMode = :isStrictMode, " +
            "status = :terminalStatus, " +
            "endWallMs = :endWallMs " +
            "WHERE id = :id AND startWallMs = :expectedStartWallMs AND status = 'RUNNING'"
    )
    suspend fun finalizeIfRunning(
        id: Long,
        expectedStartWallMs: Long,
        tagId: Long,
        targetDurationMs: Long,
        actualDurationMs: Long,
        pauseCount: Int,
        completedPomodoroRounds: Int,
        isStrictMode: Boolean,
        terminalStatus: FocusSessionStatus,
        endWallMs: Long
    ): Int

    @Query(
        "DELETE FROM focus_sessions " +
            "WHERE id = :id AND startWallMs = :expectedStartWallMs AND status = 'RUNNING'"
    )
    suspend fun discardIfRunning(id: Long, expectedStartWallMs: Long): Int

    @Query("SELECT * FROM focus_sessions WHERE id = :id")
    suspend fun getById(id: Long): FocusSessionEntity?

    @Query("DELETE FROM focus_sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM focus_sessions WHERE status = 'RUNNING'")
    suspend fun deleteAllRunning()

    @Query("SELECT * FROM focus_sessions WHERE status = 'RUNNING' ORDER BY startWallMs DESC LIMIT 1")
    fun observeRunningSession(): Flow<FocusSessionEntity?>

    @Query("SELECT * FROM focus_sessions WHERE status = 'RUNNING' ORDER BY startWallMs DESC LIMIT 1")
    suspend fun getRunningSession(): FocusSessionEntity?

    @Query("SELECT * FROM focus_sessions WHERE status = 'RUNNING' ORDER BY startWallMs DESC, id DESC")
    suspend fun getAllRunning(): List<FocusSessionEntity>

    @Query("SELECT * FROM focus_sessions WHERE dayKey = :dayKey ORDER BY startWallMs DESC")
    fun observeForDay(dayKey: String): Flow<List<FocusSessionEntity>>

    @Query(
        "SELECT COALESCE(SUM(actualDurationMs), 0) FROM focus_sessions " +
            "WHERE dayKey = :dayKey AND status = 'COMPLETED'"
    )
    fun observeTotalFocusedMsForDay(dayKey: String): Flow<Long>

    @Query(
        "SELECT COALESCE(SUM(actualDurationMs), 0) FROM focus_sessions " +
            "WHERE dayKey = :dayKey AND status = 'COMPLETED'"
    )
    suspend fun getTotalFocusedMsForDay(dayKey: String): Long

    @Query("SELECT * FROM focus_sessions ORDER BY startWallMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 30): Flow<List<FocusSessionEntity>>

    @Query("SELECT * FROM focus_sessions WHERE dayKey BETWEEN :startDayKey AND :endDayKey ORDER BY startWallMs DESC")
    suspend fun getBetweenDays(startDayKey: String, endDayKey: String): List<FocusSessionEntity>

    @Query(
        "SELECT * FROM focus_sessions " +
            "WHERE dayKey BETWEEN :startDayKey AND :endDayKey AND status = 'COMPLETED' " +
            "ORDER BY startWallMs DESC"
    )
    fun observeCompletedBetweenDays(startDayKey: String, endDayKey: String): Flow<List<FocusSessionEntity>>
}
