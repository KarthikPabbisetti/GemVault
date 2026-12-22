package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.LockTerminalReason
import com.example.gemvault.data.local.StrictLockRecoveryRepository
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.repository.ScheduleAlarmScheduler
import com.example.gemvault.data.repository.ScheduleMutationRepository
import com.example.gemvault.data.repository.ScheduleMutationResult
import com.example.gemvault.data.repository.SchedulePolicyStore
import com.example.gemvault.focus.FocusCheckpointStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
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
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScheduleMutationRepositoryTest {

    private lateinit var context: Context
    private lateinit var db: GemVaultDatabase
    private lateinit var dePrefs: SharedPreferences
    private lateinit var cpPrefs: SharedPreferences
    private lateinit var lockRepo: StrictLockRecoveryRepository
    private lateinit var fakePolicies: FakePolicyStore
    private lateinit var fakeAlarms: FakeAlarmScheduler
    private var nowMs: Long = LocalDateTime.of(2026, 12, 22, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private lateinit var repo: ScheduleMutationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSystemService(UserManager::class.java)?.let {
            Shadows.shadowOf(it).setUserUnlocked(true)
        }
        db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dePrefs = context.getSharedPreferences("gemvault_sched_mut_de", Context.MODE_PRIVATE)
        dePrefs.edit().clear().commit()
        cpPrefs = context.getSharedPreferences("gemvault_sched_mut_cp", Context.MODE_PRIVATE)
        cpPrefs.edit().clear().commit()
        lockRepo = StrictLockRecoveryRepository.createForTest(
            context = context,
            database = db,
            dePrefs = dePrefs,
            checkpointStore = FocusCheckpointStore(cpPrefs)
        )
        fakePolicies = FakePolicyStore()
        fakeAlarms = FakeAlarmScheduler()
        repo = ScheduleMutationRepository.createForTest(
            context = context,
            database = db,
            lockRepository = lockRepo,
            policyStore = fakePolicies,
            alarmScheduler = fakeAlarms,
            clock = { nowMs },
            zoneProvider = { ZoneOffset.UTC }
        )
    }

    @After
    fun tearDown() {
        repo.closeForTest()
        db.close()
    }

    private suspend fun insertSchedule(
        title: String = "Morning Focus",
        type: ScheduleType = ScheduleType.RECURRING,
        startMinute: Int = 540,
        endMinute: Int = 660,
        isEnabled: Boolean = true,
        isStrict: Boolean = false,
        status: ScheduleStatus = ScheduleStatus.SCHEDULED,
        snoozedUntilMs: Long? = null
    ): ScheduleEntity {
        val id = db.scheduleDao().upsert(
            ScheduleEntity(
                title = title,
                emoji = "📚",
                type = type,
                daysOfWeekBitmask = 127,
                startMinuteOfDay = startMinute,
                endMinuteOfDay = endMinute,
                isEnabled = isEnabled,
                isStrict = isStrict,
                status = status,
                snoozedUntilMs = snoozedUntilMs
            )
        )
        return db.scheduleDao().getById(id)!!
    }

    @Test
    fun disableSchedule_updatesEnabledAndStatusAtomically() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.ACTIVE, isEnabled = true, isStrict = false)
        val lockEntity = StrictLockStateEntity(
            lockId = "schedule_${sched.id}",
            sourceType = "SCHEDULE",
            sourceId = sched.id.toString(),
            startWallMs = nowMs - 60_000L,
            startElapsedRealtimeMs = 10_000L,
            durationMs = 3_600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )
        lockRepo.upsertValidatedLock(lockEntity, "schedule-${sched.id}-${lockEntity.startWallMs}", 10_000L, nowMs)

        val result = repo.setEnabled(sched.id, false)
        assertEquals(ScheduleMutationResult.Applied, result)

        val updated = db.scheduleDao().getById(sched.id)!!
        assertFalse(updated.isEnabled)
        assertEquals(ScheduleStatus.PAUSED, updated.status)
        assertNull(updated.snoozedUntilMs)
        assertNull(db.strictLockStateDao().getById("schedule_${sched.id}"))
        val doc = (DirectBootLockStore.readDocument(dePrefs) as DirectBootReadResult.Valid).document
        assertTrue(doc.active.isEmpty())
        assertTrue(doc.terminals.any { it.reason == LockTerminalReason.CANCELLED })
        assertEquals(1, fakeAlarms.reconcileCalls)
    }

    @Test
    fun snoozeSchedule_preservesSnoozedUntil() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.ACTIVE, isEnabled = true, isStrict = false)
        val durationMs = 15 * 60_000L
        val expectedSnoozeUntil = nowMs + durationMs

        val result = repo.snooze(sched.id, durationMs)
        assertEquals(ScheduleMutationResult.Applied, result)

        val updated = db.scheduleDao().getById(sched.id)!!
        assertEquals(ScheduleStatus.PAUSED, updated.status)
        assertEquals(expectedSnoozeUntil, updated.snoozedUntilMs)
        assertNull(db.streakRecordDao().getByDay("2026-12-22"))
        assertEquals(1, fakeAlarms.reconcileCalls)
    }

    @Test
    fun deleteSchedule_removesMatchingOwnerOnly() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.SCHEDULED, isEnabled = true)
        fakePolicies.upsertPolicy(ScheduleExtraPolicy(scheduleId = sched.id, blockNotifications = true))
        val lockEntity = StrictLockStateEntity(
            lockId = "schedule_${sched.id}",
            sourceType = "SCHEDULE",
            sourceId = sched.id.toString(),
            startWallMs = nowMs - 10_000L,
            startElapsedRealtimeMs = 10_000L,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )
        lockRepo.upsertValidatedLock(lockEntity, "schedule-${sched.id}-${lockEntity.startWallMs}", 10_000L, nowMs)

        val result = repo.delete(sched.id)
        assertEquals(ScheduleMutationResult.Applied, result)
        assertNull(db.scheduleDao().getById(sched.id))
        assertNull(db.strictLockStateDao().getById("schedule_${sched.id}"))
        assertNull(fakePolicies.policies[sched.id])
        assertEquals(listOf(sched.id), fakeAlarms.cancelledIds)
    }

    @Test
    fun deleteSchedule_missingOwnerIsIdempotent() = runBlocking {
        fakePolicies.upsertPolicy(ScheduleExtraPolicy(scheduleId = 999L, blockNotifications = true))

        val result = repo.delete(999L)
        assertEquals(ScheduleMutationResult.NotFound, result)
        assertNull(fakePolicies.policies[999L])
    }

    @Test
    fun staleDelete_doesNotDeleteReplacementDefinition() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.PAUSED, isEnabled = false)
        val result = repo.delete(
            scheduleId = sched.id,
            expectedStatus = ScheduleStatus.SCHEDULED,
            expectedEnabled = true
        )
        assertEquals(ScheduleMutationResult.Unchanged, result)
        assertNotNull(db.scheduleDao().getById(sched.id))
    }

    @Test
    fun failedPolicyRemoval_isRepairable() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.SCHEDULED, isEnabled = true)
        fakePolicies.upsertPolicy(ScheduleExtraPolicy(scheduleId = sched.id, blockNotifications = true))
        fakePolicies.failRemove = true

        val deleteResult = repo.delete(sched.id)
        assertEquals(ScheduleMutationResult.RepairPending, deleteResult)
        assertNull(db.scheduleDao().getById(sched.id))
        assertNotNull(fakePolicies.policies[sched.id])

        // Once DataStore recovers, repairOrphanSchedulePolicies removes the orphaned policy.
        fakePolicies.failRemove = false
        assertEquals(1, repo.repairOrphanSchedulePolicies())
        assertNull(fakePolicies.policies[sched.id])
    }

    @Test
    fun scheduleEdit_preservesCurrentLifecycleFields() = runBlocking {
        val futureSnooze = nowMs + 30 * 60_000L
        val sched = insertSchedule(
            title = "Old Title",
            startMinute = 720,
            endMinute = 780,
            isEnabled = false,
            status = ScheduleStatus.PAUSED,
            snoozedUntilMs = futureSnooze
        )

        val result = repo.saveSchedule(
            scheduleId = sched.id,
            title = "Updated Title",
            emoji = "🎯",
            type = ScheduleType.RECURRING,
            startMinuteOfDay = 840,
            endMinuteOfDay = 900,
            isStrict = false,
            ringStartAlarm = true
        )
        assertEquals(ScheduleMutationResult.Applied, result)

        val stored = db.scheduleDao().getById(sched.id)!!
        assertEquals("Updated Title", stored.title)
        assertEquals(840, stored.startMinuteOfDay)
        assertEquals(900, stored.endMinuteOfDay)
        // Lifecycle state preserved despite edit!
        assertFalse(stored.isEnabled)
        assertEquals(ScheduleStatus.PAUSED, stored.status)
        assertEquals(futureSnooze, stored.snoozedUntilMs)
    }

    @Test
    fun scheduleHomePolicy_normalizedToSafeValue() = runBlocking {
        val invalid = repo.saveSchedule(
            scheduleId = 0L,
            title = "Equal Times",
            emoji = "⛔",
            type = ScheduleType.RECURRING,
            startMinuteOfDay = 600,
            endMinuteOfDay = 600
        )
        assertTrue(invalid is ScheduleMutationResult.Invalid)

        val saved = repo.saveSchedule(
            scheduleId = 0L,
            title = "No Home Block",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            startMinuteOfDay = 900,
            endMinuteOfDay = 960,
            blockHomeScreen = true
        )
        assertEquals(ScheduleMutationResult.Applied, saved)
        val policy = fakePolicies.policies.values.single()
        assertFalse(policy.blockHomeScreen)

        // Legacy encoded string with blockHomeScreen=true also decodes normalized to false.
        val legacyDecoded = ScheduleExtraPolicy.decodeMap("1|Morning+Chime|5|4|true|true")
        assertFalse(legacyDecoded[1L]!!.blockHomeScreen)
        assertTrue(legacyDecoded[1L]!!.blockNotifications)
    }

    @Test
    fun viewModelCancellation_doesNotFabricateCompletedMutation() = runBlocking {
        val sched = insertSchedule(status = ScheduleStatus.SCHEDULED, isEnabled = true)
        val callerJob = launch {
            val deferred = async { repo.setEnabled(sched.id, false) }
            deferred.cancel(CancellationException("ViewModel cleared mid-flight"))
        }
        callerJob.join()

        // Allow repoScope coroutine to finish cleanly on its own scope.
        val followUp = repo.setEnabled(sched.id, false)
        assertTrue(followUp == ScheduleMutationResult.Unchanged || followUp == ScheduleMutationResult.Applied)
        val stored = db.scheduleDao().getById(sched.id)!!
        assertFalse(stored.isEnabled)
        assertEquals(ScheduleStatus.PAUSED, stored.status)
    }

    private class FakePolicyStore : SchedulePolicyStore {
        val policies = linkedMapOf<Long, ScheduleExtraPolicy>()
        var failRemove = false

        override suspend fun getAllPolicies(): Map<Long, ScheduleExtraPolicy> = policies.toMap()

        override suspend fun upsertPolicy(policy: ScheduleExtraPolicy) {
            policies[policy.scheduleId] = policy.normalized()
        }

        override suspend fun removePolicy(scheduleId: Long) {
            if (failRemove) throw IOException("simulated DataStore failure")
            policies.remove(scheduleId)
        }
    }

    private class FakeAlarmScheduler : ScheduleAlarmScheduler {
        var reconcileCalls = 0
        val cancelledIds = mutableListOf<Long>()

        override suspend fun reconcileAll() {
            reconcileCalls++
        }

        override fun cancel(scheduleId: Long) {
            cancelledIds.add(scheduleId)
        }
    }
}
