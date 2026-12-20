package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.AppLimitEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AppLimitDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(limit: AppLimitEntity)

    @Query("SELECT * FROM app_limits ORDER BY packageName ASC")
    fun observeAll(): Flow<List<AppLimitEntity>>

    @Query("SELECT * FROM app_limits WHERE isEnabled = 1 ORDER BY packageName ASC")
    fun observeEnabled(): Flow<List<AppLimitEntity>>

    @Query("SELECT * FROM app_limits WHERE packageName = :packageName")
    suspend fun getByPackage(packageName: String): AppLimitEntity?

    @Query("UPDATE app_limits SET isEnabled = :enabled WHERE packageName = :packageName")
    suspend fun setEnabled(packageName: String, enabled: Boolean)

    @Query("UPDATE app_limits SET dailyBudgetMs = :dailyBudgetMs WHERE packageName = :packageName")
    suspend fun updateBudget(packageName: String, dailyBudgetMs: Long)

    @Query("UPDATE app_limits SET mindfulPauseEnabled = :enabled WHERE packageName = :packageName")
    suspend fun setMindfulPauseEnabled(packageName: String, enabled: Boolean)

    @Query("UPDATE app_limits SET strictLockedUntilMs = :lockedUntilMs WHERE packageName = :packageName")
    suspend fun setStrictLockedUntil(packageName: String, lockedUntilMs: Long)

    @Query("DELETE FROM app_limits WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query(
        "UPDATE app_limits " +
            "SET emergencyMinutesUsedToday = CASE " +
            "WHEN lastResetDayKey = :dayKey THEN emergencyMinutesUsedToday + :minutes " +
            "ELSE :minutes END, " +
            "lastResetDayKey = :dayKey " +
            "WHERE packageName = :packageName"
    )
    suspend fun addEmergencyMinutes(packageName: String, minutes: Int, dayKey: String)
}
