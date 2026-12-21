package com.example.gemvault.data.local

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import org.json.JSONArray
import org.json.JSONObject

data class DirectBootLockSnapshot(
    val lockId: String,
    val sourceType: String,
    val sourceId: String,
    val startWallMs: Long,
    val startElapsedRealtimeMs: Long,
    val lastKnownElapsedRealtimeMs: Long,
    val lastKnownWallMs: Long,
    val durationMs: Long,
    val bootCountAtStart: Int,
    val accumulatedPreRebootMs: Long = 0L,
    val hideHomeScreen: Boolean = false,
    val blockSplitScreen: Boolean = false,
    val blockFloatingWindow: Boolean = false,
    val uninstallProtected: Boolean = false
)

data class ReconciledDirectBootLock(
    val updated: DirectBootLockSnapshot?,
    val remainingMs: Long,
    val isActive: Boolean
)

/**
 * Pure monotonic + clamped wall-clock reconciliation math for strict locks across reboots,
 * avoiding both reboot-bypass exploits and 162-hour wall/elapsed jump false lockouts.
 */
object DirectBootLockMath {

    /**
     * Maximum offline downtime credit given across a cold reboot if wall clock moved forward
     * legitimately (6 hours). Guards against RTC/NTP jumps causing absurd negative or 162h deltas.
     */
    const val MAX_REBOOT_WALL_CREDIT_MS = 6 * 3_600_000L

    fun reconcile(
        lock: DirectBootLockSnapshot,
        currentElapsedMs: Long,
        nowWallMs: Long,
        currentBootCount: Int
    ): ReconciledDirectBootLock {
        if (lock.durationMs <= 0L) {
            return ReconciledDirectBootLock(updated = null, remainingMs = 0L, isActive = false)
        }

        val rebootDetected =
            (currentBootCount >= 0 && lock.bootCountAtStart >= 0 && currentBootCount != lock.bootCountAtStart) ||
                (lock.lastKnownElapsedRealtimeMs > 0L && currentElapsedMs < lock.lastKnownElapsedRealtimeMs)

        return if (rebootDetected) {
            val prevElapsedRef = maxOf(lock.lastKnownElapsedRealtimeMs, lock.startElapsedRealtimeMs)
            val elapsedBeforeReboot = (prevElapsedRef - lock.startElapsedRealtimeMs).coerceAtLeast(0L)
            val rawWallDelta = if (lock.lastKnownWallMs > 0L && nowWallMs > lock.lastKnownWallMs) {
                nowWallMs - lock.lastKnownWallMs
            } else {
                0L
            }
            val boundedWallCredit = rawWallDelta.coerceIn(0L, MAX_REBOOT_WALL_CREDIT_MS)
            val newAccumulated = (lock.accumulatedPreRebootMs + elapsedBeforeReboot + boundedWallCredit)
                .coerceIn(0L, lock.durationMs)
            val remaining = (lock.durationMs - newAccumulated).coerceIn(0L, lock.durationMs)
            if (remaining <= 0L) {
                ReconciledDirectBootLock(updated = null, remainingMs = 0L, isActive = false)
            } else {
                val safeBootCount = if (currentBootCount >= 0) currentBootCount else lock.bootCountAtStart
                ReconciledDirectBootLock(
                    updated = lock.copy(
                        startElapsedRealtimeMs = currentElapsedMs,
                        lastKnownElapsedRealtimeMs = currentElapsedMs,
                        lastKnownWallMs = nowWallMs,
                        bootCountAtStart = safeBootCount,
                        accumulatedPreRebootMs = newAccumulated
                    ),
                    remainingMs = remaining,
                    isActive = true
                )
            }
        } else {
            val liveBootElapsed = (currentElapsedMs - lock.startElapsedRealtimeMs)
                .coerceIn(0L, lock.durationMs)
            val totalConsumed = (lock.accumulatedPreRebootMs + liveBootElapsed)
                .coerceIn(0L, lock.durationMs)
            val remaining = (lock.durationMs - totalConsumed).coerceIn(0L, lock.durationMs)
            if (remaining <= 0L) {
                ReconciledDirectBootLock(updated = null, remainingMs = 0L, isActive = false)
            } else {
                ReconciledDirectBootLock(
                    updated = lock.copy(
                        lastKnownElapsedRealtimeMs = currentElapsedMs,
                        lastKnownWallMs = nowWallMs
                    ),
                    remainingMs = remaining,
                    isActive = true
                )
            }
        }
    }
}

/**
 * Stores mirrored active [StrictLockStateEntity] records in Device Encrypted Storage
 * (`createDeviceProtectedStorageContext()`) so strict protections remain active during Direct Boot
 * before credential-encrypted storage is unlocked.
 */
object DirectBootLockStore {

    private const val PREFS_NAME = "gemvault_direct_boot_locks"
    private const val KEY_LOCKS_JSON = "strict_locks_json"
    private val storeLock = Any()

    private fun prefs(context: Context): SharedPreferences {
        val deContext = context.applicationContext.createDeviceProtectedStorageContext()
        return deContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun upsertLock(
        context: Context,
        entity: StrictLockStateEntity,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ) = synchronized(storeLock) {
        val snapshot = DirectBootLockSnapshot(
            lockId = entity.lockId,
            sourceType = entity.sourceType,
            sourceId = entity.sourceId,
            startWallMs = entity.startWallMs,
            startElapsedRealtimeMs = entity.startElapsedRealtimeMs,
            lastKnownElapsedRealtimeMs = nowElapsedMs,
            lastKnownWallMs = nowWallMs,
            durationMs = entity.durationMs,
            bootCountAtStart = entity.bootCountAtStart,
            accumulatedPreRebootMs = entity.accumulatedPreRebootMs,
            hideHomeScreen = entity.hideHomeScreen,
            blockSplitScreen = entity.blockSplitScreen,
            blockFloatingWindow = entity.blockFloatingWindow,
            uninstallProtected = entity.uninstallProtected
        )
        val all = loadAllUnlocked(context).associateBy { it.lockId }.toMutableMap()
        all[snapshot.lockId] = snapshot
        saveAll(context, all.values.toList())
    }

    fun removeLock(context: Context, lockId: String) = synchronized(storeLock) {
        val remaining = loadAllUnlocked(context).filterNot { it.lockId == lockId }
        saveAll(context, remaining)
    }

    fun replaceAllFromEntities(
        context: Context,
        entities: List<StrictLockStateEntity>,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ) = synchronized(storeLock) {
        val existingById = loadAllUnlocked(context).associateBy { it.lockId }
        val snapshots = entities.map { entity ->
            val prev = existingById[entity.lockId]
            val sameInstanceSameBoot = prev != null &&
                prev.startWallMs == entity.startWallMs &&
                prev.bootCountAtStart == entity.bootCountAtStart
            val sameInstancePostReboot = prev != null &&
                prev.startWallMs == entity.startWallMs &&
                prev.bootCountAtStart > entity.bootCountAtStart

            when {
                sameInstanceSameBoot -> {
                    val p = prev!!
                    DirectBootLockSnapshot(
                        lockId = entity.lockId,
                        sourceType = entity.sourceType,
                        sourceId = entity.sourceId,
                        startWallMs = entity.startWallMs,
                        startElapsedRealtimeMs = entity.startElapsedRealtimeMs,
                        lastKnownElapsedRealtimeMs = maxOf(p.lastKnownElapsedRealtimeMs, nowElapsedMs),
                        lastKnownWallMs = nowWallMs,
                        durationMs = entity.durationMs,
                        bootCountAtStart = entity.bootCountAtStart,
                        accumulatedPreRebootMs = maxOf(p.accumulatedPreRebootMs, entity.accumulatedPreRebootMs),
                        hideHomeScreen = entity.hideHomeScreen,
                        blockSplitScreen = entity.blockSplitScreen,
                        blockFloatingWindow = entity.blockFloatingWindow,
                        uninstallProtected = entity.uninstallProtected
                    )
                }
                sameInstancePostReboot -> {
                    val p = prev!!
                    DirectBootLockSnapshot(
                        lockId = entity.lockId,
                        sourceType = entity.sourceType,
                        sourceId = entity.sourceId,
                        startWallMs = entity.startWallMs,
                        startElapsedRealtimeMs = p.startElapsedRealtimeMs,
                        lastKnownElapsedRealtimeMs = p.lastKnownElapsedRealtimeMs,
                        lastKnownWallMs = p.lastKnownWallMs,
                        durationMs = entity.durationMs,
                        bootCountAtStart = p.bootCountAtStart,
                        accumulatedPreRebootMs = p.accumulatedPreRebootMs,
                        hideHomeScreen = entity.hideHomeScreen,
                        blockSplitScreen = entity.blockSplitScreen,
                        blockFloatingWindow = entity.blockFloatingWindow,
                        uninstallProtected = entity.uninstallProtected
                    )
                }
                else -> {
                    DirectBootLockSnapshot(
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
                        uninstallProtected = entity.uninstallProtected
                    )
                }
            }
        }
        saveAll(context, snapshots)
    }

    fun evaluateActiveLocks(
        context: Context,
        currentElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis(),
        currentBootCount: Int = DetoxTimerManager.getCurrentBootCount(context)
    ): List<DirectBootLockSnapshot> = synchronized(storeLock) {
        val existing = loadAllUnlocked(context)
        if (existing.isEmpty()) return@synchronized emptyList()
        existing.mapNotNull { lock ->
            val res = DirectBootLockMath.reconcile(lock, currentElapsedMs, nowWallMs, currentBootCount)
            if (res.isActive) res.updated else null
        }
    }

    fun reconcileAll(
        context: Context,
        currentElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis(),
        currentBootCount: Int = DetoxTimerManager.getCurrentBootCount(context)
    ): List<DirectBootLockSnapshot> = synchronized(storeLock) {
        val existing = loadAllUnlocked(context)
        if (existing.isEmpty()) return@synchronized emptyList()
        val active = existing.mapNotNull { lock ->
            val res = DirectBootLockMath.reconcile(lock, currentElapsedMs, nowWallMs, currentBootCount)
            if (res.isActive) res.updated else null
        }
        saveAll(context, active)
        active
    }

    fun hasActiveStrictLock(context: Context): Boolean = evaluateActiveLocks(context).isNotEmpty()

    fun isHideHomeScreenActiveInDirectBoot(context: Context): Boolean =
        evaluateActiveLocks(context).any { it.hideHomeScreen }

    fun isUninstallProtectedInDirectBoot(context: Context): Boolean =
        evaluateActiveLocks(context).any { it.uninstallProtected }

    fun loadAll(context: Context): List<DirectBootLockSnapshot> = synchronized(storeLock) {
        loadAllUnlocked(context)
    }

    private fun loadAllUnlocked(context: Context): List<DirectBootLockSnapshot> {
        val json = prefs(context).getString(KEY_LOCKS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                DirectBootLockSnapshot(
                    lockId = obj.optString("lockId"),
                    sourceType = obj.optString("sourceType"),
                    sourceId = obj.optString("sourceId"),
                    startWallMs = obj.optLong("startWallMs"),
                    startElapsedRealtimeMs = obj.optLong("startElapsedRealtimeMs"),
                    lastKnownElapsedRealtimeMs = obj.optLong("lastKnownElapsedRealtimeMs"),
                    lastKnownWallMs = obj.optLong("lastKnownWallMs"),
                    durationMs = obj.optLong("durationMs"),
                    bootCountAtStart = obj.optInt("bootCountAtStart", -1),
                    accumulatedPreRebootMs = obj.optLong("accumulatedPreRebootMs"),
                    hideHomeScreen = obj.optBoolean("hideHomeScreen", false),
                    blockSplitScreen = obj.optBoolean("blockSplitScreen", false),
                    blockFloatingWindow = obj.optBoolean("blockFloatingWindow", false),
                    uninstallProtected = obj.optBoolean("uninstallProtected", false)
                )
            }.filter { it.lockId.isNotBlank() }
        }.getOrElse { emptyList() }
    }

    @SuppressLint("ApplySharedPref")
    private fun saveAll(context: Context, locks: List<DirectBootLockSnapshot>) {
        val arr = JSONArray()
        locks.forEach { lock ->
            arr.put(
                JSONObject().apply {
                    put("lockId", lock.lockId)
                    put("sourceType", lock.sourceType)
                    put("sourceId", lock.sourceId)
                    put("startWallMs", lock.startWallMs)
                    put("startElapsedRealtimeMs", lock.startElapsedRealtimeMs)
                    put("lastKnownElapsedRealtimeMs", lock.lastKnownElapsedRealtimeMs)
                    put("lastKnownWallMs", lock.lastKnownWallMs)
                    put("durationMs", lock.durationMs)
                    put("bootCountAtStart", lock.bootCountAtStart)
                    put("accumulatedPreRebootMs", lock.accumulatedPreRebootMs)
                    put("hideHomeScreen", lock.hideHomeScreen)
                    put("blockSplitScreen", lock.blockSplitScreen)
                    put("blockFloatingWindow", lock.blockFloatingWindow)
                    put("uninstallProtected", lock.uninstallProtected)
                }
            )
        }
        prefs(context).edit().putString(KEY_LOCKS_JSON, arr.toString()).commit()
    }
}
