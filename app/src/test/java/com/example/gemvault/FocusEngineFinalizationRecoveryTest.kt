package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.os.UserManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.focus.FocusCheckpointRead
import com.example.gemvault.focus.FocusCheckpointStore
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusFinishKind
import com.example.gemvault.focus.FocusRecoveryState
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.PendingFocusFinish
import com.example.gemvault.focus.UltraFocusConfig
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
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusEngineFinalizationRecoveryTest {

    private lateinit var context: Context
    private lateinit var db: GemVaultDatabase
    private lateinit var prefs: SharedPreferences
    private lateinit var checkpointStore: FocusCheckpointStore
    private lateinit var coordinator: FocusEngineCoordinator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val userManager = context.getSystemService(UserManager::class.java)
        if (userManager != null) {
            Shadows.shadowOf(userManager).setUserUnlocked(true)
        }
        db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = context.getSharedPreferences("gemvault_focus_checkpoint_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        checkpointStore = FocusCheckpointStore(prefs)
        DirectBootLockStore.replaceAllFromEntities(
            context,
            emptyList(),
            nowElapsedMs = SystemClock.elapsedRealtime(),
            nowWallMs = System.currentTimeMillis()
        )
        coordinator = FocusEngineCoordinator.createForTest(
            context = context,
            database = db,
            checkpointStore = checkpointStore,
            autoRestoreOnInit = false
        )
    }

    @After
    fun tearDown() {
        coordinator.closeForTest()
        db.close()
        DirectBootLockStore.replaceAllFromEntities(
            context,
            emptyList(),
            nowElapsedMs = SystemClock.elapsedRealtime(),
            nowWallMs = System.currentTimeMillis()
        )
    }

    private fun sampleState(
        sessionId: Long,
        startWallMs: Long,
        mode: FocusMode = FocusMode.TIMER,
        timerDurationMs: Long = 25 * 60_000L,
        phaseTargetMs: Long = 25 * 60_000L,
        phaseElapsedMs: Long = 25 * 60_000L,
        totalFocusElapsedMs: Long = 25 * 60_000L,
        strictMode: Boolean = false,
        clockState: MonotonicClockState = MonotonicClockState(
            phaseStartElapsedMs = SystemClock.elapsedRealtime(),
            accumulatedPhaseElapsedMs = phaseElapsedMs,
            bootCountAtStart = DetoxTimerManager.getCurrentBootCount(context),
            lastCheckpointElapsedMs = SystemClock.elapsedRealtime(),
            isPaused = false
        )
    ) = FocusRuntimeState(
        sessionId = sessionId,
        config = FocusSessionConfig(
            mode = mode,
            timerDurationMs = timerDurationMs,
            ultraFocus = UltraFocusConfig(strictMode = strictMode, uninstallProtection = strictMode)
        ),
        phaseTargetMs = phaseTargetMs,
        phaseElapsedMs = phaseElapsedMs,
        totalFocusElapsedMs = totalFocusElapsedMs,
        startWallMs = startWallMs,
        clockState = clockState
    )

    @Test
    fun pendingDiscard_missingRowIsAlreadyFinalized() = runBlocking {
        val state = sampleState(sessionId = 101L, startWallMs = 1_700_000_000_000L, totalFocusElapsedMs = 30_000L)
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-discard-missing",
                finalState = state,
                endWallMs = state.startWallMs + 30_000L,
                completedNaturally = false,
                kind = FocusFinishKind.DISCARD,
                terminalStatus = null
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertNull(coordinator.runtimeState.value)
        assertNull(db.focusSessionDao().getById(101L))
        assertTrue(db.focusSessionDao().getAllRunning().isEmpty())
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
    }

    @Test
    fun pendingPersist_missingRowIsInconsistent() = runBlocking {
        val state = sampleState(sessionId = 202L, startWallMs = 1_700_000_000_000L)
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-persist-missing",
                finalState = state,
                endWallMs = state.startWallMs + 1_500_000L,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.REPAIR_PENDING, recovery)
        assertNull(coordinator.runtimeState.value)
        // Must NEVER recreate the missing row.
        assertNull(db.focusSessionDao().getById(202L))
        // Checkpoint evidence must be preserved.
        assertTrue(checkpointStore.read() is FocusCheckpointRead.Finishing)
    }

    @Test
    fun finishingCheckpoint_neverPublishedAsRunningOnRestore() = runBlocking {
        val startWall = 1_700_000_000_000L
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-20",
                startWallMs = startWall
            )
        )
        val state = sampleState(sessionId = sessionId, startWallMs = startWall)
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-fin-never-running",
                finalState = state,
                endWallMs = startWall + 25 * 60_000L,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertNull(coordinator.runtimeState.value)
        assertEquals(FocusSessionStatus.COMPLETED, db.focusSessionDao().getById(sessionId)?.status)
    }

    @Test
    fun finishingCheckpoint_resumedAfterCrash_finalizesExactlyOnceAndClearsCheckpoint() = runBlocking {
        val startWall = 1_700_000_000_000L
        val dayKey = LocalDate.now().minusDays(1).toString()
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = dayKey,
                startWallMs = startWall
            )
        )
        val lock = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = sessionId.toString(),
            startWallMs = startWall,
            startElapsedRealtimeMs = SystemClock.elapsedRealtime(),
            durationMs = 25 * 60_000L,
            bootCountAtStart = DetoxTimerManager.getCurrentBootCount(context),
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(lock)
        DirectBootLockStore.upsertLock(context, lock, lock.startElapsedRealtimeMs, startWall)

        val state = sampleState(sessionId = sessionId, startWallMs = startWall, strictMode = true)
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-crash-resume",
                finalState = state,
                endWallMs = startWall + 25 * 60_000L,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        val persisted = db.focusSessionDao().getById(sessionId)!!
        assertEquals(FocusSessionStatus.COMPLETED, persisted.status)
        assertEquals(25 * 60_000L, persisted.actualDurationMs)
        assertEquals(dayKey, persisted.dayKey)
        assertNull(db.strictLockStateDao().getById("active_focus_session"))
        assertTrue(DirectBootLockStore.loadAll(context).isEmpty())
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
        assertEquals(25, db.streakRecordDao().getByDay(dayKey)?.focusMinutesLogged)
    }

    @Test
    fun finishingCheckpoint_replayedAfterRoomAlreadyFinalized_isIdempotentAndDoesNotDoubleCountStreak() = runBlocking {
        val startWall = 1_700_000_000_000L
        val endWall = startWall + 25 * 60_000L
        val dayKey = LocalDate.now().minusDays(1).toString()
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 25 * 60_000L,
                status = FocusSessionStatus.COMPLETED,
                dayKey = dayKey,
                startWallMs = startWall,
                endWallMs = endWall
            )
        )
        db.streakRecordDao().insertIfAbsent(
            StreakRecordEntity(
                dayKey = dayKey,
                focusMinutesLogged = 25,
                dailyGoalMinutes = 60,
                goalMet = false,
                schedulesCompleted = 2,
                currentStreakCount = 1
            )
        )
        val state = sampleState(sessionId = sessionId, startWallMs = startWall)
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-replay-idempotent",
                finalState = state,
                endWallMs = endWall,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
        val streak = db.streakRecordDao().getByDay(dayKey)!!
        assertEquals(25, streak.focusMinutesLogged)
        assertEquals(2, streak.schedulesCompleted)
        assertEquals(1, streak.currentStreakCount)
    }

    @Test
    fun runningCheckpoint_withTerminalRoomRow_isNotRestoredAsRunning() = runBlocking {
        val startWall = 1_700_000_000_000L
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 25 * 60_000L,
                status = FocusSessionStatus.COMPLETED,
                dayKey = LocalDate.now().toString(),
                startWallMs = startWall,
                endWallMs = startWall + 25 * 60_000L
            )
        )
        checkpointStore.saveRunning(
            "inst-stale-terminal",
            sampleState(sessionId = sessionId, startWallMs = startWall, phaseElapsedMs = 60_000L, totalFocusElapsedMs = 60_000L)
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertNull(coordinator.runtimeState.value)
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
    }

    @Test
    fun runningCheckpoint_withMismatchedStartWallOwner_isRejected() = runBlocking {
        val actualStartWall = 1_700_000_500_000L
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = actualStartWall
            )
        )
        checkpointStore.saveRunning(
            "inst-mismatched-owner",
            sampleState(
                sessionId = sessionId,
                startWallMs = actualStartWall - 10_000L,
                phaseElapsedMs = 60_000L,
                totalFocusElapsedMs = 60_000L
            )
        )

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertNull(coordinator.runtimeState.value)
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
    }

    @Test
    fun expiredRunningCheckpointOnRestore_finishesWithoutMutexDeadlock() = runBlocking {
        val startWall = 1_700_000_000_000L
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = startWall
            )
        )
        val expiredState = sampleState(
            sessionId = sessionId,
            startWallMs = startWall,
            phaseElapsedMs = 25 * 60_000L,
            totalFocusElapsedMs = 25 * 60_000L
        )
        checkpointStore.saveRunning("inst-expired-restore", expiredState)

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.READY, recovery)
        assertNull(coordinator.runtimeState.value)
        assertEquals(FocusSessionStatus.COMPLETED, db.focusSessionDao().getById(sessionId)?.status)
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
    }

    @Test
    fun corruptCheckpoint_setsCorruptStateWithoutManufacturingRestriction() = runBlocking {
        prefs.edit().putString("garbage_key", "corrupt").commit()

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.CORRUPT, recovery)
        assertNull(coordinator.runtimeState.value)
        assertTrue(DirectBootLockStore.loadAll(context).isEmpty())
        assertNull(db.strictLockStateDao().getById("active_focus_session"))
        // startSessionOrNull returns null cleanly without throwing into Compose UI.
        assertNull(coordinator.startSessionOrNull(FocusSessionConfig(mode = FocusMode.TIMER)))

        // clearCorruptRecovery returns to READY cleanly.
        assertEquals(FocusRecoveryState.READY, coordinator.clearCorruptRecovery())
        assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
    }

    @Test
    fun unsupportedVersionCheckpoint_preservesPrefsWithoutOverwriting() = runBlocking {
        checkpointStore.saveRunning("inst-v99", sampleState(sessionId = 99L, startWallMs = 1_700_000_000_000L))
        prefs.edit().putInt(FocusCheckpointStore.KEY_VERSION, 99).commit()

        val recovery = coordinator.retryRecovery()
        assertEquals(FocusRecoveryState.REPAIR_PENDING, recovery)
        assertNull(coordinator.runtimeState.value)
        assertEquals(99, prefs.getInt(FocusCheckpointStore.KEY_VERSION, -1))
        assertEquals("inst-v99", prefs.getString(FocusCheckpointStore.KEY_INSTANCE_ID, null))
        assertNull(coordinator.startSessionOrNull(FocusSessionConfig(mode = FocusMode.TIMER)))
    }

    @Test
    fun startSession_doesNotCallDeleteAllRunning_andUsesInsertNew() = runBlocking {
        val started = coordinator.startSessionOrNull(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L
            )
        )
        assertNotNull(started)
        assertEquals(FocusRecoveryState.READY, coordinator.recoveryState.value)
        val row = db.focusSessionDao().getById(started!!.sessionId)
        assertNotNull(row)
        assertEquals(FocusSessionStatus.RUNNING, row!!.status)
        assertTrue(checkpointStore.read() is FocusCheckpointRead.Running)

        // Confirm source code contains no deleteAllRunning() call inside startSession.
        val source = java.io.File("src/main/java/com/example/gemvault/focus/FocusEngineCoordinator.kt")
            .takeIf { it.exists() }
            ?: java.io.File("app/src/main/java/com/example/gemvault/focus/FocusEngineCoordinator.kt")
        val content = source.readText()
        assertFalse(content.contains("deleteAllRunning("))
        assertTrue(content.contains(".insertNew("))
    }
}
