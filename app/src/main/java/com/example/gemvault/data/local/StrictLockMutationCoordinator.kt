package com.example.gemvault.data.local

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide serialization boundary for all Room + Device Encrypted strict-lock mutations
 * and recovery sweeps.
 *
 * Strict lock hierarchy (NEVER invert or nest):
 *   `FocusEngineCoordinator.mutex` -> `StrictLockMutationCoordinator` -> Room transaction
 *
 * Concurrency rules:
 * - Never acquire `FocusEngineCoordinator.mutex` from inside [serialized].
 * - Never nest a public [serialized] call inside another [serialized] call; delegate to private
 *   or internal `*Locked(...)` helpers instead.
 * - Never hold a Java `synchronized` monitor across coroutine suspension.
 */
internal object StrictLockMutationCoordinator {

    private val mutex = Mutex()

    suspend fun <T> serialized(operation: suspend () -> T): T =
        mutex.withLock { operation() }

    internal fun isLockedForDebug(): Boolean = mutex.isLocked
}
