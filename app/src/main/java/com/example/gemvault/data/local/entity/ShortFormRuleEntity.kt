package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform

@Entity(tableName = "short_form_rules")
data class ShortFormRuleEntity(
    @PrimaryKey
    val platformKey: ShortFormPlatform,
    val isEnabled: Boolean = true,
    val blockMode: ShortFormBlockMode = ShortFormBlockMode.STRICT_BLOCK,
    val dailyLimitMs: Long = 0L,
    val usedTodayMs: Long = 0L,
    val lastResetDayKey: String
)
