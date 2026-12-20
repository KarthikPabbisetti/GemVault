package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.gemvault.data.local.model.AppBucket

@Entity(tableName = "app_categories")
data class AppCategoryEntity(
    @PrimaryKey
    val packageName: String,
    val bucket: AppBucket,
    val isUserOverridden: Boolean = false,
    val isAlwaysAllowed: Boolean = false,
    val updatedAtMs: Long
)
