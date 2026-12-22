package com.example.gemvault

import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.MultiWindowGuard
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.StreakCalculator
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.data.usage.UsageEventRecord
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_ACTIVITY_PAUSED
import com.example.gemvault.data.usage.UsageStatsStitcher.EVENT_ACTIVITY_RESUMED
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.computeStartsInLabel
import com.example.gemvault.ui.common.selectUpcomingSchedule
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuditRegressionFixesTest {

    @Before
    fun setUp() {
        BlockerEngineCoordinator.resetForTest()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
    }

    @After
    fun tearDown() {
        BlockerEngineCoordinator.resetForTest()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
    }

    @Test
    fun scheduleFormatters_secondCeiling_staleStatusOverride_oneTimeSelection_andExtraPolicyRoundTrip() {
        val now = LocalDateTime.of(2026, 12, 11, 9, 59, 20) // 40 seconds before 10:00
        val oneTimeSoon = ScheduleEntity(
            id = 1L,
            title = "Morning Exam Prep",
            emoji = "📚",
            type = ScheduleType.ONE_TIME,
            daysOfWeekBitmask = 0,
            oneTimeDateKey = "2026-12-11",
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 11 * 60,
            isEnabled = true,
            status = ScheduleStatus.SCHEDULED
        )
        // Must report "Starts in 1m" in the final minute (< 60s), never "Completed".
        assertEquals("Starts in 1m", computeStartsInLabel(oneTimeSoon, now))

        // Stale ScheduleStatus.ACTIVE outside window is ignored when ignoreStatus = true.
        val staleActiveLaterToday = oneTimeSoon.copy(
            startMinuteOfDay = 11 * 60,
            endMinuteOfDay = 12 * 60,
            status = ScheduleStatus.ACTIVE
        )
        assertEquals("Active now", computeStartsInLabel(staleActiveLaterToday, now, ignoreStatus = false))
        assertEquals("Starts in 1h 1m", computeStartsInLabel(staleActiveLaterToday, now, ignoreStatus = true))

        // selectUpcomingSchedule picks December 12 ONE_TIME over December 15 ONE_TIME.
        val dec15 = oneTimeSoon.copy(id = 2L, oneTimeDateKey = "2026-12-15")
        val dec12 = oneTimeSoon.copy(id = 3L, oneTimeDateKey = "2026-12-12")
        val chosen = selectUpcomingSchedule(listOf(dec15, dec12), now = now)
        assertEquals(3L, chosen?.id)

        // ScheduleExtraPolicy round-trips tone label, breaks, and ultra-focus flags cleanly.
        val originalPolicies = mapOf(
            7L to ScheduleExtraPolicy(
                scheduleId = 7L,
                alarmToneLabel = "Silent Banner",
                breakMinutes = 10,
                breakCount = 3,
                blockNotifications = true,
                blockHomeScreen = true
            ),
            9L to ScheduleExtraPolicy(
                scheduleId = 9L,
                alarmToneLabel = "Gentle | Bells",
                breakMinutes = 5,
                breakCount = 0,
                blockNotifications = false,
                blockHomeScreen = false
            )
        )
        val encoded = ScheduleExtraPolicy.encodeMap(originalPolicies)
        val decoded = ScheduleExtraPolicy.decodeMap(encoded)
        val expectedNormalized = originalPolicies.mapValues { (_, p) -> p.copy(blockHomeScreen = false) }
        assertEquals(expectedNormalized, decoded)
    }

    @Test
    fun appLimitDao_addEmergencyMinutesResetsOnNewDay_andDay2StrictLockEnforcesAfterBudgetHit() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val day1 = LocalDate.of(2026, 12, 10)
            val day2 = LocalDate.of(2026, 12, 11)
            val pkg = "com.example.social"
            db.appLimitDao().upsert(
                AppLimitEntity(
                    packageName = pkg,
                    dailyBudgetMs = 30 * 60_000L,
                    isEnabled = true,
                    lastResetDayKey = day1.toString()
                )
            )
            db.appLimitDao().addEmergencyMinutes(pkg, 5, day1.toString())
            db.appLimitDao().addEmergencyMinutes(pkg, 5, day1.toString())
            assertEquals(10, db.appLimitDao().getByPackage(pkg)?.emergencyMinutesUsedToday)

            // Advancing to day2 resets instead of accumulating day1's 10m!
            db.appLimitDao().addEmergencyMinutes(pkg, 5, day2.toString())
            val afterNewDay = db.appLimitDao().getByPackage(pkg)!!
            assertEquals(5, afterNewDay.emergencyMinutesUsedToday)
            assertEquals(day2.toString(), afterNewDay.lastResetDayKey)

            // Day-2 Strict Mode policy: editable before Day-2 usage hits budget, locked once reached.
            val day2Limit = AppLimitEntity(
                packageName = pkg,
                dailyBudgetMs = 30 * 60_000L,
                isEnabled = true,
                strictLockedUntilMs = 0L,
                lastResetDayKey = day2.toString()
            )
            val strictPolicy = AppLimitPolicy(packageName = pkg, strictMode = true, lastResetDayKey = day2.toString())
            val day2MorningMs = day2.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

            assertFalse(
                DailyLimitResetHelper.isLimitModificationLockedToday(
                    limit = day2Limit,
                    policy = strictPolicy,
                    usedTodayMs = 15 * 60_000L,
                    today = day2,
                    nowMs = day2MorningMs
                )
            )
            assertTrue(
                DailyLimitResetHelper.isLimitModificationLockedToday(
                    limit = day2Limit,
                    policy = strictPolicy,
                    usedTodayMs = 30 * 60_000L,
                    today = day2,
                    nowMs = day2MorningMs
                )
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun usageStatsStitcher_mergesOverlappingSamePackageActivities_andUsesOneHourLookback() {
        assertEquals(60 * 60_000L, UsageStatsStitcher.LOOKBACK_MS)
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 11)
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val endWindow = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val t1000 = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val t1010 = day.atTime(10, 10).atZone(zone).toInstant().toEpochMilli()
        val t1020 = day.atTime(10, 20).atZone(zone).toInstant().toEpochMilli()
        val t1030 = day.atTime(10, 30).atZone(zone).toInstant().toEpochMilli()

        // MainActivity [10:00..10:20] and PlayerActivity [10:10..10:30] overlap 10:10..10:20.
        // Total foreground time for YouTube must be 30 minutes, not 40 minutes.
        val events = listOf(
            UsageEventRecord("com.google.android.youtube", "MainActivity", EVENT_ACTIVITY_RESUMED, t1000),
            UsageEventRecord("com.google.android.youtube", "PlayerActivity", EVENT_ACTIVITY_RESUMED, t1010),
            UsageEventRecord("com.google.android.youtube", "MainActivity", EVENT_ACTIVITY_PAUSED, t1020),
            UsageEventRecord("com.google.android.youtube", "PlayerActivity", EVENT_ACTIVITY_PAUSED, t1030)
        )
        val stitched = UsageStatsStitcher.stitchEvents(
            events = events,
            startOfLocalDayMs = dayStart,
            endOfWindowMs = endWindow,
            isScreenInteractiveAtEnd = false
        )
        assertEquals(30 * 60_000L, stitched["com.google.android.youtube"]?.foregroundMs)
    }

    @Test
    fun focusEngine_clampsSleepDuration_preservesIndependentDetoxTimer_andLocksFullPomodoroDuration() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val coordinator = FocusEngineCoordinator.getInstance(context)
        val detoxPrefs = context.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val detoxStorage = DetoxTimerManager.SharedPrefsStorage(detoxPrefs)

        try {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }
            DetoxTimerManager.cancelTimer(detoxStorage, DetoxTimerManager.Platform.YOUTUBE)
            DirectBootLockStore.replaceAllFromEntities(context, emptyList(), SystemClock.elapsedRealtime(), System.currentTimeMillis())

            // 1) Pre-existing user-started YouTube Detox timer must stay active when Focus stop occurs.
            DetoxTimerManager.startTimer(
                storage = detoxStorage,
                platform = DetoxTimerManager.Platform.YOUTUBE,
                durationMillis = 30 * 60_000L,
                currentElapsed = SystemClock.elapsedRealtime(),
                bootCount = DetoxTimerManager.getCurrentBootCount(context)
            )
            val preExistingStarted = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.POMODORO,
                    pomodoroFocusMs = 25 * 60_000L,
                    pomodoroShortBreakMs = 5 * 60_000L,
                    pomodoroLongBreakMs = 15 * 60_000L,
                    pomodoroTotalRounds = 4,
                    ultraFocus = UltraFocusConfig(strictMode = true, youtubeStudyMode = true)
                )
            )
            // Multi-round strict lock must cover all 4 rounds (~115 min), not just Round 1 (25 min).
            val lock = DirectBootLockStore.loadAll(context).firstOrNull { it.lockId == "active_focus_session" }
            assertNotNull(lock)
            assertTrue("Expected multi-round strict duration >= 115m, got ${lock!!.durationMs}", lock.durationMs >= 115 * 60_000L)

            coordinator.stopSession(completedNaturally = true)
            val afterStopPreExisting = DetoxTimerManager.reconcileTimer(
                storage = detoxStorage,
                platform = DetoxTimerManager.Platform.YOUTUBE,
                currentElapsed = SystemClock.elapsedRealtime(),
                bootCount = DetoxTimerManager.getCurrentBootCount(context),
                persistCheckpoint = false
            )
            assertTrue("Pre-existing user Detox timer must survive Focus stop", afterStopPreExisting.isActive)
            assertNull(db.focusSessionDao().getRunningSession())

            // 2) Focus-owned YouTube Detox timer MUST cancel when Focus stops.
            DetoxTimerManager.cancelTimer(detoxStorage, DetoxTimerManager.Platform.YOUTUBE)
            val timerStart = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    ultraFocus = UltraFocusConfig(youtubeStudyMode = true)
                )
            )
            val ownedDuringFocus = DetoxTimerManager.reconcileTimer(
                storage = detoxStorage,
                platform = DetoxTimerManager.Platform.YOUTUBE,
                currentElapsed = SystemClock.elapsedRealtime(),
                bootCount = DetoxTimerManager.getCurrentBootCount(context),
                persistCheckpoint = false
            )
            assertTrue(ownedDuringFocus.isActive)

            // Simulate 5h device sleep/doze before tick -> logged focus duration must clamp to 25m!
            ShadowSystemClock.advanceBy(Duration.ofHours(5))
            val tickAfterSleep = coordinator.tick()
            assertNull(tickAfterSleep)
            val savedEntity = db.focusSessionDao().getById(timerStart.sessionId)
            assertNotNull(savedEntity)
            assertEquals(FocusSessionStatus.COMPLETED, savedEntity!!.status)
            assertEquals(25 * 60_000L, savedEntity.actualDurationMs)

            val afterFocusOwnedStop = DetoxTimerManager.reconcileTimer(
                storage = detoxStorage,
                platform = DetoxTimerManager.Platform.YOUTUBE,
                currentElapsed = SystemClock.elapsedRealtime(),
                bootCount = DetoxTimerManager.getCurrentBootCount(context),
                persistCheckpoint = false
            )
            assertFalse("Focus-owned Detox timer must cancel when Focus finishes", afterFocusOwnedStop.isActive)
        } finally {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = true)
            }
            DetoxTimerManager.cancelTimer(detoxStorage, DetoxTimerManager.Platform.YOUTUBE)
            DirectBootLockStore.replaceAllFromEntities(context, emptyList(), SystemClock.elapsedRealtime(), System.currentTimeMillis())
        }
    }

    @Test
    fun detoxShieldController_preventsDisablingStrictModeWhileTimerIsActive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = DetoxShieldController(context)
        val prefs = context.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
        try {
            DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            controller.setStrictMode(DetoxTimerManager.Platform.YOUTUBE, true)
            assertTrue(controller.startTimerDirectlyAfterAdminGranted(DetoxTimerManager.Platform.YOUTUBE, 15 * 60_000L))
            assertTrue(controller.uiState.value.ytStrictEnabled)

            // Attempt to disable strict mode while timer is active must be rejected.
            controller.setStrictMode(DetoxTimerManager.Platform.YOUTUBE, false)
            assertTrue(controller.uiState.value.ytStrictEnabled)
            assertTrue(controller.uiState.value.ytState.isActive)

            // Advancing past timer expiry allows turning strict mode off.
            ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
            controller.setStrictMode(DetoxTimerManager.Platform.YOUTUBE, false)
            assertFalse(controller.uiState.value.ytStrictEnabled)
        } finally {
            DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            prefs.edit().remove(DetoxTimerManager.Platform.YOUTUBE.strictModeKey).apply()
        }
    }

    @Test
    fun blockerCoordinator_andMultiWindowGuard_isolatePerPlatformShortRules_andPreservePackageCase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val todayKey = LocalDate.now().toString()
        try {
            db.shortFormRuleDao().upsert(
                ShortFormRuleEntity(
                    platformKey = ShortFormPlatform.YT_SHORTS,
                    isEnabled = true,
                    blockMode = ShortFormBlockMode.STRICT_BLOCK,
                    lastResetDayKey = todayKey
                )
            )
            db.shortFormRuleDao().upsert(
                ShortFormRuleEntity(
                    platformKey = ShortFormPlatform.IG_REELS,
                    isEnabled = false,
                    blockMode = ShortFormBlockMode.STRICT_BLOCK,
                    lastResetDayKey = todayKey
                )
            )
            db.shortFormRuleDao().upsert(
                ShortFormRuleEntity(
                    platformKey = ShortFormPlatform.SNAP_SPOTLIGHT,
                    isEnabled = true,
                    blockMode = ShortFormBlockMode.STRICT_BLOCK,
                    lastResetDayKey = todayKey
                )
            )

            val coordinator = BlockerEngineCoordinator.getInstance(context)
            coordinator.ensureUnlockedRulesStarted()
            var tries = 0
            while (!coordinator.snapshot.isInitialized && tries < 30) {
                delay(50L)
                tries++
            }
            // Allow collector emission after upserts
            delay(150L)

            assertEquals(true, coordinator.snapshot.shortFormRules[ShortFormPlatform.YT_SHORTS]?.isEnabled)
            assertEquals(false, coordinator.snapshot.shortFormRules[ShortFormPlatform.IG_REELS]?.isEnabled)
            assertEquals(true, coordinator.snapshot.shortFormRules[ShortFormPlatform.SNAP_SPOTLIGHT]?.isEnabled)
            // Short-form rules alone must NOT ban whole apps in MultiWindowGuard
            assertFalse(coordinator.isPackageBlockedByFocusOrLimitOrRules("com.google.android.youtube"))
            assertFalse(coordinator.isPackageBlockedByFocusOrLimitOrRules("com.instagram.android"))
            assertFalse(coordinator.isPackageBlockedByFocusOrLimitOrRules("com.snapchat.android"))

            // Direct Boot lock store remains thread-safe under parallel reads/writes.
            val nowElapsed = SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            (1..12).map { idx ->
                async {
                    DirectBootLockStore.upsertLock(
                        context,
                        StrictLockStateEntity(
                            lockId = "concurrent_$idx",
                            sourceType = "TEST",
                            sourceId = "$idx",
                            startWallMs = nowWall,
                            startElapsedRealtimeMs = nowElapsed,
                            durationMs = 60_000L,
                            bootCountAtStart = 1
                        ),
                        nowElapsed,
                        nowWall
                    )
                    DirectBootLockStore.loadAll(context)
                }
            }.awaitAll()
            assertEquals(12, DirectBootLockStore.loadAll(context).size)

            // MultiWindowGuard case-insensitive target detection
            assertTrue(MultiWindowGuard.isProtectedTargetPackage("com.Google.Android.YouTube"))
        } finally {
            DirectBootLockStore.replaceAllFromEntities(context, emptyList(), SystemClock.elapsedRealtime(), System.currentTimeMillis())
            db.shortFormRuleDao().setEnabled(ShortFormPlatform.YT_SHORTS, false)
            db.shortFormRuleDao().setEnabled(ShortFormPlatform.SNAP_SPOTLIGHT, false)
        }
    }

    @Test
    fun streakCalculator_preservesContinuityOnFreezeAndRepair_andResetsWhenYesterdayMissed() {
        val today = LocalDate.of(2026, 12, 11)
        val yesterday = today.minusDays(1)
        val twoDaysAgo = today.minusDays(2)

        val freezeYesterday = StreakRecordEntity(
            dayKey = yesterday.toString(),
            goalMet = false,
            freezeUsed = true,
            currentStreakCount = 6
        )
        assertTrue(StreakCalculator.hasActiveDayCredit(freezeYesterday))
        assertEquals(6, StreakCalculator.computeBaseStreak(freezeYesterday))
        assertEquals(6, StreakCalculator.computeEffectiveDisplayStreak(mapOf(yesterday.toString() to freezeYesterday), freezeYesterday, today))

        val repairedToday = StreakRecordEntity(
            dayKey = today.toString(),
            goalMet = false,
            repaired = true,
            currentStreakCount = 7
        )
        assertTrue(StreakCalculator.hasActiveDayCredit(repairedToday))
        assertEquals(
            7,
            StreakCalculator.computeEffectiveDisplayStreak(
                mapOf(yesterday.toString() to freezeYesterday, today.toString() to repairedToday),
                repairedToday,
                today
            )
        )

        // Two-day-old record with missed yesterday must not carry an active streak forward.
        val staleRecord = StreakRecordEntity(
            dayKey = twoDaysAgo.toString(),
            goalMet = true,
            currentStreakCount = 12
        )
        assertEquals(0, StreakCalculator.computeEffectiveDisplayStreak(mapOf(twoDaysAgo.toString() to staleRecord), staleRecord, today))
    }

    @Test
    fun scheduleAlarmManager_endsStaleActiveSchedule_preservesGoalAndStreak_andPersistsExtraPolicies() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository.create(context)
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        val otherDayBit = ScheduleDayBits.bitForDayOfWeek(today.minusDays(3).dayOfWeek)

        try {
            prefsRepo.setDailyFocusGoalMinutes(360)
            db.streakRecordDao().upsert(
                StreakRecordEntity(
                    dayKey = yesterday.toString(),
                    goalMet = true,
                    currentStreakCount = 5
                )
            )
            val staleOneTimeId = db.scheduleDao().upsert(
                ScheduleEntity(
                    title = "Expired OneTime",
                    emoji = "📌",
                    type = ScheduleType.ONE_TIME,
                    daysOfWeekBitmask = 0,
                    oneTimeDateKey = yesterday.toString(),
                    startMinuteOfDay = 60,
                    endMinuteOfDay = 120,
                    isEnabled = true,
                    status = ScheduleStatus.ACTIVE
                )
            )
            val staleRecurringId = db.scheduleDao().upsert(
                ScheduleEntity(
                    title = "Expired Recurring",
                    emoji = "📚",
                    type = ScheduleType.RECURRING,
                    daysOfWeekBitmask = otherDayBit,
                    oneTimeDateKey = null,
                    startMinuteOfDay = 60,
                    endMinuteOfDay = 120,
                    isEnabled = true,
                    status = ScheduleStatus.ACTIVE
                )
            )

            prefsRepo.upsertSchedulePolicy(
                ScheduleExtraPolicy(
                    scheduleId = staleRecurringId,
                    alarmToneLabel = "Silent Banner",
                    breakMinutes = 10,
                    breakCount = 2,
                    blockNotifications = true,
                    blockHomeScreen = true
                )
            )
            assertEquals("Silent Banner", prefsRepo.userPreferences.first().schedulePolicies[staleRecurringId]?.alarmToneLabel)

            ScheduleAlarmManager.reconcileActiveScheduleStatuses(context)

            val oneTimeAfter = db.scheduleDao().getById(staleOneTimeId)!!
            assertEquals(ScheduleStatus.ENDED, oneTimeAfter.status)
            assertFalse(oneTimeAfter.isEnabled)

            val recurringAfter = db.scheduleDao().getById(staleRecurringId)!!
            assertEquals(ScheduleStatus.SCHEDULED, recurringAfter.status)
            assertTrue(recurringAfter.isEnabled)

            val todayStreak = db.streakRecordDao().getByDay(today.toString())!!
            assertEquals(360, todayStreak.dailyGoalMinutes)
            assertEquals(5, todayStreak.currentStreakCount)
            assertEquals(2, todayStreak.schedulesCompleted)

            prefsRepo.removeSchedulePolicy(staleRecurringId)
            assertNull(prefsRepo.userPreferences.first().schedulePolicies[staleRecurringId])
        } finally {
            db.scheduleDao().getAll().forEach { db.scheduleDao().deleteById(it.id) }
            DirectBootLockStore.replaceAllFromEntities(context, emptyList(), SystemClock.elapsedRealtime(), System.currentTimeMillis())
        }
    }
}
