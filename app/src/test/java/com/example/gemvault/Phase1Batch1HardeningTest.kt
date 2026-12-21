package com.example.gemvault

import android.app.AlarmManager
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.example.gemvault.data.local.DirectBootLockMath
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserStorageAvailability
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.receiver.BootReconciliationWorker
import com.example.gemvault.receiver.reconcileStrictLockStores
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.scheduler.ScheduleTriggerCalculator
import com.example.gemvault.scheduler.ScheduleWindowTrigger
import com.example.gemvault.scheduler.activeRemainingMs
import com.example.gemvault.ui.common.ScheduleDayBits
import kotlinx.coroutines.Dispatchers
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
import java.util.UUID
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase1Batch1HardeningTest {

    @Before
    fun setUp() {
        resetState()
    }

    @After
    fun tearDown() {
        resetState()
    }

    private fun resetState() {
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val userManager = context.getSystemService(UserManager::class.java)
        if (userManager != null) {
            Shadows.shadowOf(userManager).setUserUnlocked(true)
        }
        DirectBootLockStore.replaceAllFromEntities(
            context,
            emptyList(),
            nowElapsedMs = SystemClock.elapsedRealtime(),
            nowWallMs = System.currentTimeMillis()
        )
    }

    private fun gemVaultDatabaseInstanceOrNull(): GemVaultDatabase? {
        val field = GemVaultDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        return field.get(null) as? GemVaultDatabase
    }

    private fun readRawDirectBootJson(context: Context): String? {
        val deContext = context.applicationContext.createDeviceProtectedStorageContext()
        return deContext
            .getSharedPreferences("gemvault_direct_boot_locks", Context.MODE_PRIVATE)
            .getString("strict_locks_json", null)
    }

    @Test
    fun directBootLockMath_p003_deCheckpointAt7hExpiresAfter9hWall_whileNaiveRoomFallbackShows2h() {
        val eightHoursMs = 8 * 3_600_000L
        val sevenHoursMs = 7 * 3_600_000L
        val nineHoursMs = 9 * 3_600_000L
        val startWallMs = 1_700_000_000_000L
        val startElapsedMs = 100_000L

        // DE snapshot recorded checkpoint at 7h into an 8h lock.
        val deSnapshot = DirectBootLockSnapshot(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "1",
            startWallMs = startWallMs,
            startElapsedRealtimeMs = startElapsedMs,
            lastKnownElapsedRealtimeMs = startElapsedMs + sevenHoursMs,
            lastKnownWallMs = startWallMs + sevenHoursMs,
            durationMs = eightHoursMs,
            bootCountAtStart = 7,
            accumulatedPreRebootMs = 0L,
            uninstallProtected = true
        )

        // Naive Room fallback only has startWallMs & startElapsedRealtimeMs (no lastKnown checkpoint).
        val naiveRoomCandidate = deSnapshot.copy(
            lastKnownElapsedRealtimeMs = startElapsedMs,
            lastKnownWallMs = startWallMs
        )

        val deResult = DirectBootLockMath.reconcile(
            lock = deSnapshot,
            currentElapsedMs = 5_000L,
            nowWallMs = startWallMs + nineHoursMs,
            currentBootCount = 8
        )
        assertFalse(deResult.isActive)
        assertEquals(0L, deResult.remainingMs)
        assertNull(deResult.updated)

        // Because MAX_REBOOT_WALL_CREDIT_MS is 6h, naive fallback caps 9h wall delta to 6h -> 2h left.
        val naiveResult = DirectBootLockMath.reconcile(
            lock = naiveRoomCandidate,
            currentElapsedMs = 5_000L,
            nowWallMs = startWallMs + nineHoursMs,
            currentBootCount = 8
        )
        assertTrue(naiveResult.isActive)
        assertEquals(2 * 3_600_000L, naiveResult.remainingMs)
    }

    @Test
    fun directBootLockStore_readOnlyQueries_evaluateAccuratelyWithoutMutatingPrefs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val startWall = System.currentTimeMillis()
        val startElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(context)

        val activeEntity = StrictLockStateEntity(
            lockId = "active_lock",
            sourceType = "FOCUS_SESSION",
            sourceId = "10",
            startWallMs = startWall,
            startElapsedRealtimeMs = startElapsed,
            durationMs = 10 * 60_000L,
            bootCountAtStart = bootCount,
            hideHomeScreen = true,
            uninstallProtected = true
        )
        DirectBootLockStore.upsertLock(context, activeEntity, startElapsed, startWall)
        val rawBeforeActive = readRawDirectBootJson(context)
        assertNotNull(rawBeforeActive)

        // Advance clock while lock is still active: read-only queries must NOT persist updated timestamps.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        assertTrue(DirectBootLockStore.hasActiveStrictLock(context))
        assertTrue(DirectBootLockStore.isHideHomeScreenActiveInDirectBoot(context))
        assertTrue(DirectBootLockStore.isUninstallProtectedInDirectBoot(context))
        assertEquals(rawBeforeActive, readRawDirectBootJson(context))

        // Advance past expiration: read-only queries must report inactive WITHOUT deleting from prefs.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(15))
        assertFalse(DirectBootLockStore.hasActiveStrictLock(context))
        assertFalse(DirectBootLockStore.isHideHomeScreenActiveInDirectBoot(context))
        assertFalse(DirectBootLockStore.isUninstallProtectedInDirectBoot(context))
        assertEquals(rawBeforeActive, readRawDirectBootJson(context))

        // Explicit reconcileAll write path still prunes expired locks.
        assertTrue(DirectBootLockStore.reconcileAll(context).isEmpty())
        assertEquals("[]", readRawDirectBootJson(context))
    }

    @Test
    fun userStorageAvailability_failsClosed_andGuardsWorkerAndReconcile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val userManager = context.getSystemService(UserManager::class.java)!!

        // 1) Null UserManager fails closed.
        val nullUserManagerContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                return if (name == Context.USER_SERVICE) null else super.getSystemService(name)
            }
        }
        assertFalse(UserStorageAvailability.isCredentialStorageAvailable(nullUserManagerContext))

        // 2) Locked UserManager fails closed.
        Shadows.shadowOf(userManager).setUserUnlocked(false)
        assertFalse(UserStorageAvailability.isCredentialStorageAvailable(context))

        // Seed a DE lock and confirm reconcileStrictLockStores neither opens Room nor mutates DE prefs.
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        DirectBootLockStore.upsertLock(
            context,
            StrictLockStateEntity(
                lockId = "locked_guard_test",
                sourceType = "FOCUS_SESSION",
                sourceId = "1",
                startWallMs = nowWall,
                startElapsedRealtimeMs = nowElapsed,
                durationMs = 5 * 60_000L,
                bootCountAtStart = DetoxTimerManager.getCurrentBootCount(context),
                uninstallProtected = true
            ),
            nowElapsed,
            nowWall
        )
        val rawBefore = readRawDirectBootJson(context)
        assertNull(gemVaultDatabaseInstanceOrNull())

        reconcileStrictLockStores(
            context = context,
            currentElapsedMs = nowElapsed + 1_000L,
            nowWallMs = nowWall + 1_000L,
            currentBootCount = DetoxTimerManager.getCurrentBootCount(context)
        )
        assertNull("Room DB must not be opened while CE storage is locked", gemVaultDatabaseInstanceOrNull())
        assertEquals("DE store must not be touched by guarded reconcileStrictLockStores", rawBefore, readRawDirectBootJson(context))

        // 3) BootReconciliationWorker returns Result.retry() without opening Room when locked.
        val executor = Executors.newSingleThreadExecutor()
        try {
            val workerParams = createWorkerParameters(executor)
            val worker = BootReconciliationWorker(context, workerParams)
            val result = worker.doWork()
            assertEquals(ListenableWorker.Result.retry(), result)
            assertNull("BootReconciliationWorker must not open Room while locked", gemVaultDatabaseInstanceOrNull())
        } finally {
            executor.shutdownNow()
        }

        // 4) Unlocked UserManager returns true.
        Shadows.shadowOf(userManager).setUserUnlocked(true)
        assertTrue(UserStorageAvailability.isCredentialStorageAvailable(context))
    }

    private fun createWorkerParameters(executor: java.util.concurrent.Executor): WorkerParameters {
        val ctor = WorkerParameters::class.java.declaredConstructors.first { it.parameterCount >= 8 }
        ctor.isAccessible = true
        val args = ctor.parameterTypes.map { param ->
            when (param) {
                UUID::class.java -> UUID.randomUUID()
                Data::class.java -> Data.EMPTY
                Collection::class.java, List::class.java -> emptyList<String>()
                Set::class.java -> emptySet<String>()
                WorkerParameters.RuntimeExtras::class.java -> WorkerParameters.RuntimeExtras()
                Int::class.javaPrimitiveType -> 0
                java.util.concurrent.Executor::class.java -> executor
                kotlin.coroutines.CoroutineContext::class.java -> Dispatchers.Unconfined
                else -> null
            }
        }.toTypedArray()
        return ctor.newInstance(*args) as WorkerParameters
    }

    @Test
    fun scheduleTriggerCalculator_andActiveRemainingMs_validateBoundariesAndMalformedDates() {
        // activeRemainingMs checks
        assertNull(activeRemainingMs(null, nowMs = 1_000L))
        assertNull(activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 2_000L, endEpochMs = 2_000L), nowMs = 2_000L))
        assertNull(activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 3_000L, endEpochMs = 2_000L), nowMs = 2_500L))
        assertNull(activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 5_000L, endEpochMs = 10_000L), nowMs = 4_999L))
        assertNull(activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 5_000L, endEpochMs = 10_000L), nowMs = 10_000L))
        assertNull(activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 5_000L, endEpochMs = 10_000L), nowMs = 10_001L))
        assertEquals(
            10_000L,
            activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 0L, endEpochMs = 20_000L), nowMs = 10_000L)
        )
        assertEquals(
            1L,
            activeRemainingMs(ScheduleWindowTrigger(startEpochMs = 0L, endEpochMs = 20_000L), nowMs = 19_999L)
        )

        // isValidTimeRange rejects out-of-range and equal minutes
        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(-1, 60))
        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(60, -1))
        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(1440, 60))
        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(60, 1440))
        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(600, 600))
        assertTrue(ScheduleTriggerCalculator.isValidTimeRange(0, 1439))
        assertTrue(ScheduleTriggerCalculator.isValidTimeRange(23 * 60, 7 * 60))

        // Malformed oneTimeDateKey returns null instead of defaulting to today
        val now = LocalDateTime.of(2026, 12, 21, 9, 0)
        val zone = ZoneId.of("UTC")
        val malformedOneTime = ScheduleEntity(
            id = 55L,
            title = "Bad Date",
            emoji = "📌",
            type = ScheduleType.ONE_TIME,
            daysOfWeekBitmask = 0,
            oneTimeDateKey = "not-a-valid-date",
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 11 * 60,
            isEnabled = true
        )
        assertNull(ScheduleTriggerCalculator.computeUpcomingWindow(malformedOneTime, now, zone))
        assertNull(ScheduleTriggerCalculator.computeUpcomingWindow(malformedOneTime.copy(oneTimeDateKey = ""), now, zone))

        // Null oneTimeDateKey still uses searchFrom.toLocalDate()
        val nullDateOneTime = malformedOneTime.copy(oneTimeDateKey = null)
        val validWindow = ScheduleTriggerCalculator.computeUpcomingWindow(nullDateOneTime, now, zone)
        assertNotNull(validWindow)
        assertEquals(
            LocalDate.of(2026, 12, 21).atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
            validWindow!!.startEpochMs
        )
    }

    @Test
    fun scheduleAlarmManager_rearmAll_schedulesBoundaryWithinOneSecond() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarmManager = Shadows.shadowOf(alarmManager)

        // Advance system clock safely (<2 min) to 500ms before the next minute start.
        val currentWall = System.currentTimeMillis()
        val currentDt = java.time.Instant.ofEpochMilli(currentWall)
            .atZone(ZoneId.systemDefault())
            .toLocalDateTime()
        val targetDt = currentDt
            .plusMinutes(1)
            .withSecond(59)
            .withNano(500_000_000)
        val targetWall = targetDt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val deltaMs = (targetWall - currentWall).coerceAtLeast(0L)
        ShadowSystemClock.advanceBy(Duration.ofMillis(deltaMs))

        val startMinute = (targetDt.hour * 60 + targetDt.minute + 1) % 1440
        val endMinute = (startMinute + 30) % 1440

        val schedule = ScheduleEntity(
            id = 77L,
            title = "Imminent",
            emoji = "⚡",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
            startMinuteOfDay = startMinute,
            endMinuteOfDay = endMinute,
            isEnabled = true
        )
        ScheduleAlarmManager.rearmAll(context, listOf(schedule))

        val scheduledActions = shadowAlarmManager.scheduledAlarms.mapNotNull { alarm ->
            Shadows.shadowOf(alarm.operation).savedIntent.action
        }
        assertTrue(
            "Start alarm within (nowMs, nowMs + 1000ms] must still be scheduled",
            ScheduleAlarmManager.ACTION_SCHEDULE_START in scheduledActions
        )
        assertTrue(
            "End alarm must also be scheduled",
            ScheduleAlarmManager.ACTION_SCHEDULE_END in scheduledActions
        )
    }

    @Test
    fun focusEngineCoordinator_updateActiveUltraFocus_usesLiveElapsed_doesNotInflateOrExtendExpired() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val coordinator = FocusEngineCoordinator.getInstance(context)

        try {
            // 1) Updating after elapsed time advances does NOT push the deadline forward.
            val started = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    ultraFocus = UltraFocusConfig(strictMode = false)
                )
            )
            // Advance 10 minutes WITHOUT calling tick() so current.phaseElapsedMs is still stale (0).
            ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
            val updatedAt10m = coordinator.updateActiveUltraFocus(UltraFocusConfig(strictMode = true))
            assertNotNull(updatedAt10m)
            val lockAt10m = DirectBootLockStore.loadAll(context).single { it.lockId == "active_focus_session" }
            assertEquals(15 * 60_000L, lockAt10m.durationMs)
            assertEquals(10 * 60_000L, updatedAt10m!!.phaseElapsedMs)

            // 2) Updating with 5 seconds left does NOT inflate lock duration to 60 seconds.
            ShadowSystemClock.advanceBy(Duration.ofMinutes(14).plusSeconds(55))
            val updatedAt5sLeft = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = true, blockHomeScreen = true)
            )
            assertNotNull(updatedAt5sLeft)
            val lockAt5sLeft = DirectBootLockStore.loadAll(context).single { it.lockId == "active_focus_session" }
            assertEquals(5_000L, lockAt5sLeft.durationMs)

            // 3) Updating after finite TIMER has already reached/exceeded its endpoint finishes cleanly.
            ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
            val afterExpiry = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = true, blockHomeScreen = true, blockNotifications = true)
            )
            assertNull(afterExpiry)
            assertNull(coordinator.runtimeState.value)
            assertTrue(DirectBootLockStore.loadAll(context).none { it.lockId == "active_focus_session" })
            assertNull(db.strictLockStateDao().getById("active_focus_session"))
            assertEquals(FocusSessionStatus.COMPLETED, db.focusSessionDao().getById(started.sessionId)?.status)
        } finally {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = true)
            }
            DirectBootLockStore.replaceAllFromEntities(
                context,
                emptyList(),
                SystemClock.elapsedRealtime(),
                System.currentTimeMillis()
            )
        }
    }
}
