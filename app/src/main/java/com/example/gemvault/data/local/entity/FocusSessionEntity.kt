package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus

@Entity(
    tableName = "focus_sessions",
    indices = [
        Index(value = ["dayKey"]),
        Index(value = ["status"]),
        Index(value = ["tagId"])
    ]
)
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val mode: FocusMode,
    val tagId: Long,
    val targetDurationMs: Long,
    val actualDurationMs: Long,
    val pauseCount: Int = 0,
    val completedPomodoroRounds: Int = 0,
    val isStrictMode: Boolean = false,
    val status: FocusSessionStatus,
    val dayKey: String,
    val startWallMs: Long,
    val endWallMs: Long? = null
)
