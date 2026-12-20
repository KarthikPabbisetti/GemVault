package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType

@Entity(
    tableName = "schedules",
    indices = [
        Index(value = ["type"]),
        Index(value = ["isEnabled"]),
        Index(value = ["tagId"])
    ]
)
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val emoji: String,
    val type: ScheduleType,
    val daysOfWeekBitmask: Int,
    val oneTimeDateKey: String? = null,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val tagId: Long = 1L,
    val isStrict: Boolean = false,
    val ringStartAlarm: Boolean = false,
    val isEnabled: Boolean = true,
    val status: ScheduleStatus = ScheduleStatus.SCHEDULED,
    val snoozedUntilMs: Long? = null,
    val blockedPackagesJson: String = "[]"
)
