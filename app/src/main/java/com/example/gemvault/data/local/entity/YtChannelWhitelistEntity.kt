package com.example.gemvault.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "yt_channel_whitelist",
    indices = [Index(value = ["normalizedKey"], unique = true)]
)
data class YtChannelWhitelistEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val displayName: String,
    val channelHandle: String,
    val normalizedKey: String
)
