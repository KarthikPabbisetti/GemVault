package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface YtChannelWhitelistDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: YtChannelWhitelistEntity): Long

    @Query("DELETE FROM yt_channel_whitelist WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM yt_channel_whitelist ORDER BY displayName ASC")
    fun observeAll(): Flow<List<YtChannelWhitelistEntity>>

    @Query("SELECT * FROM yt_channel_whitelist ORDER BY displayName ASC")
    suspend fun getAll(): List<YtChannelWhitelistEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM yt_channel_whitelist WHERE normalizedKey = :normalizedKey)")
    suspend fun existsByNormalizedKey(normalizedKey: String): Boolean
}
