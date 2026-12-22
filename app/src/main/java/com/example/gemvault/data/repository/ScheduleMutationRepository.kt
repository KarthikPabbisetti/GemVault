package com.example.gemvault.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.LockOwnerKey
import com.example.gemvault.data.local.LockTerminalReason
import com.example.gemvault.data.local.StrictLockMutationCoordinator
import com.example.gemvault.data.local.StrictLockRecoveryRepository
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.instanceKey
import com.example.gemvault.data.local.legacyLockInstanceId
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.scheduler.ScheduleTriggerCalculator
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

internal interface SchedulePolicyStore {
    suspend fun getAllPolicies(): Map<Long, ScheduleExtraPolicy>
    suspend fun upsertPolicy(policy: ScheduleExtraPolicy)
    suspend fun removePolicy(scheduleId: Long)
}

internal interface ScheduleAlarmScheduler {
    suspend fun reconcileAll()
    fun cancel(scheduleId: Long)
}

private class DataStoreSchedulePolicyStore(
    private val prefsRepo: UserPreferencesRepository
) : SchedulePolicyStore {
    override suspend fun getAllPolicies(): Map<Long, ScheduleExtraPolicy> =
        prefsRepo.userPreferences.first().schedulePolicies

    override suspend fun upsertPolicy(policy: ScheduleExtraPolicy) {
        prefsRepo.upsertSchedulePolicy(policy.copy(blockHomeScreen = false).normalized())
    }

    override suspend fun removePolicy(scheduleId: Long) {
        prefsRepo.removeSchedulePolicy(scheduleId)
    }
}

private class RealScheduleAlarmScheduler(
    private val appContext: Context
) : ScheduleAlarmScheduler {
    override suspend fun reconcileAll() {
        ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
    }

    override fun cancel(scheduleId: Long) {
        ScheduleAlarmManager.cancelScheduleById(appContext, scheduleId)
    }
}

/**
 * Application-scoped repository owning all schedule lifecycle mutations, conditional lock
 * withdrawals, normalized supplemental policy writes, and alarm refreshes.
 *
 * All mutations execute on an application-scoped [CoroutineScope] so cancelling a caller's
 * `viewModelScope` mid-flight cannot leave Room/DataStore partially persisted or fabricate
 * a completed mutation.
 */
class ScheduleMutationRepository internal constructor(
    private val appContext: Context,
    private val databaseProvider: () -> GemVaultDatabase,
    private val lockRepositoryProvider: () -> StrictLockRecoveryRepository,
    private val policyStore: SchedulePolicyStore,
    private val alarmScheduler: ScheduleAlarmScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zoneProvider: () -> ZoneId = ZoneId::systemDefault
) {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun nowDateTime(nowMs: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneProvider())

    private fun isScheduleLockedStrictNow(schedule: ScheduleEntity, nowMs: Long): Boolean =
        schedule.isEnabled &&
            schedule.isStrict &&
            isScheduleWindowActiveNow(schedule, nowDateTime(nowMs), zoneProvider())

    suspend fun setEnabled(scheduleId: Long, enabled: Boolean): ScheduleMutationResult =
        repoScope.async {
            var shouldRefreshAlarms = false
            val result = StrictLockMutationCoordinator.serialized {
                val nowMs = clock()
                val nowDt = nowDateTime(nowMs)
                val db = databaseProvider()
                val scheduleDao = db.scheduleDao()
                val current = scheduleDao.getById(scheduleId)
                    ?: return@serialized ScheduleMutationResult.NotFound
                if (!enabled && isScheduleLockedStrictNow(current, nowMs)) {
                    return@serialized ScheduleMutationResult.NotEligible
                }
                if (current.isEnabled == enabled) {
                    return@serialized ScheduleMutationResult.Unchanged
                }
                val newStatus = when {
                    !enabled -> ScheduleStatus.PAUSED
                    isScheduleWindowActiveNow(
                        current.copy(isEnabled = true, snoozedUntilMs = null),
                        nowDt,
                        zoneProvider()
                    ) -> ScheduleStatus.ACTIVE
                    else -> ScheduleStatus.SCHEDULED
                }
                val affected = scheduleDao.setEnabledIfCurrent(
                    id = current.id,
                    expectedEnabled = current.isEnabled,
                    enabled = enabled,
                    newStatus = newStatus
                )
                if (affected != 1) {
                    return@serialized ScheduleMutationResult.Unchanged
                }
                shouldRefreshAlarms = true
                if (!enabled) {
                    val lockOk = terminateScheduleLockLocked(
                        scheduleId = current.id,
                        reason = LockTerminalReason.CANCELLED,
                        terminalWallMs = nowMs
                    )
                    if (!lockOk) {
                        return@serialized ScheduleMutationResult.RepairPending
                    }
                }
                ScheduleMutationResult.Applied
            }
            if (shouldRefreshAlarms) {
                runCatching { alarmScheduler.reconcileAll() }
            }
            result
        }.await()

    suspend fun snooze(scheduleId: Long, durationMs: Long): ScheduleMutationResult {
        if (durationMs <= 0L) {
            return ScheduleMutationResult.Invalid("Snooze duration must be positive")
        }
        return repoScope.async {
            var shouldRefreshAlarms = false
            val result = StrictLockMutationCoordinator.serialized {
                val nowMs = clock()
                val snoozedUntilMs = nowMs + durationMs
                val db = databaseProvider()
                val scheduleDao = db.scheduleDao()
                val current = scheduleDao.getById(scheduleId)
                    ?: return@serialized ScheduleMutationResult.NotFound
                if (!current.isEnabled ||
                    current.status == ScheduleStatus.ENDED ||
                    isScheduleLockedStrictNow(current, nowMs)
                ) {
                    return@serialized ScheduleMutationResult.NotEligible
                }
                val affected = scheduleDao.snoozeIfCurrent(
                    id = current.id,
                    expectedStatus = current.status,
                    snoozedUntilMs = snoozedUntilMs
                )
                if (affected != 1) {
                    return@serialized ScheduleMutationResult.Unchanged
                }
                shouldRefreshAlarms = true
                val lockOk = terminateScheduleLockLocked(
                    scheduleId = current.id,
                    reason = LockTerminalReason.POLICY_REMOVED,
                    terminalWallMs = nowMs
                )
                if (!lockOk) {
                    return@serialized ScheduleMutationResult.RepairPending
                }
                ScheduleMutationResult.Applied
            }
            if (shouldRefreshAlarms) {
                runCatching { alarmScheduler.reconcileAll() }
            }
            result
        }.await()
    }

    suspend fun delete(
        scheduleId: Long,
        expectedStatus: ScheduleStatus? = null,
        expectedEnabled: Boolean? = null
    ): ScheduleMutationResult = repoScope.async {
        var shouldCleanupPolicy = false
        var shouldCancelAlarms = false
        var notFoundAfterCleanup = false
        var lockRepairPending = false

        val criticalResult = StrictLockMutationCoordinator.serialized {
            val nowMs = clock()
            val db = databaseProvider()
            val scheduleDao = db.scheduleDao()
            val current = scheduleDao.getById(scheduleId)
            if (current == null) {
                shouldCleanupPolicy = true
                notFoundAfterCleanup = true
                return@serialized ScheduleMutationResult.NotFound
            }
            if (isScheduleLockedStrictNow(current, nowMs)) {
                return@serialized ScheduleMutationResult.NotEligible
            }
            val statusToMatch = expectedStatus ?: current.status
            val enabledToMatch = expectedEnabled ?: current.isEnabled
            if (current.status != statusToMatch || current.isEnabled != enabledToMatch) {
                return@serialized ScheduleMutationResult.Unchanged
            }

            // Record DE terminal evidence first (without deleting Room yet — Room delete runs atomically below).
            val lockOk = terminateScheduleLockLocked(
                scheduleId = current.id,
                reason = LockTerminalReason.OWNER_REMOVED,
                terminalWallMs = nowMs,
                deleteRoomRow = false
            )
            if (!lockOk) {
                lockRepairPending = true
            }

            val deleted = db.withTransaction {
                val rows = scheduleDao.deleteIfCurrent(
                    id = current.id,
                    expectedStatus = statusToMatch,
                    expectedEnabled = enabledToMatch
                )
                if (rows != 1) {
                    return@withTransaction false
                }
                val roomLock = db.strictLockStateDao().getById(scheduleLockId(current.id))
                if (roomLock != null && roomLock.sourceType == "SCHEDULE" && roomLock.sourceId == current.id.toString()) {
                    db.strictLockStateDao().deleteIfOwnerMatches(
                        lockId = roomLock.lockId,
                        sourceType = roomLock.sourceType,
                        sourceId = roomLock.sourceId,
                        startWallMs = roomLock.startWallMs
                    )
                }
                true
            }
            if (!deleted) {
                return@serialized ScheduleMutationResult.Unchanged
            }
            shouldCleanupPolicy = true
            shouldCancelAlarms = true
            ScheduleMutationResult.Applied
        }

        if (shouldCleanupPolicy) {
            val policyFailed = runCatching { policyStore.removePolicy(scheduleId) }.isFailure
            if (policyFailed) {
                return@async ScheduleMutationResult.RepairPending
            }
        }
        if (shouldCancelAlarms) {
            runCatching { alarmScheduler.cancel(scheduleId) }
            runCatching { alarmScheduler.reconcileAll() }
        }
        when {
            notFoundAfterCleanup -> ScheduleMutationResult.NotFound
            lockRepairPending && criticalResult == ScheduleMutationResult.Applied ->
                ScheduleMutationResult.RepairPending
            else -> criticalResult
        }
    }.await()

    suspend fun saveSchedule(
        scheduleId: Long = 0L,
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int = ScheduleDayBits.ALL_DAYS,
        isStrict: Boolean = false,
        ringStartAlarm: Boolean = true,
        blockedPackages: Set<String> = emptySet(),
        alarmToneLabel: String = ScheduleExtraPolicy.DEFAULT_ALARM_TONE,
        breakMinutes: Int = ScheduleExtraPolicy.DEFAULT_BREAK_MINUTES,
        breakCount: Int = ScheduleExtraPolicy.DEFAULT_BREAK_COUNT,
        blockNotifications: Boolean = false,
        blockHomeScreen: Boolean = false,
        oneTimeDateKey: String? = null
    ): ScheduleMutationResult {
        if (!ScheduleTriggerCalculator.isValidTimeRange(startMinuteOfDay, endMinuteOfDay)) {
            return ScheduleMutationResult.Invalid("Start time and end time must be valid and distinct")
        }
        // Schedules MUST NEVER persist blockHomeScreen = true regardless of caller/UI input.
        val safeBlockHome = false
        val safeTitle = title.trim().ifEmpty { "Study Schedule" }
        val safeEmoji = emoji.ifEmpty { "📚" }
        val blockedJson = JSONArray(blockedPackages.sorted()).toString()

        return repoScope.async {
            val nowMs = clock()
            val nowDt = nowDateTime(nowMs)
            val zone = zoneProvider()
            val todayDate = nowDt.toLocalDate()
            val defaultOneTimeKey = if (type == ScheduleType.ONE_TIME) {
                val wrapsMidnight = endMinuteOfDay <= startMinuteOfDay
                val endTime = LocalTime.of(
                    (endMinuteOfDay / 60).coerceIn(0, 23),
                    (endMinuteOfDay % 60).coerceIn(0, 59)
                )
                val todayEnd = LocalDateTime.of(
                    if (wrapsMidnight) todayDate.plusDays(1) else todayDate,
                    endTime
                )
                if (todayEnd.isAfter(nowDt)) todayDate.toString() else todayDate.plusDays(1).toString()
            } else {
                null
            }

            var persistedId: Long = -1L
            val dbResult = StrictLockMutationCoordinator.serialized {
                val db = databaseProvider()
                val scheduleDao = db.scheduleDao()
                if (scheduleId <= 0L) {
                    val candidate = ScheduleEntity(
                        id = 0L,
                        title = safeTitle,
                        emoji = safeEmoji,
                        type = type,
                        daysOfWeekBitmask = daysBitmask,
                        oneTimeDateKey = if (type == ScheduleType.ONE_TIME) {
                            oneTimeDateKey?.takeIf { it.isNotBlank() } ?: defaultOneTimeKey
                        } else {
                            null
                        },
                        startMinuteOfDay = startMinuteOfDay,
                        endMinuteOfDay = endMinuteOfDay,
                        tagId = 1L,
                        isStrict = isStrict,
                        ringStartAlarm = ringStartAlarm,
                        isEnabled = true,
                        status = ScheduleStatus.SCHEDULED,
                        snoozedUntilMs = null,
                        blockedPackagesJson = blockedJson
                    )
                    val resolvedStatus = if (isScheduleWindowActiveNow(candidate, nowDt, zone)) {
                        ScheduleStatus.ACTIVE
                    } else {
                        ScheduleStatus.SCHEDULED
                    }
                    persistedId = scheduleDao.upsert(candidate.copy(status = resolvedStatus))
                    ScheduleMutationResult.Applied
                } else {
                    val existing = scheduleDao.getById(scheduleId)
                        ?: return@serialized ScheduleMutationResult.NotFound
                    if (isScheduleLockedStrictNow(existing, nowMs)) {
                        return@serialized ScheduleMutationResult.NotEligible
                    }
                    // Merge ONLY editable definition fields; preserve current lifecycle state.
                    val merged = existing.copy(
                        title = safeTitle,
                        emoji = safeEmoji,
                        type = type,
                        daysOfWeekBitmask = daysBitmask,
                        oneTimeDateKey = if (type == ScheduleType.ONE_TIME) {
                            oneTimeDateKey?.takeIf { it.isNotBlank() }
                                ?: existing.oneTimeDateKey
                                ?: defaultOneTimeKey
                        } else {
                            null
                        },
                        startMinuteOfDay = startMinuteOfDay,
                        endMinuteOfDay = endMinuteOfDay,
                        isStrict = isStrict,
                        ringStartAlarm = ringStartAlarm,
                        blockedPackagesJson = blockedJson
                    )
                    scheduleDao.update(merged)
                    persistedId = existing.id
                    ScheduleMutationResult.Applied
                }
            }

            if (dbResult != ScheduleMutationResult.Applied || persistedId <= 0L) {
                return@async dbResult
            }

            val policyFailed = runCatching {
                policyStore.upsertPolicy(
                    ScheduleExtraPolicy(
                        scheduleId = persistedId,
                        alarmToneLabel = alarmToneLabel,
                        breakMinutes = breakMinutes,
                        breakCount = breakCount,
                        blockNotifications = blockNotifications,
                        blockHomeScreen = safeBlockHome
                    ).normalized()
                )
            }.isFailure

            runCatching { alarmScheduler.reconcileAll() }
            if (policyFailed) ScheduleMutationResult.RepairPending else ScheduleMutationResult.Applied
        }.await()
    }

    suspend fun repairOrphanSchedulePolicies(): Int = repoScope.async {
        val existingIds = databaseProvider().scheduleDao().getAll().map { it.id }.toSet()
        val policies = policyStore.getAllPolicies()
        var removed = 0
        for (id in policies.keys) {
            if (id !in existingIds) {
                if (runCatching { policyStore.removePolicy(id) }.isSuccess) {
                    removed++
                }
            }
        }
        removed
    }.await()

    private suspend fun terminateScheduleLockLocked(
        scheduleId: Long,
        reason: LockTerminalReason,
        terminalWallMs: Long,
        deleteRoomRow: Boolean = true
    ): Boolean {
        val lockId = scheduleLockId(scheduleId)
        val owner = LockOwnerKey(lockId = lockId, sourceType = "SCHEDULE", sourceId = scheduleId.toString())
        val roomLock = databaseProvider().strictLockStateDao().getById(lockId)
            ?.takeIf { it.sourceType == "SCHEDULE" && it.sourceId == owner.sourceId }
        val deLock = lockRepositoryProvider().findActiveLockForOwnerLocked(owner)
        if (roomLock == null && deLock == null) return true

        val expectedStartWallMs = roomLock?.startWallMs ?: deLock!!.startWallMs
        val instanceId = deLock?.instanceKey()?.instanceId
            ?: legacyLockInstanceId(lockId, owner.sourceType, owner.sourceId, expectedStartWallMs)
        return lockRepositoryProvider().terminateLockOwnerLocked(
            owner = owner,
            instanceId = instanceId,
            expectedStartWallMs = expectedStartWallMs,
            reason = reason,
            terminalWallMs = terminalWallMs,
            deleteRoomRow = deleteRoomRow && roomLock != null
        )
    }

    internal fun closeForTest() {
        runCatching { repoScope.cancel() }
    }

    companion object {
        private fun scheduleLockId(scheduleId: Long): String = "schedule_$scheduleId"

        @Volatile
        private var INSTANCE: ScheduleMutationRepository? = null

        fun getInstance(context: Context): ScheduleMutationRepository {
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
                    ScheduleMutationRepository(
                        appContext = appCtx,
                        databaseProvider = { GemVaultDatabase.getInstance(appCtx) },
                        lockRepositoryProvider = { StrictLockRecoveryRepository.getInstance(appCtx) },
                        policyStore = DataStoreSchedulePolicyStore(UserPreferencesRepository.create(appCtx)),
                        alarmScheduler = RealScheduleAlarmScheduler(appCtx)
                    ).also { INSTANCE = it }
                }
            }
        }

        internal fun createForTest(
            context: Context,
            database: GemVaultDatabase,
            lockRepository: StrictLockRecoveryRepository,
            policyStore: SchedulePolicyStore,
            alarmScheduler: ScheduleAlarmScheduler,
            clock: () -> Long,
            zoneProvider: () -> ZoneId = { ZoneId.of("UTC") }
        ): ScheduleMutationRepository = ScheduleMutationRepository(
            appContext = context.applicationContext,
            databaseProvider = { database },
            lockRepositoryProvider = { lockRepository },
            policyStore = policyStore,
            alarmScheduler = alarmScheduler,
            clock = clock,
            zoneProvider = zoneProvider
        )

        internal fun resetForTest() {
            synchronized(this) {
                runCatching { INSTANCE?.repoScope?.cancel() }
                INSTANCE = null
            }
        }
    }
}
