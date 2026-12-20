package com.example.gemvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.model.AppBucket
import kotlinx.coroutines.flow.Flow

@Dao
interface AppCategoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(category: AppCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(categories: List<AppCategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(categories: List<AppCategoryEntity>)

    @Query("SELECT * FROM app_categories WHERE packageName = :packageName")
    suspend fun getByPackage(packageName: String): AppCategoryEntity?

    @Query("SELECT * FROM app_categories ORDER BY packageName ASC")
    fun observeAll(): Flow<List<AppCategoryEntity>>

    @Query("SELECT * FROM app_categories WHERE bucket = :bucket ORDER BY packageName ASC")
    fun observeByBucket(bucket: AppBucket): Flow<List<AppCategoryEntity>>

    @Query("DELETE FROM app_categories WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}
