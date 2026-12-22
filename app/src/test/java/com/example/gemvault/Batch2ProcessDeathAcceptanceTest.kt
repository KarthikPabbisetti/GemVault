package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.os.UserManager
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.LockInstanceKey
import com.example.gemvault.data.local.LockOwnerKey
import com.example.gemvault.data.local.LockTerminalReason
import com.example.gemvault.data.local.StrictLockRecoveryRepository
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.repository.ScheduleAlarmScheduler
import com.example.gemvault.data.repository.ScheduleMutationRepository
import com.example.gemvault.data.repository.ScheduleMutationResult
import com.example.gemvault.data.repository.SchedulePolicyStore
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
import com.example.gemvault.scheduler.completeScheduleInTransaction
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
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Acceptance test suite verifying all 14 rows of the Section 12 Process-Death Acceptance Matrix.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Batch2ProcessDeathAcceptanceTest {

    private lateinit var context: Context
    private lateinit var db: GemVaultDatabase
    private lateinit var dePrefs: SharedPreferences
    private lateinit var cpPrefs: SharedPreferences
    private lateinit var checkpointStore: FocusCheckpointStore
    private lateinit var lockRepo: StrictLockRecoveryRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSystemService(UserManager::class.java)?.let {
            Shadows.shadowOf(it).setUserUnlocked(true)
        }
        db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dePrefs = context.getSharedPreferences("gemvault_b210_de", Context.MODE_PRIVATE)
        dePrefs.edit().clear().commit()
        cpPrefs = context.getSharedPreferences("gemvault_b210_cp", Context.MODE_PRIVATE)
        cpPrefs.edit().clear().commit()
        checkpointStore = FocusCheckpointStore(cpPrefs)
        lockRepo = StrictLockRecoveryRepository.createForTest(
            context = context,
            database = db,
            dePrefs = dePrefs,
            checkpointStore = checkpointStore
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newCoordinator(
        cp: FocusCheckpointStore = checkpointStore,
        lr: StrictLockRecoveryRepository = lockRepo
    ): FocusEngineCoordinator = FocusEngineCoordinator.createForTest(
        context = context,
        database = db,
        checkpointStore = cp,
        lockRepository = lr,
        autoRestoreOnInit = false
    )

    private fun timerState(
        sessionId: Long,
        startWallMs: Long,
        phaseElapsedMs: Long = 120_000L,
        totalFocusElapsedMs: Long = phaseElapsedMs,
        timerDurationMs: Long = 25 * 60_000L,
        strictMode: Boolean = false
    ) = FocusRuntimeState(
        sessionId = sessionId,
        config = FocusSessionConfig(
            mode = FocusMode.TIMER,
            timerDurationMs = timerDurationMs,
            ultraFocus = UltraFocusConfig(strictMode = strictMode, uninstallProtection = strictMode)
        ),
        phaseTargetMs = timerDurationMs,
        phaseElapsedMs = phaseElapsedMs,
        totalFocusElapsedMs = totalFocusElapsedMs,
        startWallMs = startWallMs,
        clockState = MonotonicClockState(
            phaseStartElapsedMs = SystemClock.elapsedRealtime(),
            accumulatedPhaseElapsedMs = phaseElapsedMs,
            bootCountAtStart = DetoxTimerManager.getCurrentBootCount(context),
            lastCheckpointElapsedMs = SystemClock.elapsedRealtime(),
            isPaused = false
        )
    )

    @Test
    fun crashBeforeSessionCheckpointCommit_doesNotFabricateActiveSession() = runBlocking {
        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertNull(coord.runtimeState.value)
            assertTrue(db.focusSessionDao().getAllRunning().isEmpty())
            assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterInsertRunningRowBeforeCheckpoint_recoversOrphanExplicitly() = runBlocking {
        val startWall = 1_700_000_000_000L
        val shortOrphan = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 10_000L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = startWall
            )
        )
        val longOrphan = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 25 * 60_000L,
                actualDurationMs = 180_000L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = startWall + 1_000L
            )
        )

        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertNull(coord.runtimeState.value)
            assertNull(db.focusSessionDao().getById(shortOrphan))
            assertEquals(FocusSessionStatus.ABANDONED, db.focusSessionDao().getById(longOrphan)?.status)
            assertTrue(db.focusSessionDao().getAllRunning().isEmpty())
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterRunningCheckpointCommit_restoresMatchingValidSession() = runBlocking {
        val startWall = System.currentTimeMillis() - 120_000L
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
        val state = timerState(sessionId = sessionId, startWallMs = startWall, phaseElapsedMs = 120_000L)
        checkpointStore.saveRunning("inst-valid-running", state)

        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertNotNull(coord.runtimeState.value)
            assertEquals(sessionId, coord.runtimeState.value!!.sessionId)
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterFinishingCommit_neverPublishesCheckpointAsRunning() = runBlocking {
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
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-finishing-only",
                finalState = timerState(sessionId, startWall, phaseElapsedMs = 25 * 60_000L),
                endWallMs = startWall + 25 * 60_000L,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertNull(coord.runtimeState.value)
            assertEquals(FocusSessionStatus.COMPLETED, db.focusSessionDao().getById(sessionId)?.status)
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterTerminalEvidenceCommit_matchingObsoleteRestrictionCannotReturn() = runBlocking {
        val startWall = 1_700_000_000_000L
        val owner = LockOwnerKey("active_focus_session", "FOCUS_SESSION", "7")
        val instance = LockInstanceKey(owner, "focus-7-$startWall-dead")
        DirectBootLockStore.terminateInstanceAtomic(dePrefs, instance, LockTerminalReason.CANCELLED, startWall + 50_000L)

        // Attempting to re-activate the terminated instance must be refused.
        val snap = DirectBootLockSnapshot(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "7",
            startWallMs = startWall,
            startElapsedRealtimeMs = 10_000L,
            lastKnownElapsedRealtimeMs = 20_000L,
            lastKnownWallMs = startWall + 10_000L,
            durationMs = 3_600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true,
            instanceId = instance.instanceId
        )
        DirectBootLockStore.upsertActiveAtomic(dePrefs, snap)

        val plan = lockRepo.reconcileAll(
            ceUnlocked = true,
            currentElapsedMs = 25_000L,
            nowWallMs = startWall + 60_000L,
            currentBootCount = 1
        )
        assertTrue(plan.effectiveLocks.isEmpty())
    }

    @Test
    fun crashAfterRoomSessionCompletion_replayDoesNotRecreateOrDuplicateHistory() = runBlocking {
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
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-completed-replay",
                finalState = timerState(sessionId, startWall, phaseElapsedMs = 25 * 60_000L),
                endWallMs = endWall,
                completedNaturally = true,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = FocusSessionStatus.COMPLETED
            )
        )

        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertEquals(1, db.focusSessionDao().getBetweenDays(dayKey, dayKey).size)
            assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterShortSessionDeletion_replayDoesNotRecreateDiscardedRow() = runBlocking {
        val startWall = 1_700_000_000_000L
        checkpointStore.saveFinishing(
            PendingFocusFinish(
                instanceId = "inst-short-discard-replay",
                finalState = timerState(505L, startWall, phaseElapsedMs = 20_000L, totalFocusElapsedMs = 20_000L),
                endWallMs = startWall + 20_000L,
                completedNaturally = false,
                kind = FocusFinishKind.DISCARD,
                terminalStatus = null
            )
        )

        val coord = newCoordinator()
        try {
            assertEquals(FocusRecoveryState.READY, coord.retryRecovery())
            assertNull(db.focusSessionDao().getById(505L))
            assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
        } finally {
            coord.closeForTest()
        }
    }

    @Test
    fun crashAfterStreakTransaction_noDuplicateFocusOrScheduleCredit() = runBlocking {
        val day = LocalDate.of(2026, 12, 22)
        val schedId = db.scheduleDao().upsert(
            ScheduleEntity(
                title = "Deep Work",
                emoji = "📚",
                type = ScheduleType.RECURRING,
                daysOfWeekBitmask = 127,
                startMinuteOfDay = 540,
                endMinuteOfDay = 600,
                isEnabled = true,
                status = ScheduleStatus.ACTIVE
            )
        )
        assertTrue(completeScheduleInTransaction(db, schedId, 1_700_000_000_000L, day, goalMinutes = 240))
        assertFalse(completeScheduleInTransaction(db, schedId, 1_700_000_001_000L, day, goalMinutes = 240))

        // Focus update preserves schedulesCompleted without double-counting.
        db.streakRecordDao().updateFocusDerivedFields(
            dayKey = day.toString(),
            focusMinutesLogged = 50,
            dailyGoalMinutes = 240,
            goalMet = false,
            currentStreakCount = 0
        )
        val record = db.streakRecordDao().getByDay(day.toString())!!
        assertEquals(1, record.schedulesCompleted)
        assertEquals(50, record.focusMinutesLogged)
    }

    @Test
    fun crashAfterFailedCheckpointClear_finishingReplayIsIdempotent() = runBlocking {
        val startWall = 1_700_000_000_000L
        val endWall = startWall + 25 * 60_000L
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
        val pending = PendingFocusFinish(
            instanceId = "inst-clear-fail",
            finalState = timerState(sessionId, startWall, phaseElapsedMs = 25 * 60_000L),
            endWallMs = endWall,
            completedNaturally = true,
            kind = FocusFinishKind.PERSIST,
            terminalStatus = FocusSessionStatus.COMPLETED
        )
        checkpointStore.saveFinishing(pending)

        // First recovery fails on checkpoint clear, leaving Room finalized and state REPAIR_PENDING.
        val failClearStore = FocusCheckpointStore(FailClearSharedPreferences(cpPrefs))
        val firstCoord = newCoordinator(cp = failClearStore)
        try {
            assertEquals(FocusRecoveryState.REPAIR_PENDING, firstCoord.retryRecovery())
            assertEquals(FocusSessionStatus.COMPLETED, db.focusSessionDao().getById(sessionId)?.status)
            assertEquals(25, db.streakRecordDao().getByDay(dayKey)?.focusMinutesLogged)
        } finally {
            firstCoord.closeForTest()
        }

        // Second recovery succeeds idempotently and clears checkpoint without duplicating credit.
        val secondCoord = newCoordinator(cp = checkpointStore)
        try {
            assertEquals(FocusRecoveryState.READY, secondCoord.retryRecovery())
            assertEquals(FocusCheckpointRead.Missing, checkpointStore.read())
            assertEquals(25, db.streakRecordDao().getByDay(dayKey)?.focusMinutesLogged)
        } finally {
            secondCoord.closeForTest()
        }
    }

    @Test
    fun crashAfterScheduleStatusTransition_transactionRollsBackOrIncludesAccounting() = runBlocking {
        val day = LocalDate.of(2026, 12, 22)
        val schedId = db.scheduleDao().upsert(
            ScheduleEntity(
                title = "Atomic Block",
                emoji = "⏱",
                type = ScheduleType.RECURRING,
                daysOfWeekBitmask = 127,
                startMinuteOfDay = 540,
                endMinuteOfDay = 600,
                isEnabled = true,
                status = ScheduleStatus.ACTIVE
            )
        )

        var threw = false
        try {
            db.withTransaction {
                assertEquals(1, db.scheduleDao().completeRecurringIfActive(schedId, 1_700_000_000_000L))
                throw IOException("crash before streak accounting")
            }
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(ScheduleStatus.ACTIVE, db.scheduleDao().getById(schedId)?.status)
        assertNull(db.streakRecordDao().getByDay(day.toString()))
    }

    @Test
    fun crashAfterScheduleDeletionBeforeDataStoreCleanup_orphanPolicyRemovedSafely() = runBlocking {
        val policies = mutableMapOf<Long, ScheduleExtraPolicy>()
        var failRemove = true
        val policyStore = object : SchedulePolicyStore {
            override suspend fun getAllPolicies(): Map<Long, ScheduleExtraPolicy> = policies.toMap()
            override suspend fun upsertPolicy(policy: ScheduleExtraPolicy) {
                policies[policy.scheduleId] = policy.normalized()
            }
            override suspend fun removePolicy(scheduleId: Long) {
                if (failRemove) throw IOException("crash before DataStore cleanup")
                policies.remove(scheduleId)
            }
        }
        val alarmScheduler = object : ScheduleAlarmScheduler {
            override suspend fun reconcileAll() = Unit
            override fun cancel(scheduleId: Long) = Unit
        }
        val schedRepo = ScheduleMutationRepository.createForTest(
            context = context,
            database = db,
            lockRepository = lockRepo,
            policyStore = policyStore,
            alarmScheduler = alarmScheduler,
            clock = { 1_700_000_000_000L },
            zoneProvider = { ZoneOffset.UTC }
        )
        try {
            val id = db.scheduleDao().upsert(
                ScheduleEntity(
                    title = "Delete Me",
                    emoji = "🗑",
                    type = ScheduleType.RECURRING,
                    daysOfWeekBitmask = 127,
                    startMinuteOfDay = 600,
                    endMinuteOfDay = 660,
                    isEnabled = true,
                    status = ScheduleStatus.SCHEDULED
                )
            )
            policyStore.upsertPolicy(ScheduleExtraPolicy(scheduleId = id, blockNotifications = true))

            assertEquals(ScheduleMutationResult.RepairPending, schedRepo.delete(id))
            assertNull(db.scheduleDao().getById(id))
            assertNotNull(policies[id])

            failRemove = false
            assertEquals(1, schedRepo.repairOrphanSchedulePolicies())
            assertTrue(policies.isEmpty())
        } finally {
            schedRepo.closeForTest()
        }
    }

    @Test
    fun afterFailedDeCommit_durabilityReportedUncertain() = runBlocking {
        val failingRepo = StrictLockRecoveryRepository.createForTest(
            context = context,
            database = db,
            dePrefs = FailingCommitSharedPreferences(dePrefs),
            checkpointStore = checkpointStore
        )
        val ok = failingRepo.upsertValidatedLock(
            StrictLockStateEntity(
                lockId = "active_focus_session",
                sourceType = "FOCUS_SESSION",
                sourceId = "1",
                startWallMs = 1_700_000_000_000L,
                startElapsedRealtimeMs = 10_000L,
                durationMs = 600_000L,
                bootCountAtStart = 1,
                uninstallProtected = true
            ),
            instanceId = "inst-fail",
            nowElapsedMs = 10_000L,
            nowWallMs = 1_700_000_000_000L
        )
        assertFalse(ok)
        assertTrue(failingRepo.durabilityRepairPending.value)
    }

    @Test
    fun malformedPreferenceRecovery_neverManufacturesRestriction() = runBlocking {
        dePrefs.edit()
            .putInt(DirectBootLockStore.KEY_METADATA_VERSION, DirectBootLockStore.METADATA_VERSION)
            .putString(DirectBootLockStore.KEY_LOCKS_JSON, "corrupt{{")
            .putString(DirectBootLockStore.KEY_TERMINALS_JSON, "corrupt[[")
            .commit()

        val plan = lockRepo.reconcileAll(
            ceUnlocked = true,
            currentElapsedMs = 10_000L,
            nowWallMs = 1_700_000_000_000L,
            currentBootCount = 1
        )
        assertNotNull(plan.degradedReason)
        assertTrue(plan.effectiveLocks.isEmpty())
        assertTrue(lockRepo.durabilityRepairPending.value)
    }

    @Test
    fun concurrentOldWorkerAndNewSession_oldWorkerCannotOverwriteNewOwnership() = runBlocking {
        val newStart = 2_000_000L
        val newLock = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "2",
            startWallMs = newStart,
            startElapsedRealtimeMs = 50_000L,
            durationMs = 3_600_000L,
            bootCountAtStart = 2,
            uninstallProtected = true
        )
        assertTrue(lockRepo.upsertValidatedLock(newLock, "focus-2-$newStart-new", 50_000L, newStart))

        // Old worker tries to expire old session 1.
        lockRepo.terminateLockOwner(
            owner = LockOwnerKey("active_focus_session", "FOCUS_SESSION", "1"),
            instanceId = "focus-1-1000000-old",
            expectedStartWallMs = 1_000_000L,
            reason = LockTerminalReason.EXPIRED,
            terminalWallMs = 1_500_000L,
            deleteRoomRow = true
        )

        val current = db.strictLockStateDao().getById("active_focus_session")!!
        assertEquals("2", current.sourceId)
        assertEquals(newStart, current.startWallMs)
        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertEquals(listOf("2"), doc.active.map { it.sourceId })
    }

    private class FailingCommitSharedPreferences(
        private val delegate: SharedPreferences
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val inner = delegate.edit()
            override fun putString(k: String?, v: String?) = apply { inner.putString(k, v) }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { inner.putStringSet(k, v) }
            override fun putInt(k: String?, v: Int) = apply { inner.putInt(k, v) }
            override fun putLong(k: String?, v: Long) = apply { inner.putLong(k, v) }
            override fun putFloat(k: String?, v: Float) = apply { inner.putFloat(k, v) }
            override fun putBoolean(k: String?, v: Boolean) = apply { inner.putBoolean(k, v) }
            override fun remove(k: String?) = apply { inner.remove(k) }
            override fun clear() = apply { inner.clear() }
            override fun commit(): Boolean = false
            override fun apply() = inner.apply()
        }
    }

    private class FailClearSharedPreferences(
        private val delegate: SharedPreferences
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val inner = delegate.edit()
            private var cleared = false
            override fun putString(k: String?, v: String?) = apply { inner.putString(k, v) }
            override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { inner.putStringSet(k, v) }
            override fun putInt(k: String?, v: Int) = apply { inner.putInt(k, v) }
            override fun putLong(k: String?, v: Long) = apply { inner.putLong(k, v) }
            override fun putFloat(k: String?, v: Float) = apply { inner.putFloat(k, v) }
            override fun putBoolean(k: String?, v: Boolean) = apply { inner.putBoolean(k, v) }
            override fun remove(k: String?) = apply { inner.remove(k) }
            override fun clear() = apply {
                cleared = true
                inner.clear()
            }
            override fun commit(): Boolean = if (cleared) false else inner.commit()
            override fun apply() {
                if (!cleared) inner.apply()
            }
        }
    }
}
