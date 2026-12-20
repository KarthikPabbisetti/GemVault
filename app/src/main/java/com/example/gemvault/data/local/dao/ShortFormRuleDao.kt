package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import kotlinx.coroutines.flow.Flow

@Dao
interface ShortFormRuleDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: ShortFormRuleEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rules: List<ShortFormRuleEntity>)

    @Query("SELECT * FROM short_form_rules ORDER BY platformKey ASC")
    fun observeAll(): Flow<List<ShortFormRuleEntity>>

    @Query("SELECT * FROM short_form_rules ORDER BY platformKey ASC")
    suspend fun getAll(): List<ShortFormRuleEntity>

    @Query("SELECT * FROM short_form_rules WHERE platformKey = :platform")
    suspend fun getByPlatform(platform: ShortFormPlatform): ShortFormRuleEntity?

    @Query("UPDATE short_form_rules SET isEnabled = :enabled WHERE platformKey = :platform")
    suspend fun setEnabled(platform: ShortFormPlatform, enabled: Boolean)

    @Query("UPDATE short_form_rules SET blockMode = :mode WHERE platformKey = :platform")
    suspend fun setBlockMode(platform: ShortFormPlatform, mode: ShortFormBlockMode)

    @Query(
        "UPDATE short_form_rules SET usedTodayMs = :usedTodayMs, lastResetDayKey = :dayKey " +
            "WHERE platformKey = :platform"
    )
    suspend fun updateUsage(platform: ShortFormPlatform, usedTodayMs: Long, dayKey: String)
}
