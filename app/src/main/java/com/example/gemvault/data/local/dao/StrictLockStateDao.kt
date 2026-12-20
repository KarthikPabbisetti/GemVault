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

    @Query("DELETE FROM strict_lock_state WHERE lockId = :lockId")
    suspend fun deleteById(lockId: String)

    @Query("SELECT * FROM strict_lock_state")
    fun observeAllActive(): Flow<List<StrictLockStateEntity>>

    @Query("SELECT * FROM strict_lock_state")
    suspend fun getAllActive(): List<StrictLockStateEntity>

    @Query("SELECT * FROM strict_lock_state WHERE lockId = :lockId")
    suspend fun getById(lockId: String): StrictLockStateEntity?

    @Query("SELECT COUNT(*) > 0 FROM strict_lock_state")
    fun observeAnyActive(): Flow<Boolean>
}
