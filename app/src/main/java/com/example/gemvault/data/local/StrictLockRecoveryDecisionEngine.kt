package com.example.gemvault.data.local

import com.example.gemvault.data.local.entity.StrictLockStateEntity

data class ClockRepairAction(
    val expected: StrictLockStateEntity,
    val newStartElapsedMs: Long,
    val newBootCount: Int,
    val newAccumulatedMs: Long
)

data class TerminalWriteAction(
    val instance: LockInstanceKey,
    val reason: LockTerminalReason,
    val terminalWallMs: Long
)

data class RecoveryInputs(
    val deRead: DirectBootReadResult,
    val roomLocks: List<StrictLockStateEntity>,
    val ceUnlocked: Boolean,
    val ceReadSucceeded: Boolean,
    val focusRunningInstanceIds: Set<String> = emptySet(),
    val focusFinishingInstanceIds: Set<String> = emptySet(),
    val terminalFocusSessionIds: Map<Long, LockTerminalReason> = emptyMap(),
    val activeFocusOwners: Map<Long, Long> = emptyMap(),
    val existingScheduleIds: Set<Long> = emptySet(),
    val activeScheduleOwners: Set<Long> = emptySet(),
    val nowWallMs: Long,
    val nowElapsedRealtimeMs: Long,
    val currentBootCount: Int
)

data class RecoveryPlan(
    val effectiveLocks: List<StrictLockStateEntity> = emptyList(),
    val roomLocksToDeleteObserved: List<StrictLockStateEntity> = emptyList(),
    val roomLocksToDeleteByOwner: List<StrictLockStateEntity> = emptyList(),
    val roomClocksToRepair: List<ClockRepairAction> = emptyList(),
    val deTerminalsToRecord: List<TerminalWriteAction> = emptyList(),
    val deLocksToUpsert: List<DirectBootLockSnapshot> = emptyList(),
    val retirableTerminals: List<LockInstanceKey> = emptyList(),
    val unresolvedLockIds: Set<String> = emptySet(),
    val degradedReason: String? = null
)

/**
 * Pure, Android-independent deterministic recovery decision engine enforcing Section 5.5 rules:
 * terminal evidence always beats stale active entries, newer DE timing beats older Room fallbacks,
 * CE-locked runs never infer owner deletion, and corrupt/unsupported DE documents degrade safely
 * without fabricating restrictions.
 */
object StrictLockRecoveryDecisionEngine {

    fun decide(inputs: RecoveryInputs): RecoveryPlan {
        val doc = when (val read = inputs.deRead) {
            DirectBootReadResult.Missing -> DirectBootLockDocument(0L, emptyList(), emptyList())
            is DirectBootReadResult.Valid -> read.document
            is DirectBootReadResult.Corrupt -> {
                return RecoveryPlan(degradedReason = "Corrupt DE lock document: ${read.reason}")
            }
            is DirectBootReadResult.UnsupportedVersion -> {
                return RecoveryPlan(
                    degradedReason = "Unsupported DE lock metadata version: ${read.version}"
                )
            }
        }

        val safeWallMs = maxOf(inputs.nowWallMs, 1L)
        val terminalByInstance = doc.terminals.associateBy { it.instance }
        val roomById = inputs.roomLocks.associateBy { it.lockId }
        val handledRoomIds = mutableSetOf<String>()

        val effectiveLocks = mutableListOf<StrictLockStateEntity>()
        val roomDeletesObserved = mutableListOf<StrictLockStateEntity>()
        val roomDeletesByOwner = mutableListOf<StrictLockStateEntity>()
        val roomClockRepairs = mutableListOf<ClockRepairAction>()
        val deTerminalsToRecord = mutableListOf<TerminalWriteAction>()
        val deLocksToUpsert = mutableListOf<DirectBootLockSnapshot>()
        val unresolvedLockIds = mutableSetOf<String>()

        val newlyTerminatedInstances = mutableSetOf<LockInstanceKey>()

        // Step 1: Evaluate all active DE records.
        for (deLock in doc.active) {
            val instance = deLock.instanceKey()
            val matchingRoom = roomById[deLock.lockId]
            val sameRoomOwner = matchingRoom != null &&
                matchingRoom.ownerKey() == instance.owner &&
                matchingRoom.startWallMs == deLock.startWallMs

            // Row 1 & 2: Matching terminal record beats stale active DE entry and stale Room row.
            val existingTerminal = terminalByInstance[instance]
            if (existingTerminal != null) {
                deTerminalsToRecord.add(
                    TerminalWriteAction(
                        instance = instance,
                        reason = existingTerminal.reason,
                        terminalWallMs = existingTerminal.terminalWallMs
                    )
                )
                newlyTerminatedInstances.add(instance)
                if (sameRoomOwner) {
                    roomDeletesByOwner.add(matchingRoom!!)
                    handledRoomIds.add(matchingRoom.lockId)
                }
                continue
            }

            // Row 3: Matching CE FINISHING checkpoint must never be published as active running lock.
            if (deLock.sourceType == SOURCE_FOCUS_SESSION &&
                instance.instanceId in inputs.focusFinishingInstanceIds
            ) {
                if (sameRoomOwner) handledRoomIds.add(matchingRoom!!.lockId)
                continue
            }

            // Row 4: Matching Room focus session already terminal.
            if (inputs.ceUnlocked && inputs.ceReadSucceeded && deLock.sourceType == SOURCE_FOCUS_SESSION) {
                val focusId = deLock.sourceId.toLongOrNull()
                val terminalReason = focusId?.let { inputs.terminalFocusSessionIds[it] }
                if (terminalReason != null) {
                    deTerminalsToRecord.add(TerminalWriteAction(instance, terminalReason, safeWallMs))
                    newlyTerminatedInstances.add(instance)
                    if (sameRoomOwner) {
                        roomDeletesByOwner.add(matchingRoom!!)
                        handledRoomIds.add(matchingRoom.lockId)
                    }
                    continue
                }
            }

            // Confirmed deleted schedule owner when CE unlocked & read succeeded.
            if (inputs.ceUnlocked && inputs.ceReadSucceeded && deLock.sourceType == SOURCE_SCHEDULE) {
                val schedId = deLock.sourceId.toLongOrNull()
                if (schedId != null && schedId !in inputs.existingScheduleIds) {
                    deTerminalsToRecord.add(
                        TerminalWriteAction(instance, LockTerminalReason.OWNER_REMOVED, safeWallMs)
                    )
                    newlyTerminatedInstances.add(instance)
                    if (sameRoomOwner) {
                        roomDeletesByOwner.add(matchingRoom!!)
                        handledRoomIds.add(matchingRoom.lockId)
                    }
                    continue
                }
            }

            // Row 5 & 6: Evaluate DE timing via DirectBootLockMath.
            val reconciled = DirectBootLockMath.reconcile(
                lock = deLock,
                currentElapsedMs = inputs.nowElapsedRealtimeMs,
                nowWallMs = inputs.nowWallMs,
                currentBootCount = inputs.currentBootCount
            )
            if (!reconciled.isActive || reconciled.updated == null) {
                deTerminalsToRecord.add(
                    TerminalWriteAction(instance, LockTerminalReason.EXPIRED, safeWallMs)
                )
                newlyTerminatedInstances.add(instance)
                if (sameRoomOwner) {
                    roomDeletesObserved.add(matchingRoom!!)
                    handledRoomIds.add(matchingRoom.lockId)
                }
                continue
            }

            val updatedSnap = reconciled.updated
            effectiveLocks.add(updatedSnap.toEntity())

            // Persist rebased DE clock fields when reboot changed them.
            if (updatedSnap.startElapsedRealtimeMs != deLock.startElapsedRealtimeMs ||
                updatedSnap.bootCountAtStart != deLock.bootCountAtStart ||
                updatedSnap.accumulatedPreRebootMs != deLock.accumulatedPreRebootMs
            ) {
                deLocksToUpsert.add(updatedSnap)
            }

            if (sameRoomOwner) {
                handledRoomIds.add(matchingRoom!!.lockId)
                if (matchingRoom.startElapsedRealtimeMs != updatedSnap.startElapsedRealtimeMs ||
                    matchingRoom.bootCountAtStart != updatedSnap.bootCountAtStart ||
                    matchingRoom.accumulatedPreRebootMs != updatedSnap.accumulatedPreRebootMs
                ) {
                    roomClockRepairs.add(
                        ClockRepairAction(
                            expected = matchingRoom,
                            newStartElapsedMs = updatedSnap.startElapsedRealtimeMs,
                            newBootCount = updatedSnap.bootCountAtStart,
                            newAccumulatedMs = updatedSnap.accumulatedPreRebootMs
                        )
                    )
                }
            }
        }

        // Step 2: Evaluate Room-only records (not matched to a DE active entry).
        if (inputs.ceUnlocked) {
            val allKnownTerminals = doc.terminals + deTerminalsToRecord.map {
                LockTerminalRecord(it.instance, it.reason, it.terminalWallMs, doc.revision + 1L)
            }

            for (roomLock in inputs.roomLocks) {
                if (roomLock.lockId in handledRoomIds) continue

                // Row 2 & 6: Matching terminal record (existing or just recorded from newer DE expiry).
                // Row 7: terminalMatchesRoomRow requires matching owner + startWallMs/instance so
                // old terminal A never terminates distinct new instance B.
                if (allKnownTerminals.any { terminalMatchesRoomRow(it, roomLock) }) {
                    roomDeletesByOwner.add(roomLock)
                    continue
                }

                // Do not manufacture or infer owner decisions if CE read did not succeed.
                if (!inputs.ceReadSucceeded) {
                    unresolvedLockIds.add(roomLock.lockId)
                    continue
                }

                val roomInstance = LockInstanceKey(
                    owner = roomLock.ownerKey(),
                    instanceId = legacyLockInstanceId(
                        roomLock.lockId,
                        roomLock.sourceType,
                        roomLock.sourceId,
                        roomLock.startWallMs
                    )
                )

                when (roomLock.sourceType) {
                    SOURCE_FOCUS_SESSION -> {
                        val focusId = roomLock.sourceId.toLongOrNull()
                        val terminalReason = focusId?.let { inputs.terminalFocusSessionIds[it] }
                        if (terminalReason != null) {
                            // Row 4: Room focus row already terminal.
                            roomDeletesByOwner.add(roomLock)
                            deTerminalsToRecord.add(
                                TerminalWriteAction(roomInstance, terminalReason, safeWallMs)
                            )
                            newlyTerminatedInstances.add(roomInstance)
                            continue
                        }
                        val ownerMatches = focusId != null &&
                            inputs.activeFocusOwners[focusId] == roomLock.startWallMs
                        if (!ownerMatches) {
                            // Row 8: Unresolved Room-only record without validated owner.
                            unresolvedLockIds.add(roomLock.lockId)
                            continue
                        }
                    }
                    SOURCE_SCHEDULE -> {
                        val schedId = roomLock.sourceId.toLongOrNull()
                        if (schedId == null || schedId !in inputs.existingScheduleIds) {
                            // Confirmed deleted schedule owner after successful CE read.
                            roomDeletesByOwner.add(roomLock)
                            deTerminalsToRecord.add(
                                TerminalWriteAction(roomInstance, LockTerminalReason.OWNER_REMOVED, safeWallMs)
                            )
                            newlyTerminatedInstances.add(roomInstance)
                            continue
                        }
                        if (schedId !in inputs.activeScheduleOwners) {
                            unresolvedLockIds.add(roomLock.lockId)
                            continue
                        }
                    }
                    else -> {
                        unresolvedLockIds.add(roomLock.lockId)
                        continue
                    }
                }

                // Row 9: Valid current owner and no conflicting terminal evidence.
                val candidate = DirectBootLockSnapshot(
                    lockId = roomLock.lockId,
                    sourceType = roomLock.sourceType,
                    sourceId = roomLock.sourceId,
                    startWallMs = roomLock.startWallMs,
                    startElapsedRealtimeMs = roomLock.startElapsedRealtimeMs,
                    lastKnownElapsedRealtimeMs = roomLock.startElapsedRealtimeMs,
                    lastKnownWallMs = roomLock.startWallMs,
                    durationMs = roomLock.durationMs,
                    bootCountAtStart = roomLock.bootCountAtStart,
                    accumulatedPreRebootMs = roomLock.accumulatedPreRebootMs,
                    hideHomeScreen = roomLock.hideHomeScreen,
                    blockSplitScreen = roomLock.blockSplitScreen,
                    blockFloatingWindow = roomLock.blockFloatingWindow,
                    uninstallProtected = roomLock.uninstallProtected,
                    instanceId = roomInstance.instanceId
                )
                val reconciled = DirectBootLockMath.reconcile(
                    lock = candidate,
                    currentElapsedMs = inputs.nowElapsedRealtimeMs,
                    nowWallMs = inputs.nowWallMs,
                    currentBootCount = inputs.currentBootCount
                )
                if (!reconciled.isActive || reconciled.updated == null) {
                    roomDeletesObserved.add(roomLock)
                    deTerminalsToRecord.add(
                        TerminalWriteAction(roomInstance, LockTerminalReason.EXPIRED, safeWallMs)
                    )
                    newlyTerminatedInstances.add(roomInstance)
                } else {
                    val updatedSnap = reconciled.updated
                    effectiveLocks.add(updatedSnap.toEntity())
                    deLocksToUpsert.add(updatedSnap)
                    if (roomLock.startElapsedRealtimeMs != updatedSnap.startElapsedRealtimeMs ||
                        roomLock.bootCountAtStart != updatedSnap.bootCountAtStart ||
                        roomLock.accumulatedPreRebootMs != updatedSnap.accumulatedPreRebootMs
                    ) {
                        roomClockRepairs.add(
                            ClockRepairAction(
                                expected = roomLock,
                                newStartElapsedMs = updatedSnap.startElapsedRealtimeMs,
                                newBootCount = updatedSnap.bootCountAtStart,
                                newAccumulatedMs = updatedSnap.accumulatedPreRebootMs
                            )
                        )
                    }
                }
            }
        }

        // Step 3: Compute retirable terminals (ONLY when CE unlocked & read succeeded and all sources clear).
        val retirableTerminals = if (inputs.ceUnlocked && inputs.ceReadSucceeded) {
            doc.terminals.mapNotNull { terminal ->
                val inst = terminal.instance
                if (inst in newlyTerminatedInstances) return@mapNotNull null
                if (doc.active.any { it.instanceKey() == inst }) return@mapNotNull null
                if (inputs.roomLocks.any { terminalMatchesRoomRow(terminal, it) }) return@mapNotNull null
                if (inst.instanceId in inputs.focusFinishingInstanceIds ||
                    inst.instanceId in inputs.focusRunningInstanceIds
                ) {
                    return@mapNotNull null
                }
                val ownerConfirmedGone = when (inst.owner.sourceType) {
                    SOURCE_FOCUS_SESSION -> {
                        val id = inst.owner.sourceId.toLongOrNull()
                        id != null && id !in inputs.activeFocusOwners
                    }
                    SOURCE_SCHEDULE -> {
                        val id = inst.owner.sourceId.toLongOrNull()
                        id != null && id !in inputs.activeScheduleOwners
                    }
                    else -> false
                }
                if (ownerConfirmedGone) inst else null
            }
        } else {
            emptyList()
        }

        return RecoveryPlan(
            effectiveLocks = effectiveLocks,
            roomLocksToDeleteObserved = roomDeletesObserved,
            roomLocksToDeleteByOwner = roomDeletesByOwner,
            roomClocksToRepair = roomClockRepairs,
            deTerminalsToRecord = deTerminalsToRecord,
            deLocksToUpsert = deLocksToUpsert,
            retirableTerminals = retirableTerminals,
            unresolvedLockIds = unresolvedLockIds,
            degradedReason = null
        )
    }

    private fun DirectBootLockSnapshot.toEntity(): StrictLockStateEntity = StrictLockStateEntity(
        lockId = lockId,
        sourceType = sourceType,
        sourceId = sourceId,
        startWallMs = startWallMs,
        startElapsedRealtimeMs = startElapsedRealtimeMs,
        durationMs = durationMs,
        bootCountAtStart = bootCountAtStart,
        accumulatedPreRebootMs = accumulatedPreRebootMs,
        hideHomeScreen = hideHomeScreen,
        blockSplitScreen = blockSplitScreen,
        blockFloatingWindow = blockFloatingWindow,
        uninstallProtected = uninstallProtected
    )

    const val SOURCE_FOCUS_SESSION = "FOCUS_SESSION"
    const val SOURCE_SCHEDULE = "SCHEDULE"
}
