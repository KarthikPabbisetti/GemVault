package com.example.gemvault.data.local

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import org.json.JSONArray
import org.json.JSONException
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
    val uninstallProtected: Boolean = false,
    val instanceId: String = ""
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
 * Stores mirrored active [StrictLockStateEntity] records and minimal durable terminal tombstones
 * in Device Encrypted Storage (`createDeviceProtectedStorageContext()`) so strict protections
 * remain active during Direct Boot without allowing terminated/expired locks to resurrect.
 */
object DirectBootLockStore {

    const val PREFS_NAME = "gemvault_direct_boot_locks"
    const val KEY_LOCKS_JSON = "strict_locks_json"
    const val KEY_TERMINALS_JSON = "strict_lock_terminals_v1"
    const val KEY_METADATA_VERSION = "strict_lock_metadata_version"
    const val KEY_DOCUMENT_REVISION = "strict_lock_document_revision"
    const val METADATA_VERSION = 1

    private val storeLock = Any()

    internal fun prefs(context: Context): SharedPreferences {
        val deContext = context.applicationContext.createDeviceProtectedStorageContext()
        return deContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun readDocument(context: Context): DirectBootReadResult = synchronized(storeLock) {
        readDocumentUnlocked(prefs(context))
    }

    internal fun readDocument(prefs: SharedPreferences): DirectBootReadResult = synchronized(storeLock) {
        readDocumentUnlocked(prefs)
    }

    private fun readDocumentUnlocked(prefs: SharedPreferences): DirectBootReadResult {
        val all = try {
            prefs.all
        } catch (e: RuntimeException) {
            return DirectBootReadResult.Corrupt("Failed to read DE prefs: ${e.message}")
        }

        val hasAnyKey = KEY_LOCKS_JSON in all ||
            KEY_TERMINALS_JSON in all ||
            KEY_METADATA_VERSION in all ||
            KEY_DOCUMENT_REVISION in all
        if (!hasAnyKey) return DirectBootReadResult.Missing

        val isLegacy = KEY_METADATA_VERSION !in all
        if (!isLegacy) {
            val rawVersion = all[KEY_METADATA_VERSION]
            if (rawVersion !is Int) {
                return DirectBootReadResult.Corrupt("strict_lock_metadata_version is not an Int")
            }
            if (rawVersion != METADATA_VERSION) {
                return DirectBootReadResult.UnsupportedVersion(rawVersion)
            }
        }

        val revision = if (KEY_DOCUMENT_REVISION in all) {
            val rawRev = all[KEY_DOCUMENT_REVISION]
            if (rawRev !is Long || rawRev < 0L) {
                return DirectBootReadResult.Corrupt("strict_lock_document_revision is invalid")
            }
            rawRev
        } else {
            0L
        }

        val rawActive = all[KEY_LOCKS_JSON]
        if (rawActive !is String) {
            return DirectBootReadResult.Corrupt("strict_locks_json is missing or not a String")
        }
        val active = try {
            parseActiveLocksStrict(rawActive)
        } catch (e: Exception) {
            return DirectBootReadResult.Corrupt("Malformed active lock JSON: ${e.message}")
        }

        val terminals = if (isLegacy && KEY_TERMINALS_JSON !in all) {
            emptyList()
        } else {
            val rawTerminals = all[KEY_TERMINALS_JSON]
            if (rawTerminals !is String) {
                return DirectBootReadResult.Corrupt("strict_lock_terminals_v1 is missing or not a String")
            }
            try {
                parseTerminalsStrict(rawTerminals)
            } catch (e: Exception) {
                return DirectBootReadResult.Corrupt("Malformed terminal lock JSON: ${e.message}")
            }
        }

        return DirectBootReadResult.Valid(
            DirectBootLockDocument(
                revision = revision,
                active = active,
                terminals = terminals
            )
        )
    }

    private fun parseActiveLocksStrict(json: String): List<DirectBootLockSnapshot> {
        val arr = JSONArray(json)
        val seenLockIds = mutableSetOf<String>()
        val result = ArrayList<DirectBootLockSnapshot>(arr.length())
        for (idx in 0 until arr.length()) {
            val obj = arr.opt(idx) as? JSONObject
                ?: throw IllegalArgumentException("Active lock entry $idx is not a JSONObject")
            val lockId = obj.requireNonBlankString("lockId")
            if (!seenLockIds.add(lockId)) {
                throw IllegalArgumentException("Duplicate active lockId: $lockId")
            }
            val sourceType = obj.requireNonBlankString("sourceType")
            val sourceId = obj.requireNonBlankString("sourceId")
            val startWallMs = obj.requireLong("startWallMs")
            require(startWallMs > 0L) { "startWallMs must be positive" }
            val startElapsedRealtimeMs = obj.requireLong("startElapsedRealtimeMs")
            require(startElapsedRealtimeMs >= 0L) { "startElapsedRealtimeMs must be non-negative" }
            val lastKnownElapsedRealtimeMs = obj.requireLong("lastKnownElapsedRealtimeMs")
            require(lastKnownElapsedRealtimeMs >= 0L) { "lastKnownElapsedRealtimeMs must be non-negative" }
            val lastKnownWallMs = obj.requireLong("lastKnownWallMs")
            require(lastKnownWallMs >= 0L) { "lastKnownWallMs must be non-negative" }
            val durationMs = obj.requireLong("durationMs")
            require(durationMs > 0L) { "durationMs must be positive" }
            val bootCountAtStart = obj.requireInt("bootCountAtStart")
            require(bootCountAtStart >= -1) { "bootCountAtStart must be >= -1" }
            val accumulatedPreRebootMs = obj.requireLong("accumulatedPreRebootMs")
            require(accumulatedPreRebootMs >= 0L) { "accumulatedPreRebootMs must be non-negative" }

            val hideHomeScreen = obj.optBooleanStrict("hideHomeScreen", false)
            val blockSplitScreen = obj.optBooleanStrict("blockSplitScreen", false)
            val blockFloatingWindow = obj.optBooleanStrict("blockFloatingWindow", false)
            val uninstallProtected = obj.optBooleanStrict("uninstallProtected", false)
            val instanceId = if (obj.has("instanceId")) {
                val raw = obj.opt("instanceId")
                raw as? String ?: throw IllegalArgumentException("instanceId must be a String")
            } else {
                ""
            }

            result.add(
                DirectBootLockSnapshot(
                    lockId = lockId,
                    sourceType = sourceType,
                    sourceId = sourceId,
                    startWallMs = startWallMs,
                    startElapsedRealtimeMs = startElapsedRealtimeMs,
                    lastKnownElapsedRealtimeMs = lastKnownElapsedRealtimeMs,
                    lastKnownWallMs = lastKnownWallMs,
                    durationMs = durationMs,
                    bootCountAtStart = bootCountAtStart,
                    accumulatedPreRebootMs = accumulatedPreRebootMs,
                    hideHomeScreen = hideHomeScreen,
                    blockSplitScreen = blockSplitScreen,
                    blockFloatingWindow = blockFloatingWindow,
                    uninstallProtected = uninstallProtected,
                    instanceId = instanceId
                )
            )
        }
        return result
    }

    private fun parseTerminalsStrict(json: String): List<LockTerminalRecord> {
        val arr = JSONArray(json)
        val seen = mutableMapOf<LockInstanceKey, LockTerminalReason>()
        val result = ArrayList<LockTerminalRecord>(arr.length())
        for (idx in 0 until arr.length()) {
            val obj = arr.opt(idx) as? JSONObject
                ?: throw IllegalArgumentException("Terminal entry $idx is not a JSONObject")
            val lockId = obj.requireNonBlankString("lockId")
            val sourceType = obj.requireNonBlankString("sourceType")
            val sourceId = obj.requireNonBlankString("sourceId")
            val instanceId = obj.requireNonBlankString("instanceId")
            val reasonRaw = obj.requireNonBlankString("reason")
            val reason = LockTerminalReason.valueOf(reasonRaw)
            val terminalWallMs = obj.requireLong("terminalWallMs")
            require(terminalWallMs > 0L) { "terminalWallMs must be positive" }
            val terminalRevision = obj.requireLong("terminalRevision")
            require(terminalRevision >= 0L) { "terminalRevision must be non-negative" }

            val key = LockInstanceKey(LockOwnerKey(lockId, sourceType, sourceId), instanceId)
            val existingReason = seen.putIfAbsent(key, reason)
            if (existingReason != null && existingReason != reason) {
                throw IllegalArgumentException("Conflicting terminal reasons for $key")
            }
            if (existingReason == null) {
                result.add(
                    LockTerminalRecord(
                        instance = key,
                        reason = reason,
                        terminalWallMs = terminalWallMs,
                        terminalRevision = terminalRevision
                    )
                )
            }
        }
        return result
    }

    internal fun upsertActiveAtomic(
        context: Context,
        snapshot: DirectBootLockSnapshot
    ): DirectBootLockDocument = upsertActiveAtomic(prefs(context), snapshot)

    internal fun upsertActiveAtomic(
        prefs: SharedPreferences,
        snapshot: DirectBootLockSnapshot
    ): DirectBootLockDocument = synchronized(storeLock) {
        val currentDoc = requireMutableDocumentUnlocked(prefs)
        val instance = snapshot.instanceKey()
        if (currentDoc.terminals.any { it.instance == instance }) {
            // Terminal wins: never re-activate a terminated instance.
            return@synchronized currentDoc
        }
        val nextActive = currentDoc.active
            .filterNot { it.lockId == snapshot.lockId }
            .toMutableList()
            .apply { add(snapshot) }
        val nextRevision = currentDoc.revision + 1L
        commitDocument(prefs, nextActive, currentDoc.terminals, nextRevision)
        DirectBootLockDocument(nextRevision, nextActive, currentDoc.terminals)
    }

    internal fun terminateInstanceAtomic(
        context: Context,
        instance: LockInstanceKey,
        reason: LockTerminalReason,
        terminalWallMs: Long
    ): DirectBootLockDocument = terminateInstanceAtomic(prefs(context), instance, reason, terminalWallMs)

    internal fun terminateInstanceAtomic(
        prefs: SharedPreferences,
        instance: LockInstanceKey,
        reason: LockTerminalReason,
        terminalWallMs: Long
    ): DirectBootLockDocument = synchronized(storeLock) {
        require(instance.instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(terminalWallMs > 0L) { "terminalWallMs must be positive" }
        val currentDoc = requireMutableDocumentUnlocked(prefs)
        val nextRevision = currentDoc.revision + 1L

        val nextActive = currentDoc.active.filterNot { active ->
            active.ownerKey() == instance.owner && active.resolvedInstanceId() == instance.instanceId
        }
        val alreadyRecorded = currentDoc.terminals.any { it.instance == instance }
        val nextTerminals = if (alreadyRecorded) {
            currentDoc.terminals
        } else {
            currentDoc.terminals + LockTerminalRecord(
                instance = instance,
                reason = reason,
                terminalWallMs = terminalWallMs,
                terminalRevision = nextRevision
            )
        }
        commitDocument(prefs, nextActive, nextTerminals, nextRevision)
        DirectBootLockDocument(nextRevision, nextActive, nextTerminals)
    }

    internal fun retireTerminalRecordAtomic(
        context: Context,
        instance: LockInstanceKey
    ): DirectBootLockDocument = retireTerminalRecordAtomic(prefs(context), instance)

    internal fun retireTerminalRecordAtomic(
        prefs: SharedPreferences,
        instance: LockInstanceKey
    ): DirectBootLockDocument = synchronized(storeLock) {
        val currentDoc = requireMutableDocumentUnlocked(prefs)
        val nextTerminals = currentDoc.terminals.filterNot { it.instance == instance }
        if (nextTerminals.size == currentDoc.terminals.size) {
            return@synchronized currentDoc
        }
        val nextRevision = currentDoc.revision + 1L
        commitDocument(prefs, currentDoc.active, nextTerminals, nextRevision)
        DirectBootLockDocument(nextRevision, currentDoc.active, nextTerminals)
    }

    private fun requireMutableDocumentUnlocked(prefs: SharedPreferences): DirectBootLockDocument {
        return when (val read = readDocumentUnlocked(prefs)) {
            DirectBootReadResult.Missing -> DirectBootLockDocument(0L, emptyList(), emptyList())
            is DirectBootReadResult.Valid -> read.document
            is DirectBootReadResult.Corrupt ->
                throw LockPersistenceException("Refusing to overwrite corrupt DE lock document: ${read.reason}")
            is DirectBootReadResult.UnsupportedVersion ->
                throw LockPersistenceException("Refusing to overwrite unsupported DE lock metadata version: ${read.version}")
        }
    }

    @SuppressLint("ApplySharedPref")
    private fun commitDocument(
        prefs: SharedPreferences,
        active: List<DirectBootLockSnapshot>,
        terminals: List<LockTerminalRecord>,
        revision: Long
    ) {
        val activeArr = JSONArray()
        active.forEach { lock ->
            activeArr.put(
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
                    if (lock.instanceId.isNotBlank()) {
                        put("instanceId", lock.instanceId)
                    }
                }
            )
        }

        // Keep DE terminal metadata minimal: ONLY identity, reason, wall timestamp, and revision.
        val terminalArr = JSONArray()
        terminals.forEach { rec ->
            terminalArr.put(
                JSONObject().apply {
                    put("lockId", rec.instance.owner.lockId)
                    put("sourceType", rec.instance.owner.sourceType)
                    put("sourceId", rec.instance.owner.sourceId)
                    put("instanceId", rec.instance.instanceId)
                    put("reason", rec.reason.name)
                    put("terminalWallMs", rec.terminalWallMs)
                    put("terminalRevision", rec.terminalRevision)
                }
            )
        }

        val ok = prefs.edit()
            .putString(KEY_LOCKS_JSON, activeArr.toString())
            .putString(KEY_TERMINALS_JSON, terminalArr.toString())
            .putInt(KEY_METADATA_VERSION, METADATA_VERSION)
            .putLong(KEY_DOCUMENT_REVISION, revision)
            .commit()
        if (!ok) {
            throw LockPersistenceException("Direct Boot lock document commit failed")
        }
    }

    // ---- Temporary compatibility wrappers kept for BlockerEngineCoordinator / GemVaultViewModel until B2.8/B2.9 ----

    fun upsertLock(
        context: Context,
        entity: StrictLockStateEntity,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ) {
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
        runCatching { upsertActiveAtomic(context, snapshot) }
    }

    fun removeLock(context: Context, lockId: String) = synchronized(storeLock) {
        val p = prefs(context)
        val doc = when (val read = readDocumentUnlocked(p)) {
            is DirectBootReadResult.Valid -> read.document
            else -> return@synchronized
        }
        val remaining = doc.active.filterNot { it.lockId == lockId }
        if (remaining.size == doc.active.size) return@synchronized
        runCatching { commitDocument(p, remaining, doc.terminals, doc.revision + 1L) }
    }

    fun replaceAllFromEntities(
        context: Context,
        entities: List<StrictLockStateEntity>,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ) = synchronized(storeLock) {
        val p = prefs(context)
        val currentDoc = when (val read = readDocumentUnlocked(p)) {
            DirectBootReadResult.Missing -> DirectBootLockDocument(0L, emptyList(), emptyList())
            is DirectBootReadResult.Valid -> read.document
            else -> return@synchronized
        }
        val terminalKeys = currentDoc.terminals.map { it.instance }.toSet()
        val existingById = currentDoc.active.associateBy { it.lockId }
        val snapshots = entities.mapNotNull { entity ->
            val prev = existingById[entity.lockId]
            val sameInstanceSameBoot = prev != null &&
                prev.startWallMs == entity.startWallMs &&
                prev.bootCountAtStart == entity.bootCountAtStart
            val sameInstancePostReboot = prev != null &&
                prev.startWallMs == entity.startWallMs &&
                prev.bootCountAtStart > entity.bootCountAtStart

            val candidate = when {
                sameInstanceSameBoot -> {
                    val pr = prev!!
                    DirectBootLockSnapshot(
                        lockId = entity.lockId,
                        sourceType = entity.sourceType,
                        sourceId = entity.sourceId,
                        startWallMs = entity.startWallMs,
                        startElapsedRealtimeMs = entity.startElapsedRealtimeMs,
                        lastKnownElapsedRealtimeMs = maxOf(pr.lastKnownElapsedRealtimeMs, nowElapsedMs),
                        lastKnownWallMs = nowWallMs,
                        durationMs = entity.durationMs,
                        bootCountAtStart = entity.bootCountAtStart,
                        accumulatedPreRebootMs = maxOf(pr.accumulatedPreRebootMs, entity.accumulatedPreRebootMs),
                        hideHomeScreen = entity.hideHomeScreen,
                        blockSplitScreen = entity.blockSplitScreen,
                        blockFloatingWindow = entity.blockFloatingWindow,
                        uninstallProtected = entity.uninstallProtected,
                        instanceId = pr.instanceId
                    )
                }
                sameInstancePostReboot -> {
                    val pr = prev!!
                    DirectBootLockSnapshot(
                        lockId = entity.lockId,
                        sourceType = entity.sourceType,
                        sourceId = entity.sourceId,
                        startWallMs = entity.startWallMs,
                        startElapsedRealtimeMs = pr.startElapsedRealtimeMs,
                        lastKnownElapsedRealtimeMs = pr.lastKnownElapsedRealtimeMs,
                        lastKnownWallMs = pr.lastKnownWallMs,
                        durationMs = entity.durationMs,
                        bootCountAtStart = pr.bootCountAtStart,
                        accumulatedPreRebootMs = pr.accumulatedPreRebootMs,
                        hideHomeScreen = entity.hideHomeScreen,
                        blockSplitScreen = entity.blockSplitScreen,
                        blockFloatingWindow = entity.blockFloatingWindow,
                        uninstallProtected = entity.uninstallProtected,
                        instanceId = pr.instanceId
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
            if (candidate.instanceKey() in terminalKeys) null else candidate
        }
        val nextTerminals = if (entities.isEmpty()) emptyList() else currentDoc.terminals
        runCatching { commitDocument(p, snapshots, nextTerminals, currentDoc.revision + 1L) }
    }

    fun evaluateActiveLocks(
        context: Context,
        currentElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis(),
        currentBootCount: Int = DetoxTimerManager.getCurrentBootCount(context)
    ): List<DirectBootLockSnapshot> = synchronized(storeLock) {
        val doc = when (val read = readDocumentUnlocked(prefs(context))) {
            is DirectBootReadResult.Valid -> read.document
            else -> return@synchronized emptyList()
        }
        if (doc.active.isEmpty()) return@synchronized emptyList()
        val terminalKeys = doc.terminals.map { it.instance }.toSet()
        doc.active.mapNotNull { lock ->
            if (lock.instanceKey() in terminalKeys) return@mapNotNull null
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
        val p = prefs(context)
        val doc = when (val read = readDocumentUnlocked(p)) {
            is DirectBootReadResult.Valid -> read.document
            else -> return@synchronized emptyList()
        }
        if (doc.active.isEmpty()) return@synchronized emptyList()
        val terminalKeys = doc.terminals.map { it.instance }.toMutableSet()
        val nextRevision = doc.revision + 1L
        val active = mutableListOf<DirectBootLockSnapshot>()
        val nextTerminals = doc.terminals.toMutableList()
        for (lock in doc.active) {
            val instance = lock.instanceKey()
            if (instance in terminalKeys) continue
            val res = DirectBootLockMath.reconcile(lock, currentElapsedMs, nowWallMs, currentBootCount)
            if (res.isActive && res.updated != null) {
                active.add(res.updated)
            } else if (terminalKeys.add(instance)) {
                nextTerminals.add(
                    LockTerminalRecord(
                        instance = instance,
                        reason = LockTerminalReason.EXPIRED,
                        terminalWallMs = maxOf(nowWallMs, 1L),
                        terminalRevision = nextRevision
                    )
                )
            }
        }
        runCatching { commitDocument(p, active, nextTerminals, nextRevision) }
        active
    }

    fun hasActiveStrictLock(context: Context): Boolean = evaluateActiveLocks(context).isNotEmpty()

    fun isHideHomeScreenActiveInDirectBoot(context: Context): Boolean =
        evaluateActiveLocks(context).any { it.hideHomeScreen }

    fun isUninstallProtectedInDirectBoot(context: Context): Boolean =
        evaluateActiveLocks(context).any { it.uninstallProtected }

    fun loadAll(context: Context): List<DirectBootLockSnapshot> = synchronized(storeLock) {
        val doc = when (val read = readDocumentUnlocked(prefs(context))) {
            is DirectBootReadResult.Valid -> read.document
            else -> return@synchronized emptyList()
        }
        val terminalKeys = doc.terminals.map { it.instance }.toSet()
        doc.active.filterNot { it.instanceKey() in terminalKeys }
    }

    private fun JSONObject.requireNonBlankString(key: String): String {
        if (!has(key)) throw IllegalArgumentException("Missing required String key: $key")
        val v = opt(key) as? String ?: throw IllegalArgumentException("Key $key is not a String")
        if (v.isBlank()) throw IllegalArgumentException("Key $key must not be blank")
        return v
    }

    private fun JSONObject.requireLong(key: String): Long {
        if (!has(key)) throw IllegalArgumentException("Missing required Long key: $key")
        return when (val v = opt(key)) {
            is Long -> v
            is Int -> v.toLong()
            else -> throw IllegalArgumentException("Key $key is not an integer/Long")
        }
    }

    private fun JSONObject.requireInt(key: String): Int {
        if (!has(key)) throw IllegalArgumentException("Missing required Int key: $key")
        return when (val v = opt(key)) {
            is Int -> v
            else -> throw IllegalArgumentException("Key $key is not an Int")
        }
    }

    private fun JSONObject.optBooleanStrict(key: String, default: Boolean): Boolean {
        if (!has(key)) return default
        return opt(key) as? Boolean ?: throw IllegalArgumentException("Key $key is not a Boolean")
    }
}
