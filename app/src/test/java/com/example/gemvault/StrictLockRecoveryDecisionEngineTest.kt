package com.example.gemvault

import com.example.gemvault.data.local.DirectBootLockDocument
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.LockInstanceKey
import com.example.gemvault.data.local.LockOwnerKey
import com.example.gemvault.data.local.LockTerminalReason
import com.example.gemvault.data.local.LockTerminalRecord
import com.example.gemvault.data.local.RecoveryInputs
import com.example.gemvault.data.local.StrictLockRecoveryDecisionEngine
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests (no Robolectric / Android dependencies) covering all 12 rows of the
 * Section 5.5 recovery decision table.
 */
class StrictLockRecoveryDecisionEngineTest {

    private fun focusSnapshot(
        sourceId: String = "10",
        startWallMs: Long = 100_000L,
        startElapsedMs: Long = 10_000L,
        lastKnownElapsedMs: Long = 20_000L,
        lastKnownWallMs: Long = 110_000L,
        durationMs: Long = 60_000L,
        bootCount: Int = 1,
        instanceId: String = "focus-10-100000-a"
    ) = DirectBootLockSnapshot(
        lockId = "active_focus_session",
        sourceType = "FOCUS_SESSION",
        sourceId = sourceId,
        startWallMs = startWallMs,
        startElapsedRealtimeMs = startElapsedMs,
        lastKnownElapsedRealtimeMs = lastKnownElapsedMs,
        lastKnownWallMs = lastKnownWallMs,
        durationMs = durationMs,
        bootCountAtStart = bootCount,
        uninstallProtected = true,
        instanceId = instanceId
    )

    private fun focusEntity(
        sourceId: String = "10",
        startWallMs: Long = 100_000L,
        startElapsedMs: Long = 10_000L,
        durationMs: Long = 60_000L,
        bootCount: Int = 1
    ) = StrictLockStateEntity(
        lockId = "active_focus_session",
        sourceType = "FOCUS_SESSION",
        sourceId = sourceId,
        startWallMs = startWallMs,
        startElapsedRealtimeMs = startElapsedMs,
        durationMs = durationMs,
        bootCountAtStart = bootCount,
        uninstallProtected = true
    )

    @Test
    fun row01_matchingTerminalBeatsStaleActiveDeInstance() {
        val snap = focusSnapshot()
        val key = LockInstanceKey(LockOwnerKey(snap.lockId, snap.sourceType, snap.sourceId), snap.instanceId)
        val term = LockTerminalRecord(key, LockTerminalReason.COMPLETED, 150_000L, 2L)

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(2L, listOf(snap), listOf(term))),
                roomLocks = emptyList(),
                ceUnlocked = true,
                ceReadSucceeded = true,
                nowWallMs = 155_000L,
                nowElapsedRealtimeMs = 25_000L,
                currentBootCount = 1
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertTrue(plan.deTerminalsToRecord.any { it.instance == key })
    }

    @Test
    fun row02_matchingTerminalSchedulesConditionalDeleteForStaleRoomRow() {
        val entity = focusEntity()
        val key = LockInstanceKey(LockOwnerKey(entity.lockId, entity.sourceType, entity.sourceId), "focus-10-100000-a")
        val term = LockTerminalRecord(key, LockTerminalReason.CANCELLED, 150_000L, 2L)

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(2L, emptyList(), listOf(term))),
                roomLocks = listOf(entity),
                ceUnlocked = true,
                ceReadSucceeded = true,
                nowWallMs = 155_000L,
                nowElapsedRealtimeMs = 25_000L,
                currentBootCount = 1
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertEquals(listOf(entity), plan.roomLocksToDeleteByOwner)
    }

    @Test
    fun row03_finishingFocusCheckpoint_neverPublishedAsActive() {
        val snap = focusSnapshot(instanceId = "focus-10-100000-finishing")
        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(1L, listOf(snap), emptyList())),
                roomLocks = listOf(focusEntity()),
                ceUnlocked = true,
                ceReadSucceeded = true,
                focusFinishingInstanceIds = setOf("focus-10-100000-finishing"),
                nowWallMs = 120_000L,
                nowElapsedRealtimeMs = 25_000L,
                currentBootCount = 1
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
    }

    @Test
    fun row04_terminalRoomFocusSession_cleansStaleLockAndRecordsTerminal() {
        val snap = focusSnapshot()
        val entity = focusEntity()
        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(1L, listOf(snap), emptyList())),
                roomLocks = listOf(entity),
                ceUnlocked = true,
                ceReadSucceeded = true,
                terminalFocusSessionIds = mapOf(10L to LockTerminalReason.COMPLETED),
                nowWallMs = 120_000L,
                nowElapsedRealtimeMs = 25_000L,
                currentBootCount = 1
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertEquals(listOf(entity), plan.roomLocksToDeleteByOwner)
        assertEquals(LockTerminalReason.COMPLETED, plan.deTerminalsToRecord.single().reason)
    }

    @Test
    fun row05_newerDeExpiration_recordsExpiredTerminalAndDeletesRoomRow() {
        val snap = focusSnapshot(
            startWallMs = 1_000_000L,
            startElapsedMs = 100_000L,
            lastKnownElapsedMs = 100_000L + 7 * 3_600_000L,
            lastKnownWallMs = 1_000_000L + 7 * 3_600_000L,
            durationMs = 8 * 3_600_000L,
            bootCount = 7
        )
        val entity = focusEntity(
            startWallMs = 1_000_000L,
            startElapsedMs = 100_000L,
            durationMs = 8 * 3_600_000L,
            bootCount = 7
        )

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(1L, listOf(snap), emptyList())),
                roomLocks = listOf(entity),
                ceUnlocked = true,
                ceReadSucceeded = true,
                nowWallMs = 1_000_000L + 9 * 3_600_000L,
                nowElapsedRealtimeMs = 5_000L,
                currentBootCount = 8
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertEquals(listOf(entity), plan.roomLocksToDeleteObserved)
        assertEquals(LockTerminalReason.EXPIRED, plan.deTerminalsToRecord.single().reason)
    }

    @Test
    fun row06_olderRoomPositiveFallback_cannotResurrectAfterNewerDeExpiration() {
        // DE checkpoint at 7h proves 8h lock expired after 9h; Room row lacks checkpoint so naive math would give 2h.
        val snap = focusSnapshot(
            startWallMs = 1_000_000L,
            startElapsedMs = 100_000L,
            lastKnownElapsedMs = 100_000L + 7 * 3_600_000L,
            lastKnownWallMs = 1_000_000L + 7 * 3_600_000L,
            durationMs = 8 * 3_600_000L,
            bootCount = 7
        )
        val staleRoomRow = focusEntity(
            startWallMs = 1_000_000L,
            startElapsedMs = 100_000L,
            durationMs = 8 * 3_600_000L,
            bootCount = 7
        )

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(1L, listOf(snap), emptyList())),
                roomLocks = listOf(staleRoomRow),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = mapOf(10L to 1_000_000L),
                nowWallMs = 1_000_000L + 9 * 3_600_000L,
                nowElapsedRealtimeMs = 5_000L,
                currentBootCount = 8
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertTrue(plan.deLocksToUpsert.isEmpty())
        assertEquals(LockTerminalReason.EXPIRED, plan.deTerminalsToRecord.single().reason)
    }

    @Test
    fun row07_oldTerminalA_doesNotTerminateDistinctNewInstanceB() {
        val oldKey = LockInstanceKey(LockOwnerKey("active_focus_session", "FOCUS_SESSION", "10"), "focus-10-100000-old")
        val termA = LockTerminalRecord(oldKey, LockTerminalReason.COMPLETED, 160_000L, 1L)
        val newSnapB = focusSnapshot(
            sourceId = "10",
            startWallMs = 200_000L,
            startElapsedMs = 30_000L,
            lastKnownElapsedMs = 35_000L,
            lastKnownWallMs = 205_000L,
            instanceId = "focus-10-200000-new"
        )

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(2L, listOf(newSnapB), listOf(termA))),
                roomLocks = emptyList(),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = mapOf(10L to 200_000L),
                nowWallMs = 210_000L,
                nowElapsedRealtimeMs = 40_000L,
                currentBootCount = 1
            )
        )

        assertEquals(1, plan.effectiveLocks.size)
        assertEquals(200_000L, plan.effectiveLocks.single().startWallMs)
        assertTrue(plan.deTerminalsToRecord.isEmpty())
    }

    @Test
    fun row08_roomOnlyWithoutValidatedOwner_isUnresolvedAndDoesNotManufactureRestriction_andDeletedScheduleCleaned() {
        val unownedFocus = focusEntity(sourceId = "99", startWallMs = 500_000L)
        val deletedSchedule = StrictLockStateEntity(
            lockId = "schedule_7",
            sourceType = "SCHEDULE",
            sourceId = "7",
            startWallMs = 500_000L,
            startElapsedRealtimeMs = 10_000L,
            durationMs = 300_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Missing,
                roomLocks = listOf(unownedFocus, deletedSchedule),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = emptyMap(),
                existingScheduleIds = emptySet(),
                activeScheduleOwners = emptySet(),
                nowWallMs = 510_000L,
                nowElapsedRealtimeMs = 20_000L,
                currentBootCount = 1
            )
        )

        assertTrue(plan.effectiveLocks.isEmpty())
        assertTrue("active_focus_session" in plan.unresolvedLockIds)
        assertEquals(listOf(deletedSchedule), plan.roomLocksToDeleteByOwner)
        assertEquals(LockTerminalReason.OWNER_REMOVED, plan.deTerminalsToRecord.single().reason)
    }

    @Test
    fun row09_roomOnlyWithValidatedOwner_recoversNormally() {
        val entity = focusEntity(sourceId = "10", startWallMs = 100_000L, startElapsedMs = 50_000L, durationMs = 30 * 60_000L, bootCount = 7)

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Missing,
                roomLocks = listOf(entity),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = mapOf(10L to 100_000L),
                nowWallMs = 220_000L,
                nowElapsedRealtimeMs = 5_000L,
                currentBootCount = 8
            )
        )

        assertEquals(1, plan.effectiveLocks.size)
        assertEquals(1, plan.deLocksToUpsert.size)
        assertEquals(1, plan.roomClocksToRepair.size)
        assertEquals(120_000L, plan.roomClocksToRepair.single().newAccumulatedMs)
    }

    @Test
    fun row10_ceLocked_doesNotInferScheduleDeletion_evaluatesDeOnly() {
        val schedSnap = DirectBootLockSnapshot(
            lockId = "schedule_5",
            sourceType = "SCHEDULE",
            sourceId = "5",
            startWallMs = 100_000L,
            startElapsedRealtimeMs = 10_000L,
            lastKnownElapsedRealtimeMs = 15_000L,
            lastKnownWallMs = 105_000L,
            durationMs = 600_000L,
            bootCountAtStart = 1,
            uninstallProtected = true,
            instanceId = "sched-5-100000"
        )

        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Valid(DirectBootLockDocument(1L, listOf(schedSnap), emptyList())),
                roomLocks = emptyList(),
                ceUnlocked = false,
                ceReadSucceeded = false,
                existingScheduleIds = emptySet(),
                nowWallMs = 120_000L,
                nowElapsedRealtimeMs = 30_000L,
                currentBootCount = 1
            )
        )

        assertEquals(1, plan.effectiveLocks.size)
        assertTrue(plan.deTerminalsToRecord.isEmpty())
    }

    @Test
    fun row11_corruptDePersistence_degradesSafelyWithoutInventedRestrictions() {
        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.Corrupt("bad json"),
                roomLocks = listOf(focusEntity()),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = mapOf(10L to 100_000L),
                nowWallMs = 120_000L,
                nowElapsedRealtimeMs = 20_000L,
                currentBootCount = 1
            )
        )

        assertNotNull(plan.degradedReason)
        assertTrue(plan.effectiveLocks.isEmpty())
        assertTrue(plan.deLocksToUpsert.isEmpty())
    }

    @Test
    fun row12_unsupportedVersionDePersistence_degradesSafelyAndDoesNotOverwrite() {
        val plan = StrictLockRecoveryDecisionEngine.decide(
            RecoveryInputs(
                deRead = DirectBootReadResult.UnsupportedVersion(99),
                roomLocks = listOf(focusEntity()),
                ceUnlocked = true,
                ceReadSucceeded = true,
                activeFocusOwners = mapOf(10L to 100_000L),
                nowWallMs = 120_000L,
                nowElapsedRealtimeMs = 20_000L,
                currentBootCount = 1
            )
        )

        assertNotNull(plan.degradedReason)
        assertNull(plan.effectiveLocks.firstOrNull())
        assertTrue(plan.deLocksToUpsert.isEmpty())
        assertTrue(plan.deTerminalsToRecord.isEmpty())
        assertTrue(plan.retirableTerminals.isEmpty())
    }
}
