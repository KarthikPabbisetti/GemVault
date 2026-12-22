package com.example.gemvault.data.local

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.room.withTransaction
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.data.local.dao.deleteObserved
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.focus.FocusCheckpointRead
import com.example.gemvault.focus.FocusCheckpointStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Authoritative owner of Room + Direct Boot strict-lock state mutations and recovery sweeps.
 * All public mutators and [reconcileAll] run under [StrictLockMutationCoordinator.serialized].
 */
class StrictLockRecoveryRepository internal constructor(
    private val appContext: Context,
    private val databaseProvider: () -> GemVaultDatabase,
    private val dePrefsProvider: () -> SharedPreferences,
    private val checkpointStoreProvider: () -> FocusCheckpointStore
) : EffectiveLockStateSource {

    private val generation = AtomicLong(0L)

    private val _effectiveLocks = MutableStateFlow(
        EffectiveLockProjection(generation = 0L, ready = false, locks = emptyList())
    )
    override val effectiveLocks: StateFlow<EffectiveLockProjection> = _effectiveLocks.asStateFlow()

    private val _durabilityRepairPending = MutableStateFlow(false)
    val durabilityRepairPending: StateFlow<Boolean> = _durabilityRepairPending.asStateFlow()

    suspend fun upsertValidatedLock(
        entity: StrictLockStateEntity,
        instanceId: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ): Boolean = StrictLockMutationCoordinator.serialized {
        upsertValidatedLockLocked(entity, instanceId, nowElapsedMs, nowWallMs)
    }

    internal suspend fun upsertValidatedLockLocked(
        entity: StrictLockStateEntity,
        instanceId: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ): Boolean {
        val snapshot = DirectBootLockSnapshot(
            lockId = entity.lockId,
            sourceType = entity.sourceType,
            sourceId = entity.sourceId,
            startWallMs = entity.startWallMs,
            startElapsedRealtimeMs = entity.startElapsedRealtimeMs,
            lastKnownElapsedRealtimeMs = maxOf(entity.startElapsedRealtimeMs, nowElapsedMs),
            lastKnownWallMs = nowWallMs,
            durationMs = entity.durationMs,
            bootCountAtStart = entity.bootCountAtStart,
            accumulatedPreRebootMs = entity.accumulatedPreRebootMs,
            hideHomeScreen = entity.hideHomeScreen,
            blockSplitScreen = entity.blockSplitScreen,
            blockFloatingWindow = entity.blockFloatingWindow,
            uninstallProtected = entity.uninstallProtected,
            instanceId = instanceId
        )
        val instanceKey = snapshot.instanceKey()
        val dePrefs = dePrefsProvider()
        val updatedDoc = try {
            DirectBootLockStore.upsertActiveAtomic(dePrefs, snapshot)
        } catch (_: LockPersistenceException) {
            _durabilityRepairPending.value = true
            return false
        }
        if (updatedDoc.terminals.any { it.instance == instanceKey }) {
            // Terminal wins: refuse to write a terminated instance back into Room.
            return false
        }

        val db = databaseProvider()
        val lockDao = db.strictLockStateDao()
        db.withTransaction {
            val inserted = lockDao.insertIfAbsent(entity)
            if (inserted == -1L) {
                val existing = lockDao.getById(entity.lockId)
                if (existing != null &&
                    existing.ownerKey() == entity.ownerKey() &&
                    existing.startWallMs == entity.startWallMs &&
                    existing.durationMs == entity.durationMs &&
                    existing.hideHomeScreen == entity.hideHomeScreen &&
                    existing.blockSplitScreen == entity.blockSplitScreen &&
                    existing.blockFloatingWindow == entity.blockFloatingWindow &&
                    existing.uninstallProtected == entity.uninstallProtected
                ) {
                    lockDao.updateClockIfUnchanged(
                        lockId = existing.lockId,
                        sourceType = existing.sourceType,
                        sourceId = existing.sourceId,
                        expectedStartWallMs = existing.startWallMs,
                        expectedStartElapsedMs = existing.startElapsedRealtimeMs,
                        expectedDurationMs = existing.durationMs,
                        expectedBootCount = existing.bootCountAtStart,
                        expectedAccumulatedMs = existing.accumulatedPreRebootMs,
                        newStartElapsedMs = entity.startElapsedRealtimeMs,
                        newBootCount = entity.bootCountAtStart,
                        newAccumulatedMs = entity.accumulatedPreRebootMs
                    )
                } else if (existing != null) {
                    if (lockDao.deleteObserved(existing)) {
                        lockDao.insertIfAbsent(entity)
                    }
                }
            }
        }

        val current = _effectiveLocks.value
        val nextLocks = current.locks.filterNot { it.lockId == entity.lockId } + entity
        _effectiveLocks.value = EffectiveLockProjection(
            generation = generation.incrementAndGet(),
            ready = true,
            locks = nextLocks
        )
        return true
    }

    suspend fun terminateLockOwner(
        owner: LockOwnerKey,
        instanceId: String,
        expectedStartWallMs: Long,
        reason: LockTerminalReason,
        terminalWallMs: Long = System.currentTimeMillis(),
        deleteRoomRow: Boolean = true
    ): Boolean = StrictLockMutationCoordinator.serialized {
        terminateLockOwnerLocked(
            owner = owner,
            instanceId = instanceId,
            expectedStartWallMs = expectedStartWallMs,
            reason = reason,
            terminalWallMs = terminalWallMs,
            deleteRoomRow = deleteRoomRow
        )
    }

    internal fun findActiveLockForOwnerLocked(
        owner: LockOwnerKey
    ): DirectBootLockSnapshot? {
        val doc = (DirectBootLockStore.readDocument(dePrefsProvider()) as? DirectBootReadResult.Valid)
            ?.document ?: return null
        return doc.active.firstOrNull { it.ownerKey() == owner }
    }

    internal fun findActiveInstanceIdLocked(
        owner: LockOwnerKey,
        expectedStartWallMs: Long
    ): String? {
        val doc = (DirectBootLockStore.readDocument(dePrefsProvider()) as? DirectBootReadResult.Valid)
            ?.document ?: return null
        return doc.active
            .firstOrNull { it.ownerKey() == owner && it.startWallMs == expectedStartWallMs }
            ?.resolvedInstanceId()
    }

    internal suspend fun terminateLockOwnerLocked(
        owner: LockOwnerKey,
        instanceId: String,
        expectedStartWallMs: Long,
        reason: LockTerminalReason,
        terminalWallMs: Long = System.currentTimeMillis(),
        deleteRoomRow: Boolean = true
    ): Boolean {
        val safeWallMs = maxOf(terminalWallMs, 1L)
        val instance = LockInstanceKey(owner = owner, instanceId = instanceId)
        val dePrefs = dePrefsProvider()
        var deFailed = false
        try {
            DirectBootLockStore.terminateInstanceAtomic(dePrefs, instance, reason, safeWallMs)
        } catch (_: LockPersistenceException) {
            deFailed = true
            _durabilityRepairPending.value = true
        }

        if (deleteRoomRow) {
            databaseProvider().strictLockStateDao().deleteIfOwnerMatches(
                lockId = owner.lockId,
                sourceType = owner.sourceType,
                sourceId = owner.sourceId,
                startWallMs = expectedStartWallMs
            )
        }

        val current = _effectiveLocks.value
        val nextLocks = current.locks.filterNot {
            it.ownerKey() == owner && it.startWallMs == expectedStartWallMs
        }
        _effectiveLocks.value = EffectiveLockProjection(
            generation = generation.incrementAndGet(),
            ready = !deFailed && current.ready,
            locks = nextLocks
        )
        return !deFailed
    }

    suspend fun reconcileAll(
        ceUnlocked: Boolean = UserStorageAvailability.isCredentialStorageAvailable(appContext),
        currentElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis(),
        currentBootCount: Int = DetoxTimerManager.getCurrentBootCount(appContext)
    ): RecoveryPlan = StrictLockMutationCoordinator.serialized {
        reconcileAllLocked(
            ceUnlocked = ceUnlocked,
            currentElapsedMs = currentElapsedMs,
            nowWallMs = nowWallMs,
            currentBootCount = currentBootCount
        )
    }

    internal suspend fun reconcileAllLocked(
        ceUnlocked: Boolean,
        currentElapsedMs: Long,
        nowWallMs: Long,
        currentBootCount: Int
    ): RecoveryPlan {
        val dePrefs = dePrefsProvider()
        val deRead = DirectBootLockStore.readDocument(dePrefs)

        var ceReadSucceeded = false
        var roomLocks: List<StrictLockStateEntity> = emptyList()
        val focusRunningInstanceIds = mutableSetOf<String>()
        val focusFinishingInstanceIds = mutableSetOf<String>()
        val activeFocusOwners = mutableMapOf<Long, Long>()
        val terminalFocusSessionIds = mutableMapOf<Long, LockTerminalReason>()
        val existingScheduleIds = mutableSetOf<Long>()
        val activeScheduleOwners = mutableSetOf<Long>()

        if (ceUnlocked) {
            try {
                val db = databaseProvider()
                roomLocks = db.strictLockStateDao().getAllActive()
                when (val cp = runCatching { checkpointStoreProvider().read() }.getOrNull()) {
                    is FocusCheckpointRead.Running -> focusRunningInstanceIds.add(cp.instanceId)
                    is FocusCheckpointRead.Finishing -> focusFinishingInstanceIds.add(cp.pending.instanceId)
                    else -> Unit
                }

                val runningSessions = db.focusSessionDao().getAllRunning()
                runningSessions.forEach { activeFocusOwners[it.id] = it.startWallMs }

                val referencedFocusIds = buildSet {
                    roomLocks.filter { it.sourceType == StrictLockRecoveryDecisionEngine.SOURCE_FOCUS_SESSION }
                        .mapNotNullTo(this) { it.sourceId.toLongOrNull() }
                    if (deRead is DirectBootReadResult.Valid) {
                        deRead.document.active
                            .filter { it.sourceType == StrictLockRecoveryDecisionEngine.SOURCE_FOCUS_SESSION }
                            .mapNotNullTo(this) { it.sourceId.toLongOrNull() }
                    }
                }
                for (focusId in referencedFocusIds) {
                    if (focusId in activeFocusOwners) continue
                    val session = db.focusSessionDao().getById(focusId)
                    if (session != null && session.status != FocusSessionStatus.RUNNING) {
                        terminalFocusSessionIds[focusId] = if (session.status == FocusSessionStatus.COMPLETED) {
                            LockTerminalReason.COMPLETED
                        } else {
                            LockTerminalReason.CANCELLED
                        }
                    }
                }

                val schedules = db.scheduleDao().getAll()
                schedules.forEach { sched ->
                    existingScheduleIds.add(sched.id)
                    val snoozed = sched.snoozedUntilMs?.let { it > nowWallMs } == true
                    if (sched.isEnabled && sched.status == ScheduleStatus.ACTIVE && !snoozed) {
                        activeScheduleOwners.add(sched.id)
                    }
                }
                ceReadSucceeded = true
            } catch (_: Throwable) {
                ceReadSucceeded = false
            }
        }

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = deRead,
                roomLocks = roomLocks,
                ceUnlocked = ceUnlocked,
                ceReadSucceeded = ceReadSucceeded,
                focusRunningInstanceIds = focusRunningInstanceIds,
                focusFinishingInstanceIds = focusFinishingInstanceIds,
                terminalFocusSessionIds = terminalFocusSessionIds,
                activeFocusOwners = activeFocusOwners,
                existingScheduleIds = existingScheduleIds,
                activeScheduleOwners = activeScheduleOwners,
                nowWallMs = nowWallMs,
                nowElapsedRealtimeMs = currentElapsedMs,
                currentBootCount = currentBootCount
            )
        )

        var sawPersistenceFailure = plan.degradedReason != null
        if (plan.degradedReason == null) {
            // 1) Record newly discovered terminal evidence in DE first so older Room rows can never resurrect.
            for (action in plan.deTerminalsToRecord) {
                try {
                    DirectBootLockStore.terminateInstanceAtomic(
                        dePrefs,
                        action.instance,
                        action.reason,
                        action.terminalWallMs
                    )
                } catch (_: LockPersistenceException) {
                    sawPersistenceFailure = true
                }
            }

            // 2) Upsert validated active / reboot-rebased DE locks.
            for (snap in plan.deLocksToUpsert) {
                try {
                    DirectBootLockStore.upsertActiveAtomic(dePrefs, snap)
                } catch (_: LockPersistenceException) {
                    sawPersistenceFailure = true
                }
            }

            // 3) Apply conditional Room deletes and clock repairs ONLY when CE unlocked & read succeeded.
            if (ceUnlocked && ceReadSucceeded) {
                val lockDao = databaseProvider().strictLockStateDao()
                for (row in plan.roomLocksToDeleteObserved) {
                    lockDao.deleteObserved(row)
                }
                for (row in plan.roomLocksToDeleteByOwner) {
                    lockDao.deleteIfOwnerMatches(
                        lockId = row.lockId,
                        sourceType = row.sourceType,
                        sourceId = row.sourceId,
                        startWallMs = row.startWallMs
                    )
                }
                for (repair in plan.roomClocksToRepair) {
                    val expected = repair.expected
                    val updated = lockDao.updateClockIfUnchanged(
                        lockId = expected.lockId,
                        sourceType = expected.sourceType,
                        sourceId = expected.sourceId,
                        expectedStartWallMs = expected.startWallMs,
                        expectedStartElapsedMs = expected.startElapsedRealtimeMs,
                        expectedDurationMs = expected.durationMs,
                        expectedBootCount = expected.bootCountAtStart,
                        expectedAccumulatedMs = expected.accumulatedPreRebootMs,
                        newStartElapsedMs = repair.newStartElapsedMs,
                        newBootCount = repair.newBootCount,
                        newAccumulatedMs = repair.newAccumulatedMs
                    )
                    if (updated == 0) {
                        // Never fall back to unconditional REPLACE; re-read current state instead.
                        lockDao.getById(expected.lockId)
                    }
                }

                // 4) Retire terminal records ONLY when all prior mutations succeeded cleanly.
                if (!sawPersistenceFailure) {
                    for (instance in plan.retirableTerminals) {
                        try {
                            DirectBootLockStore.retireTerminalRecordAtomic(dePrefs, instance)
                        } catch (_: LockPersistenceException) {
                            sawPersistenceFailure = true
                        }
                    }
                }
            }
        }

        _durabilityRepairPending.value = sawPersistenceFailure
        _effectiveLocks.value = EffectiveLockProjection(
            generation = generation.incrementAndGet(),
            ready = plan.degradedReason == null && !sawPersistenceFailure,
            locks = plan.effectiveLocks
        )
        return plan
    }

    companion object {
        @Volatile
        private var INSTANCE: StrictLockRecoveryRepository? = null

        fun getInstance(context: Context): StrictLockRecoveryRepository {
            val appCtx = context.applicationContext
            val existing = INSTANCE
            if (existing != null && existing.appContext === appCtx) {
                return existing
            }
            return synchronized(this) {
                val locked = INSTANCE
                if (locked != null && locked.appContext === appCtx) {
                    locked
                } else {
                    StrictLockRecoveryRepository(
                        appContext = appCtx,
                        databaseProvider = { GemVaultDatabase.getInstance(appCtx) },
                        dePrefsProvider = { DirectBootLockStore.prefs(appCtx) },
                        checkpointStoreProvider = { FocusCheckpointStore(appCtx) }
                    ).also { INSTANCE = it }
                }
            }
        }

        internal fun createForTest(
            context: Context,
            database: GemVaultDatabase,
            dePrefs: SharedPreferences,
            checkpointStore: FocusCheckpointStore
        ): StrictLockRecoveryRepository = StrictLockRecoveryRepository(
            appContext = context.applicationContext,
            databaseProvider = { database },
            dePrefsProvider = { dePrefs },
            checkpointStoreProvider = { checkpointStore }
        )

        internal fun resetForTest() {
            synchronized(this) {
                INSTANCE = null
            }
        }
    }
}
