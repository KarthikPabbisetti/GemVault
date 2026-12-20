package com.example.gemvault.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.gemvault.data.local.dao.AppCategoryDao
import com.example.gemvault.data.local.dao.AppLimitDao
import com.example.gemvault.data.local.dao.DailyUsageSnapshotDao
import com.example.gemvault.data.local.dao.FocusSessionDao
import com.example.gemvault.data.local.dao.FocusTagDao
import com.example.gemvault.data.local.dao.ScheduleDao
import com.example.gemvault.data.local.dao.ShortFormRuleDao
import com.example.gemvault.data.local.dao.StreakRecordDao
import com.example.gemvault.data.local.dao.StrictLockStateDao
import com.example.gemvault.data.local.dao.WebsiteRuleDao
import com.example.gemvault.data.local.dao.YtChannelWhitelistDao
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.usage.AppCategoryClassifier
import java.time.LocalDate

@Database(
    entities = [
        FocusSessionEntity::class,
        FocusTagEntity::class,
        ScheduleEntity::class,
        AppCategoryEntity::class,
        AppLimitEntity::class,
        ShortFormRuleEntity::class,
        YtChannelWhitelistEntity::class,
        WebsiteRuleEntity::class,
        DailyUsageSnapshotEntity::class,
        StreakRecordEntity::class,
        StrictLockStateEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class GemVaultDatabase : RoomDatabase() {

    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun focusTagDao(): FocusTagDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun appCategoryDao(): AppCategoryDao
    abstract fun appLimitDao(): AppLimitDao
    abstract fun shortFormRuleDao(): ShortFormRuleDao
    abstract fun ytChannelWhitelistDao(): YtChannelWhitelistDao
    abstract fun websiteRuleDao(): WebsiteRuleDao
    abstract fun dailyUsageSnapshotDao(): DailyUsageSnapshotDao
    abstract fun streakRecordDao(): StreakRecordDao
    abstract fun strictLockStateDao(): StrictLockStateDao

    companion object {
        const val DATABASE_NAME = "gemvault_focus.db"

        @Volatile
        private var INSTANCE: GemVaultDatabase? = null

        @Volatile
        private var boundAppContext: Context? = null

        val DEFAULT_FOCUS_TAGS: List<FocusTagEntity> = listOf(
            FocusTagEntity(id = 1L, name = "Untagged", colorHex = "#8EE065", isArchived = false, sortOrder = 0),
            FocusTagEntity(id = 2L, name = "Physics", colorHex = "#38BDF8", isArchived = false, sortOrder = 1),
            FocusTagEntity(id = 3L, name = "Chemistry", colorHex = "#A855F7", isArchived = false, sortOrder = 2),
            FocusTagEntity(id = 4L, name = "Maths", colorHex = "#F59E0B", isArchived = false, sortOrder = 3),
            FocusTagEntity(id = 5L, name = "Computer Science", colorHex = "#22C55E", isArchived = false, sortOrder = 4)
        )

        fun defaultShortFormRules(dayKey: String = LocalDate.now().toString()): List<ShortFormRuleEntity> =
            ShortFormPlatform.entries.map { platform ->
                ShortFormRuleEntity(
                    platformKey = platform,
                    isEnabled = platform == ShortFormPlatform.YT_SHORTS || platform == ShortFormPlatform.IG_REELS,
                    blockMode = ShortFormBlockMode.STRICT_BLOCK,
                    dailyLimitMs = 0L,
                    usedTodayMs = 0L,
                    lastResetDayKey = dayKey
                )
            }

        fun getInstance(context: Context): GemVaultDatabase {
            val appCtx = context.applicationContext
            val existing = INSTANCE
            if (existing != null && boundAppContext === appCtx) {
                return existing
            }
            return synchronized(this) {
                val locked = INSTANCE
                if (locked != null && boundAppContext === appCtx) {
                    locked
                } else {
                    if (locked != null && boundAppContext !== appCtx) {
                        runCatching { locked.close() }
                    }
                    Room.databaseBuilder(
                        appCtx,
                        GemVaultDatabase::class.java,
                        DATABASE_NAME
                    )
                        .addCallback(SeedCallback())
                        .build()
                        .also {
                            boundAppContext = appCtx
                            INSTANCE = it
                        }
                }
            }
        }

        internal fun resetForTest() {
            synchronized(this) {
                runCatching { INSTANCE?.close() }
                INSTANCE = null
                boundAppContext = null
            }
        }

        /**
         * Creates an in-memory [GemVaultDatabase] with pre-seeded tags and default rules
         * for unit testing.
         */
        fun createInMemory(context: Context): GemVaultDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                GemVaultDatabase::class.java
            )
                .allowMainThreadQueries()
                .addCallback(SeedCallback())
                .build()
        }

        class SeedCallback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                DEFAULT_FOCUS_TAGS.forEach { tag ->
                    db.execSQL(
                        "INSERT OR IGNORE INTO focus_tags (id, name, colorHex, isArchived, sortOrder) VALUES (?, ?, ?, ?, ?)",
                        arrayOf<Any>(tag.id, tag.name, tag.colorHex, if (tag.isArchived) 1 else 0, tag.sortOrder)
                    )
                }
                val today = LocalDate.now().toString()
                defaultShortFormRules(today).forEach { rule ->
                    db.execSQL(
                        "INSERT OR IGNORE INTO short_form_rules " +
                            "(platformKey, isEnabled, blockMode, dailyLimitMs, usedTodayMs, lastResetDayKey) " +
                            "VALUES (?, ?, ?, ?, ?, ?)",
                        arrayOf<Any>(
                            rule.platformKey.name,
                            if (rule.isEnabled) 1 else 0,
                            rule.blockMode.name,
                            rule.dailyLimitMs,
                            rule.usedTodayMs,
                            rule.lastResetDayKey
                        )
                    )
                }
                AppCategoryClassifier.defaultEntities().forEach { cat ->
                    db.execSQL(
                        "INSERT OR IGNORE INTO app_categories " +
                            "(packageName, bucket, isUserOverridden, isAlwaysAllowed, updatedAtMs) " +
                            "VALUES (?, ?, ?, ?, ?)",
                        arrayOf<Any>(
                            cat.packageName,
                            cat.bucket.name,
                            if (cat.isUserOverridden) 1 else 0,
                            if (cat.isAlwaysAllowed) 1 else 0,
                            cat.updatedAtMs
                        )
                    )
                }
            }
        }
    }
}
