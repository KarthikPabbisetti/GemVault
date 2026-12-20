package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.FocusTagEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusTagDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tag: FocusTagEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(tags: List<FocusTagEntity>)

    @Query("SELECT * FROM focus_tags WHERE isArchived = 0 ORDER BY sortOrder ASC, id ASC")
    fun observeActiveTags(): Flow<List<FocusTagEntity>>

    @Query("SELECT * FROM focus_tags ORDER BY sortOrder ASC, id ASC")
    fun observeAllTags(): Flow<List<FocusTagEntity>>

    @Query("SELECT * FROM focus_tags ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllTags(): List<FocusTagEntity>

    @Query("SELECT * FROM focus_tags WHERE id = :id")
    suspend fun getById(id: Long): FocusTagEntity?

    @Query("UPDATE focus_tags SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean)

    @Query("SELECT COUNT(*) FROM focus_tags")
    suspend fun count(): Int
}
