package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.os.UserManager
import androidx.room.Room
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
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.focus.FocusCheckpointStore
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
class StrictLockRecoveryRepositoryTest {

    private lateinit var context: Context
    private lateinit var db: GemVaultDatabase
    private lateinit var dePrefs: SharedPreferences
    private lateinit var cpPrefs: SharedPreferences
    private lateinit var checkpointStore: FocusCheckpointStore
    private lateinit var repository: StrictLockRecoveryRepository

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
        dePrefs = context.getSharedPreferences("gemvault_repo_de_test", Context.MODE_PRIVATE)
        dePrefs.edit().clear().commit()
        cpPrefs = context.getSharedPreferences("gemvault_repo_cp_test", Context.MODE_PRIVATE)
        cpPrefs.edit().clear().commit()
        checkpointStore = FocusCheckpointStore(cpPrefs)
        repository = StrictLockRecoveryRepository.createForTest(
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

    @Test
    fun staleWorkerExpiration_cannotDeleteReplacementOwnerLock() = runBlocking {
        val oldOwner = LockOwnerKey("active_focus_session", "FOCUS_SESSION", "1")
        val newStartWall = 2_000_000L
        val newEntity = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "2",
            startWallMs = newStartWall,
            startElapsedRealtimeMs = 50_000L,
            durationMs = 3_600_000L,
            bootCountAtStart = 3,
            uninstallProtected = true
        )
        assertTrue(repository.upsertValidatedLock(newEntity, "focus-2-$newStartWall-new", 50_000L, newStartWall))

        // Stale worker attempts to terminate old owner 1 with old startWallMs.
        repository.terminateLockOwner(
            owner = oldOwner,
            instanceId = "focus-1-1000000-old",
            expectedStartWallMs = 1_000_000L,
            reason = LockTerminalReason.EXPIRED,
            terminalWallMs = 1_500_000L,
            deleteRoomRow = true
        )

        val storedRoom = db.strictLockStateDao().getById("active_focus_session")
        assertNotNull(storedRoom)
        assertEquals("2", storedRoom!!.sourceId)
        assertEquals(newStartWall, storedRoom.startWallMs)

        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertEquals(listOf("2"), doc.active.map { it.sourceId })
        assertEquals(listOf("2"), repository.effectiveLocks.value.locks.map { it.sourceId })
    }

    @Test
    fun terminatedFocusLock_withStaleRoomRow_cleanedUpConditionally_neverResurrected() = runBlocking {
        val startWall = 1_700_000_000_000L
        val entity = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "10",
            startWallMs = startWall,
            startElapsedRealtimeMs = 10_000L,
            durationMs = 3_600_000L,
            bootCountAtStart = 2,
            uninstallProtected = true
        )
        // Simulate stale Room row left behind after DE terminal was written.
        db.strictLockStateDao().upsert(entity)
        val instance = LockInstanceKey(
            LockOwnerKey("active_focus_session", "FOCUS_SESSION", "10"),
            "focus-10-$startWall-dead"
        )
        DirectBootLockStore.terminateInstanceAtomic(dePrefs, instance, LockTerminalReason.COMPLETED, startWall + 50_000L)

        val plan = repository.reconcileAll(
            ceUnlocked = true,
            currentElapsedMs = 20_000L,
            nowWallMs = startWall + 60_000L,
            currentBootCount = 2
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertNull(db.strictLockStateDao().getById("active_focus_session"))
        assertTrue(repository.effectiveLocks.value.locks.isEmpty())
        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertTrue(doc.active.isEmpty())
    }

    @Test
    fun newerDeExpiration_rejectsOlderRoomPositiveFallback_recordsExpiredTerminal() = runBlocking {
        val eightHours = 8 * 3_600_000L
        val sevenHours = 7 * 3_600_000L
        val nineHours = 9 * 3_600_000L
        val startWall = 1_700_000_000_000L
        val sessionId = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = eightHours,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = startWall
            )
        )
        val roomEntity = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = sessionId.toString(),
            startWallMs = startWall,
            startElapsedRealtimeMs = 100_000L,
            durationMs = eightHours,
            bootCountAtStart = 7,
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(roomEntity)
        val deSnapshot = DirectBootLockSnapshot(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = sessionId.toString(),
            startWallMs = startWall,
            startElapsedRealtimeMs = 100_000L,
            lastKnownElapsedRealtimeMs = 100_000L + sevenHours,
            lastKnownWallMs = startWall + sevenHours,
            durationMs = eightHours,
            bootCountAtStart = 7,
            uninstallProtected = true,
            instanceId = "focus-$sessionId-$startWall-de"
        )
        DirectBootLockStore.upsertActiveAtomic(dePrefs, deSnapshot)

        val plan = repository.reconcileAll(
            ceUnlocked = true,
            currentElapsedMs = 5_000L,
            nowWallMs = startWall + nineHours,
            currentBootCount = 8
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertNull(db.strictLockStateDao().getById("active_focus_session"))
        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertTrue(doc.active.isEmpty())
        assertTrue(doc.terminals.any { it.reason == LockTerminalReason.EXPIRED })
    }

    @Test
    fun optionalPolicyRemoval_doesNotTerminateFocusSession_andNewPolicyGetsDistinctInstance() = runBlocking {
        val coordinator = FocusEngineCoordinator.createForTest(
            context = context,
            database = db,
            checkpointStore = checkpointStore,
            lockRepository = repository,
            autoRestoreOnInit = false
        )
        try {
            val started = coordinator.startSessionOrNull(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    ultraFocus = UltraFocusConfig(strictMode = false, blockHomeScreen = true)
                )
            )!!
            val firstDoc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
            val firstPolicyInstance = firstDoc.active.single().instanceId

            // Remove optional policy during non-strict session: session remains RUNNING.
            val afterRemoval = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = false, blockHomeScreen = false)
            )
            assertNotNull(afterRemoval)
            assertEquals(FocusSessionStatus.RUNNING, db.focusSessionDao().getById(started.sessionId)?.status)
            assertNull(db.strictLockStateDao().getById("active_focus_session"))
            val removedDoc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
            assertTrue(removedDoc.active.isEmpty())
            assertTrue(removedDoc.terminals.any {
                it.instance.instanceId == firstPolicyInstance && it.reason == LockTerminalReason.POLICY_REMOVED
            })

            // Re-enable optional policy in same session: MUST get a distinct new instanceId.
            val afterReenable = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = false, blockHomeScreen = true)
            )
            assertNotNull(afterReenable)
            val reenabledDoc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
            val secondPolicyInstance = reenabledDoc.active.single().instanceId
            assertTrue(firstPolicyInstance != secondPolicyInstance)
            assertNotNull(db.strictLockStateDao().getById("active_focus_session"))
        } finally {
            coordinator.closeForTest()
        }
    }

    @Test
    fun failedDeCommit_setsDurabilityRepairPending_andDoesNotAcknowledgeSuccess() = runBlocking {
        val failingPrefs = FailingCommitSharedPreferences(dePrefs)
        val failingRepo = StrictLockRecoveryRepository.createForTest(
            context = context,
            database = db,
            dePrefs = failingPrefs,
            checkpointStore = checkpointStore
        )
        val entity = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "55",
            startWallMs = 1_700_000_000_000L,
            startElapsedRealtimeMs = 10_000L,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )

        val ok = failingRepo.upsertValidatedLock(entity, "focus-55-fail", 10_000L, 1_700_000_000_000L)
        assertFalse(ok)
        assertTrue(failingRepo.durabilityRepairPending.value)
        assertNull(db.strictLockStateDao().getById("active_focus_session"))
    }

    @Test
    fun concurrentReconcileAndNewOwnerMutation_serializedWithoutOverwrite() = runBlocking {
        val nowWall = 1_700_000_000_000L
        val nowElapsed = 20_000L
        val sessionA = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 600_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = nowWall
            )
        )
        val sessionB = db.focusSessionDao().insertNew(
            FocusSessionEntity(
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 600_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = LocalDate.now().toString(),
                startWallMs = nowWall + 1_000L
            )
        )
        val entityA = StrictLockStateEntity(
            lockId = "lock_a",
            sourceType = "FOCUS_SESSION",
            sourceId = sessionA.toString(),
            startWallMs = nowWall,
            startElapsedRealtimeMs = nowElapsed,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )
        val entityB = StrictLockStateEntity(
            lockId = "lock_b",
            sourceType = "FOCUS_SESSION",
            sourceId = sessionB.toString(),
            startWallMs = nowWall + 1_000L,
            startElapsedRealtimeMs = nowElapsed,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )

        listOf(
            async { repository.upsertValidatedLock(entityA, "inst-a", nowElapsed, nowWall) },
            async { repository.upsertValidatedLock(entityB, "inst-b", nowElapsed, nowWall + 1_000L) },
            async { repository.reconcileAll(ceUnlocked = true, nowElapsed, nowWall + 2_000L, 1) }
        ).awaitAll()

        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertEquals(setOf("lock_a", "lock_b"), doc.active.map { it.lockId }.toSet())
        assertNotNull(db.strictLockStateDao().getById("lock_a"))
        assertNotNull(db.strictLockStateDao().getById("lock_b"))
    }

    @Test
    fun ceLockedReconciliation_doesNotInferScheduleOwnerDeletion() = runBlocking {
        val nowWall = 1_700_000_000_000L
        val nowElapsed = 20_000L
        val schedSnap = DirectBootLockSnapshot(
            lockId = "schedule_99",
            sourceType = "SCHEDULE",
            sourceId = "99",
            startWallMs = nowWall,
            startElapsedRealtimeMs = nowElapsed,
            lastKnownElapsedRealtimeMs = nowElapsed,
            lastKnownWallMs = nowWall,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true,
            instanceId = "schedule-99-$nowWall"
        )
        DirectBootLockStore.upsertActiveAtomic(dePrefs, schedSnap)

        val plan = repository.reconcileAll(
            ceUnlocked = false,
            currentElapsedMs = nowElapsed + 10_000L,
            nowWallMs = nowWall + 10_000L,
            currentBootCount = 1
        )

        assertEquals(listOf("schedule_99"), plan.effectiveLocks.map { it.lockId })
        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertEquals(listOf("schedule_99"), doc.active.map { it.lockId })
        assertTrue(doc.terminals.isEmpty())
    }

    private class FailingCommitSharedPreferences(
        private val delegate: SharedPreferences
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = FailingCommitEditor(delegate.edit())
    }

    private class FailingCommitEditor(
        private val delegate: SharedPreferences.Editor
    ) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { delegate.putString(key, value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { delegate.putStringSet(key, values) }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { delegate.putInt(key, value) }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { delegate.putLong(key, value) }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { delegate.putFloat(key, value) }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { delegate.putBoolean(key, value) }
        override fun remove(key: String?): SharedPreferences.Editor = apply { delegate.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { delegate.clear() }
        override fun commit(): Boolean = false
        override fun apply() = delegate.apply()
    }
}
