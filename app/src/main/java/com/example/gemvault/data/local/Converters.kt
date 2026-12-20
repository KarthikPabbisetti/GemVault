package com.example.gemvault.data.local

import androidx.room.TypeConverter
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType

class Converters {

    @TypeConverter
    fun fromFocusMode(value: FocusMode): String = value.name

    @TypeConverter
    fun toFocusMode(value: String): FocusMode = FocusMode.valueOf(value)

    @TypeConverter
    fun fromFocusSessionStatus(value: FocusSessionStatus): String = value.name

    @TypeConverter
    fun toFocusSessionStatus(value: String): FocusSessionStatus = FocusSessionStatus.valueOf(value)

    @TypeConverter
    fun fromScheduleType(value: ScheduleType): String = value.name

    @TypeConverter
    fun toScheduleType(value: String): ScheduleType = ScheduleType.valueOf(value)

    @TypeConverter
    fun fromScheduleStatus(value: ScheduleStatus): String = value.name

    @TypeConverter
    fun toScheduleStatus(value: String): ScheduleStatus = ScheduleStatus.valueOf(value)

    @TypeConverter
    fun fromAppBucket(value: AppBucket): String = value.name

    @TypeConverter
    fun toAppBucket(value: String): AppBucket = AppBucket.valueOf(value)

    @TypeConverter
    fun fromShortFormPlatform(value: ShortFormPlatform): String = value.name

    @TypeConverter
    fun toShortFormPlatform(value: String): ShortFormPlatform = ShortFormPlatform.valueOf(value)

    @TypeConverter
    fun fromShortFormBlockMode(value: ShortFormBlockMode): String = value.name

    @TypeConverter
    fun toShortFormBlockMode(value: String): ShortFormBlockMode = ShortFormBlockMode.valueOf(value)

    @TypeConverter
    fun fromWebsiteRuleType(value: WebsiteRuleType): String = value.name

    @TypeConverter
    fun toWebsiteRuleType(value: String): WebsiteRuleType = WebsiteRuleType.valueOf(value)
}
