package com.example.gemvault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GemVaultDatabaseDaoTest {

    private lateinit var db: GemVaultDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = GemVaultDatabase.createInMemory(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun preSeededFocusTagsAndShortFormRulesExistOnCreate() = runTest {
        val tags = db.focusTagDao().getAllTags()
        assertEquals(
            listOf("Untagged", "Physics", "Chemistry", "Maths", "Computer Science"),
            tags.map { it.name }
        )

        val rules = db.shortFormRuleDao().getAll()
        assertEquals(4, rules.size)
        assertTrue(rules.any { it.platformKey == ShortFormPlatform.YT_SHORTS && it.isEnabled })
        assertTrue(rules.any { it.platformKey == ShortFormPlatform.IG_REELS && it.isEnabled })
        assertTrue(rules.any { it.platformKey == ShortFormPlatform.FB_REELS && !it.isEnabled })
        assertTrue(rules.any { it.platformKey == ShortFormPlatform.SNAP_SPOTLIGHT && !it.isEnabled })
    }

    @Test
    fun focusSessionDao_tracksRunningAndSumsCompletedOnly() = runTest {
        val dao = db.focusSessionDao()
        val runningId = dao.upsert(
            FocusSessionEntity(
                mode = FocusMode.POMODORO,
                tagId = 2L,
                targetDurationMs = 1_500_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-07",
                startWallMs = 1_000L
            )
        )
        assertEquals(runningId, dao.getRunningSession()?.id)

        dao.upsert(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 3L,
                targetDurationMs = 1_800_000L,
                actualDurationMs = 1_800_000L,
                status = FocusSessionStatus.COMPLETED,
                dayKey = "2026-12-07",
                startWallMs = 2_000L,
                endWallMs = 1_802_000L
            )
        )
        dao.upsert(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 4L,
                targetDurationMs = 1_800_000L,
                actualDurationMs = 600_000L,
                status = FocusSessionStatus.ABANDONED,
                dayKey = "2026-12-07",
                startWallMs = 3_000L,
                endWallMs = 603_000L
            )
        )

        // Only completed session contributes to focused total
        assertEquals(1_800_000L, dao.getTotalFocusedMsForDay("2026-12-07"))

        val running = dao.getById(runningId)!!
        dao.update(
            running.copy(
                actualDurationMs = 1_500_000L,
                completedPomodoroRounds = 1,
                status = FocusSessionStatus.COMPLETED,
                endWallMs = 1_501_000L
            )
        )
        assertNull(dao.getRunningSession())
        assertEquals(3_300_000L, dao.observeTotalFocusedMsForDay("2026-12-07").first())

        val shortId = dao.upsert(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 1_500_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-07",
                startWallMs = 4_000L
            )
        )
        assertNotNull(dao.getById(shortId))
        dao.deleteById(shortId)
        assertNull(dao.getById(shortId))
        assertEquals(3_300_000L, dao.getTotalFocusedMsForDay("2026-12-07"))
    }

    @Test
    fun focusTagDao_archivesAndFiltersActiveTags() = runTest {
        val dao = db.focusTagDao()
        val id = dao.upsert(
            FocusTagEntity(
                name = "Organic Chem",
                colorHex = "#EC4899",
                isArchived = false,
                sortOrder = 5
            )
        )
        assertTrue(dao.observeActiveTags().first().any { it.id == id })

        dao.setArchived(id, true)
        assertFalse(dao.observeActiveTags().first().any { it.id == id })
        assertTrue(dao.observeAllTags().first().any { it.id == id && it.isArchived })
    }

    @Test
    fun scheduleDao_crudAndStatusTransitions() = runTest {
        val dao = db.scheduleDao()
        val id = dao.upsert(
            ScheduleEntity(
                title = "Morning Study",
                emoji = "📚",
                type = ScheduleType.RECURRING,
                daysOfWeekBitmask = 127,
                startMinuteOfDay = 360,
                endMinuteOfDay = 480,
                tagId = 2L,
                isStrict = true,
                ringStartAlarm = true
            )
        )
        dao.updateStatus(id, ScheduleStatus.PAUSED, snoozedUntilMs = 99_999L)
        val loaded = dao.getById(id)
        assertNotNull(loaded)
        assertEquals(ScheduleStatus.PAUSED, loaded?.status)
        assertEquals(99_999L, loaded?.snoozedUntilMs)

        dao.setEnabled(id, false)
        assertTrue(dao.getEnabled().isEmpty())

        dao.deleteById(id)
        assertEquals(0, dao.count())
    }

    @Test
    fun appCategoryAndLimitDaos_upsertAndAggregate() = runTest {
        val categoryDao = db.appCategoryDao()
        categoryDao.upsert(
            AppCategoryEntity(
                packageName = "com.instagram.android",
                bucket = AppBucket.DISTRACTING,
                isUserOverridden = true,
                isAlwaysAllowed = false,
                updatedAtMs = 1_000L
            )
        )
        categoryDao.upsert(
            AppCategoryEntity(
                packageName = "org.khanacademy.android",
                bucket = AppBucket.PRODUCTIVE,
                isUserOverridden = false,
                isAlwaysAllowed = true,
                updatedAtMs = 1_000L
            )
        )
        val distracting = categoryDao.observeByBucket(AppBucket.DISTRACTING).first()
        assertTrue(distracting.any { it.packageName == "com.instagram.android" && it.isUserOverridden })
        assertTrue(distracting.any { it.packageName == "com.google.android.youtube" })
        assertTrue(categoryDao.getByPackage("com.phonepe.app")?.isAlwaysAllowed == true)
        assertEquals(
            AppBucket.PRODUCTIVE,
            categoryDao.getByPackage("org.khanacademy.android")?.bucket
        )

        val limitDao = db.appLimitDao()
        limitDao.upsert(
            AppLimitEntity(
                packageName = "com.instagram.android",
                dailyBudgetMs = 900_000L,
                isEnabled = true,
                mindfulPauseEnabled = true,
                pauseDurationSec = 7,
                lastResetDayKey = "2026-12-07"
            )
        )
        limitDao.addEmergencyMinutes("com.instagram.android", 5, "2026-12-07")
        assertEquals(5, limitDao.getByPackage("com.instagram.android")?.emergencyMinutesUsedToday)
    }

    @Test
    fun shortFormYtWhitelistAndWebsiteRuleDaos_enforceQueriesAndStrictDeleteGuard() = runTest {
        val shortDao = db.shortFormRuleDao()
        shortDao.setBlockMode(ShortFormPlatform.IG_REELS, ShortFormBlockMode.PATTERN_BREAK)
        shortDao.updateUsage(ShortFormPlatform.IG_REELS, 120_000L, "2026-12-07")
        val ig = shortDao.getByPlatform(ShortFormPlatform.IG_REELS)
        assertEquals(ShortFormBlockMode.PATTERN_BREAK, ig?.blockMode)
        assertEquals(120_000L, ig?.usedTodayMs)

        val ytDao = db.ytChannelWhitelistDao()
        val channelId = ytDao.upsert(
            YtChannelWhitelistEntity(
                displayName = "Physics Wallah",
                channelHandle = "@PhysicsWallah",
                normalizedKey = "physicswallah"
            )
        )
        assertTrue(ytDao.existsByNormalizedKey("physicswallah"))
        ytDao.deleteById(channelId)
        assertFalse(ytDao.existsByNormalizedKey("physicswallah"))

        val webDao = db.websiteRuleDao()
        val lockedId = webDao.upsert(
            WebsiteRuleEntity(
                pattern = "reddit.com",
                ruleType = WebsiteRuleType.BLOCK,
                isStrictLocked = true
            )
        )
        val unlockedId = webDao.upsert(
            WebsiteRuleEntity(
                pattern = "ncert.nic.in",
                ruleType = WebsiteRuleType.STUDY_WHITELIST,
                isStrictLocked = false
            )
        )
        assertEquals(0, webDao.deleteIfUnlocked(lockedId))
        assertEquals(1, webDao.deleteIfUnlocked(unlockedId))
        assertEquals(1, webDao.count())
    }

    @Test
    fun dailyUsageStreakAndStrictLockDaos_persistAndQueryCleanly() = runTest {
        val usageDao = db.dailyUsageSnapshotDao()
        usageDao.upsertAll(
            listOf(
                DailyUsageSnapshotEntity(
                    dayKey = "2026-12-07",
                    packageName = "org.khanacademy.android",
                    foregroundMs = 2_400_000L,
                    launchCount = 4,
                    blockedAttemptCount = 0,
                    bucketSnapshot = AppBucket.PRODUCTIVE,
                    lastSyncedMs = 5_000L
                ),
                DailyUsageSnapshotEntity(
                    dayKey = "2026-12-07",
                    packageName = "com.instagram.android",
                    foregroundMs = 600_000L,
                    launchCount = 9,
                    blockedAttemptCount = 3,
                    bucketSnapshot = AppBucket.DISTRACTING,
                    lastSyncedMs = 5_000L
                )
            )
        )
        assertEquals(3_000_000L, usageDao.observeTotalScreenTimeMsForDay("2026-12-07").first())
        assertEquals(
            2_400_000L,
            usageDao.observeBucketMsForDay("2026-12-07", AppBucket.PRODUCTIVE).first()
        )
        assertEquals(
            600_000L,
            usageDao.observeBucketMsForDay("2026-12-07", AppBucket.DISTRACTING).first()
        )

        val streakDao = db.streakRecordDao()
        streakDao.upsert(
            StreakRecordEntity(
                dayKey = "2026-12-07",
                focusMinutesLogged = 480,
                dailyGoalMinutes = 480,
                goalMet = true,
                limitsRespected = true,
                schedulesCompleted = 2,
                currentStreakCount = 5
            )
        )
        assertEquals(5, streakDao.observeLatest().first()?.currentStreakCount)
        assertEquals(1, streakDao.observeForMonth("2026-12").first().size)

        val lockDao = db.strictLockStateDao()
        lockDao.upsert(
            StrictLockStateEntity(
                lockId = "focus_1",
                sourceType = "FOCUS_SESSION",
                sourceId = "1",
                startWallMs = 10_000L,
                startElapsedRealtimeMs = 2_000L,
                durationMs = 3_600_000L,
                bootCountAtStart = 4,
                hideHomeScreen = true,
                blockSplitScreen = true,
                blockFloatingWindow = true,
                uninstallProtected = true
            )
        )
        assertTrue(lockDao.observeAnyActive().first())
        lockDao.deleteById("focus_1")
        assertFalse(lockDao.observeAnyActive().first())
    }
}
