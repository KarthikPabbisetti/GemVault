package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.gemvault.data.local.model.WebsiteRuleType

@Entity(
    tableName = "website_rules",
    indices = [
        Index(value = ["ruleType"]),
        Index(value = ["pattern"])
    ]
)
data class WebsiteRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val pattern: String,
    val ruleType: WebsiteRuleType,
    val isStrictLocked: Boolean = false,
    val isBuiltIn: Boolean = false
)
