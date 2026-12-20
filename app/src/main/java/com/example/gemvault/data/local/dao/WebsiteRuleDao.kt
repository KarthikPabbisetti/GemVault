package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.model.WebsiteRuleType
import kotlinx.coroutines.flow.Flow

@Dao
interface WebsiteRuleDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: WebsiteRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<WebsiteRuleEntity>)

    @Query("DELETE FROM website_rules WHERE id = :id AND isStrictLocked = 0")
    suspend fun deleteIfUnlocked(id: Long): Int

    @Query("SELECT * FROM website_rules ORDER BY isBuiltIn ASC, id DESC")
    fun observeAll(): Flow<List<WebsiteRuleEntity>>

    @Query("SELECT * FROM website_rules ORDER BY isBuiltIn ASC, id DESC")
    suspend fun getAll(): List<WebsiteRuleEntity>

    @Query("SELECT * FROM website_rules WHERE ruleType = :ruleType ORDER BY pattern ASC")
    fun observeByType(ruleType: WebsiteRuleType): Flow<List<WebsiteRuleEntity>>

    @Query("UPDATE website_rules SET isStrictLocked = :locked WHERE id = :id")
    suspend fun setStrictLocked(id: Long, locked: Boolean)

    @Query("SELECT COUNT(*) FROM website_rules")
    suspend fun count(): Int
}
