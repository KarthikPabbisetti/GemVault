package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.StreakRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StreakRecordDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: StreakRecordEntity)

    @Query("SELECT * FROM streak_records WHERE dayKey = :dayKey")
    suspend fun getByDay(dayKey: String): StreakRecordEntity?

    @Query("SELECT * FROM streak_records ORDER BY dayKey DESC LIMIT 1")
    fun observeLatest(): Flow<StreakRecordEntity?>

    @Query("SELECT * FROM streak_records ORDER BY dayKey DESC LIMIT :limit")
    fun observeRecent(limit: Int = 30): Flow<List<StreakRecordEntity>>

    @Query("SELECT * FROM streak_records WHERE dayKey LIKE :yearMonthPrefix || '%' ORDER BY dayKey ASC")
    fun observeForMonth(yearMonthPrefix: String): Flow<List<StreakRecordEntity>>

    @Query("SELECT * FROM streak_records ORDER BY dayKey ASC")
    fun observeAll(): Flow<List<StreakRecordEntity>>
}
