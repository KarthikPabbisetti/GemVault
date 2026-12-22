package com.example.gemvault.data.local

import com.example.gemvault.data.local.entity.StrictLockStateEntity
import java.io.IOException

data class LockOwnerKey(
    val lockId: String,
    val sourceType: String,
    val sourceId: String
)

data class LockInstanceKey(
    val owner: LockOwnerKey,
    val instanceId: String
)

enum class LockTerminalReason {
    COMPLETED,
    CANCELLED,
    EXPIRED,
    OWNER_REMOVED,
    POLICY_REMOVED
}

data class LockTerminalRecord(
    val instance: LockInstanceKey,
    val reason: LockTerminalReason,
    val terminalWallMs: Long,
    val terminalRevision: Long
)

data class DirectBootLockDocument(
    val revision: Long,
    val active: List<DirectBootLockSnapshot>,
    val terminals: List<LockTerminalRecord>
)

sealed interface DirectBootReadResult {
    data object Missing : DirectBootReadResult
    data class Valid(val document: DirectBootLockDocument) : DirectBootReadResult
    data class Corrupt(val reason: String) : DirectBootReadResult
    data class UnsupportedVersion(val version: Int) : DirectBootReadResult
}

internal class LockPersistenceException(message: String) : IOException(message)

internal fun legacyLockInstanceId(
    lockId: String,
    sourceType: String,
    sourceId: String,
    startWallMs: Long
): String = "legacy-$lockId-$sourceType-$sourceId-$startWallMs"

internal fun DirectBootLockSnapshot.resolvedInstanceId(): String =
    instanceId.ifBlank { legacyLockInstanceId(lockId, sourceType, sourceId, startWallMs) }

internal fun DirectBootLockSnapshot.ownerKey(): LockOwnerKey =
    LockOwnerKey(lockId = lockId, sourceType = sourceType, sourceId = sourceId)

internal fun DirectBootLockSnapshot.instanceKey(): LockInstanceKey =
    LockInstanceKey(owner = ownerKey(), instanceId = resolvedInstanceId())

internal fun StrictLockStateEntity.ownerKey(): LockOwnerKey =
    LockOwnerKey(lockId = lockId, sourceType = sourceType, sourceId = sourceId)

internal fun terminalMatchesRoomRow(
    terminal: LockTerminalRecord,
    row: StrictLockStateEntity
): Boolean {
    if (terminal.instance.owner != row.ownerKey()) return false
    val tid = terminal.instance.instanceId
    return tid == legacyLockInstanceId(row.lockId, row.sourceType, row.sourceId, row.startWallMs) ||
        tid == "focus-${row.sourceId}-${row.startWallMs}" ||
        tid.startsWith("focus-${row.sourceId}-${row.startWallMs}-") ||
        tid == "schedule-${row.sourceId}-${row.startWallMs}" ||
        tid.startsWith("schedule-${row.sourceId}-${row.startWallMs}-")
}
