package com.example.gemvault.focus

import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.room.withTransaction
import com.example.gemvault.AppDeviceAdminReceiver
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.DirectBootReadResult
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.LockOwnerKey
import com.example.gemvault.data.local.LockTerminalReason
import com.example.gemvault.data.local.StrictLockMutationCoordinator
import com.example.gemvault.data.local.StrictLockRecoveryRepository
import com.example.gemvault.data.local.StreakCalculator
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.UserStorageAvailability
import com.example.gemvault.data.local.instanceKey
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.service.FocusChimePlayer
import com.example.gemvault.service.FocusDndManager
import com.example.gemvault.widget.GemVaultWidgetUpdater
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class FocusRecoveryState {
    NOT_STARTED,
    READY,
    REPAIR_PENDING,
    CORRUPT
}

/**
 * Application-scoped coordinator shared between [com.example.gemvault.service.FocusEngineService],
 * [com.example.gemvault.ui.GemVaultViewModel], and [com.example.gemvault.overlay.FloatingMiniTimerController].
 */
class FocusEngineCoordinator private constructor(
    context: Context,
    databaseOverride: GemVaultDatabase? = null,
    checkpointStoreOverride: FocusCheckpointStore? = null,
    lockRepositoryOverride: StrictLockRecoveryRepository? = null,
    autoRestoreOnInit: Boolean = true
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val db by lazy { databaseOverride ?: GemVaultDatabase.getInstance(appContext) }
    private val prefsRepo by lazy { UserPreferencesRepository.create(appContext) }
    private val checkpointStore by lazy { checkpointStoreOverride ?: FocusCheckpointStore(appContext) }
    private val lockRepository by lazy {
        lockRepositoryOverride ?: StrictLockRecoveryRepository.getInstance(appContext)
    }
    private val notificationManager by lazy {
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private val _runtimeState = MutableStateFlow<FocusRuntimeState?>(null)
    val runtimeState: StateFlow<FocusRuntimeState?> = _runtimeState.asStateFlow()

    private val _recoveryState = MutableStateFlow(FocusRecoveryState.NOT_STARTED)
    val recoveryState: StateFlow<FocusRecoveryState> = _recoveryState.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val focusJustExpired = AtomicBoolean(false)
    private var activeInstanceId: String? = null
    private var activeLockInstanceId: String? = null
    private var activeLockStartWallMs: Long? = null
    @Volatile
    private var lastCheckpointSaveElapsedMs: Long = 0L

    private fun generatePolicyInstanceId(sessionId: Long, startWallMs: Long): String =
        "focus-$sessionId-$startWallMs-policy-${UUID.randomUUID()}"

    private suspend fun withdrawStaleFocusLockIfPresentLocked(reason: LockTerminalReason) {
        StrictLockMutationCoordinator.serialized {
            val roomLock = db.strictLockStateDao().getById(STRICT_LOCK_ID)
            if (roomLock != null && roomLock.sourceType == "FOCUS_SESSION") {
                lockRepository.terminateLockOwnerLocked(
                    owner = LockOwnerKey(STRICT_LOCK_ID, roomLock.sourceType, roomLock.sourceId),
                    instanceId = activeLockInstanceId ?: "legacy-$STRICT_LOCK_ID-${roomLock.sourceType}-${roomLock.sourceId}-${roomLock.startWallMs}",
                    expectedStartWallMs = roomLock.startWallMs,
                    reason = reason,
                    terminalWallMs = System.currentTimeMillis(),
                    deleteRoomRow = true
                )
            } else {
                val deRead = DirectBootLockStore.readDocument(appContext)
                val deLock = (deRead as? DirectBootReadResult.Valid)?.document?.active
                    ?.firstOrNull { it.lockId == STRICT_LOCK_ID && it.sourceType == "FOCUS_SESSION" }
                if (deLock != null) {
                    lockRepository.terminateLockOwnerLocked(
                        owner = LockOwnerKey(STRICT_LOCK_ID, deLock.sourceType, deLock.sourceId),
                        instanceId = deLock.instanceKey().instanceId,
                        expectedStartWallMs = deLock.startWallMs,
                        reason = reason,
                        terminalWallMs = System.currentTimeMillis(),
                        deleteRoomRow = false
                    )
                }
            }
        }
        activeLockInstanceId = null
        activeLockStartWallMs = null
    }

    private enum class FinalizeResult {
        APPLIED,
        ALREADY_FINALIZED,
        STALE_OWNER,
        INCONSISTENT
    }

    private data class FinishOutcome(
        val result: FinalizeResult,
        val checkpointSaveFailed: Boolean = false,
        val checkpointClearFailed: Boolean = false
    ) {
        val isCleanlyResolved: Boolean
            get() = (result == FinalizeResult.APPLIED || result == FinalizeResult.ALREADY_FINALIZED) &&
                !checkpointSaveFailed &&
                !checkpointClearFailed
    }

    private fun generateInstanceId(sessionId: Long, startWallMs: Long): String =
        "focus-$sessionId-$startWallMs-${UUID.randomUUID()}"

    private fun saveRunningLocked(state: FocusRuntimeState, instanceId: String? = activeInstanceId) {
        val id = instanceId ?: FocusCheckpointStore.legacyInstanceId(state.sessionId, state.startWallMs)
        activeInstanceId = id
        checkpointStore.saveRunning(id, state)
    }

    init {
        if (autoRestoreOnInit && isDeviceUnlocked()) {
            ensureUnlockedRestored()
        }
    }

    private fun isDeviceUnlocked(): Boolean =
        UserStorageAvailability.isCredentialStorageAvailable(appContext)

    fun ensureUnlockedRestored() {
        if (!isDeviceUnlocked()) return
        scope.launch {
            mutex.withLock {
                ensureRestoredLocked()
            }
        }
    }

    suspend fun retryRecovery(): FocusRecoveryState = mutex.withLock {
        ensureRestoredLocked()
        _recoveryState.value
    }

    suspend fun clearCorruptRecovery(): FocusRecoveryState = mutex.withLock {
        if (_recoveryState.value != FocusRecoveryState.CORRUPT) return@withLock _recoveryState.value
        withContext(Dispatchers.IO) {
            try {
                checkpointStore.clearChecked()
                withdrawStaleFocusLockIfPresentLocked(LockTerminalReason.CANCELLED)
                recoverOrphanRunningRowsLocked()
                activeInstanceId = null
                _runtimeState.value = null
                _recoveryState.value = FocusRecoveryState.READY
            } catch (_: FocusCheckpointPersistenceException) {
                _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
            }
        }
        _recoveryState.value
    }

    fun consumeFocusJustExpired(): Boolean = focusJustExpired.getAndSet(false)

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    private suspend fun ensureRestoredLocked() {
        if (!isDeviceUnlocked()) return
        if (_recoveryState.value == FocusRecoveryState.READY) return
        if (_recoveryState.value == FocusRecoveryState.CORRUPT) return

        withContext(Dispatchers.IO) {
            when (val read = checkpointStore.read()) {
                FocusCheckpointRead.Missing -> {
                    recoverOrphanRunningRowsLocked()
                    _recoveryState.value = FocusRecoveryState.READY
                }
                is FocusCheckpointRead.Running -> {
                    restoreRunningLocked(read.instanceId, read.state)
                }
                is FocusCheckpointRead.Finishing -> {
                    resumePendingFinishLocked(read.pending)
                }
                is FocusCheckpointRead.Corrupt -> {
                    _runtimeState.value = null
                    activeInstanceId = null
                    withdrawStaleFocusLockIfPresentLocked(LockTerminalReason.CANCELLED)
                    _recoveryState.value = FocusRecoveryState.CORRUPT
                }
                is FocusCheckpointRead.UnsupportedVersion -> {
                    // Preserve unknown future checkpoint untouched.
                    _runtimeState.value = null
                    activeInstanceId = null
                    _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
                }
            }
        }
    }

    private suspend fun restoreRunningLocked(instanceId: String, saved: FocusRuntimeState) {
        if (saved.config.mode == FocusMode.STOPWATCH && saved.config.ultraFocus.strictMode) {
            _runtimeState.value = null
            activeInstanceId = null
            withdrawStaleFocusLockIfPresentLocked(LockTerminalReason.CANCELLED)
            _recoveryState.value = FocusRecoveryState.CORRUPT
            return
        }

        val row = db.focusSessionDao().getById(saved.sessionId)
        if (row == null || row.startWallMs != saved.startWallMs || row.status != FocusSessionStatus.RUNNING) {
            _runtimeState.value = null
            activeInstanceId = null
            try {
                checkpointStore.clearIfInstanceMatches(instanceId)
            } catch (_: FocusCheckpointPersistenceException) {
                _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
                return
            }
            recoverOrphanRunningRowsLocked()
            _recoveryState.value = FocusRecoveryState.READY
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val reconciledClock = FocusSessionEngine.reconcileClock(saved.clockState, nowElapsed, bootCount)
        val rawPhaseElapsed = FocusSessionEngine.computePhaseElapsedMs(reconciledClock, nowElapsed, bootCount)
        val clampedPhaseElapsed = computeClampedPhaseElapsed(saved, rawPhaseElapsed)
        val extraFocus = if (!saved.isBreakActive && !saved.isPaused) {
            (clampedPhaseElapsed - saved.phaseElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val baseTotalFocus = (saved.totalFocusElapsedMs + extraFocus).coerceAtLeast(0L)
        val restored = if (!saved.isPaused && saved.phaseTargetMs > 0L && rawPhaseElapsed >= saved.phaseTargetMs) {
            reconcileExpiredCheckpointState(saved, rawPhaseElapsed, baseTotalFocus, nowElapsed, bootCount)
        } else {
            saved.copy(
                phaseElapsedMs = clampedPhaseElapsed,
                totalFocusElapsedMs = baseTotalFocus,
                clockState = reconciledClock.copy(lastCheckpointElapsedMs = nowElapsed)
            )
        }

        activeInstanceId = instanceId
        if (!restored.isPaused &&
            restored.phaseTargetMs > 0L &&
            restored.phaseElapsedMs >= restored.phaseTargetMs
        ) {
            val outcome = finishLocked(restored, completedNaturally = true)
            _recoveryState.value = if (outcome.isCleanlyResolved) {
                FocusRecoveryState.READY
            } else {
                FocusRecoveryState.REPAIR_PENDING
            }
            return
        }

        try {
            saveRunningLocked(restored, instanceId)
            lastCheckpointSaveElapsedMs = nowElapsed
            _runtimeState.value = restored
            recoverOrphanRunningRowsLocked(excludeSessionId = restored.sessionId)
            _recoveryState.value = FocusRecoveryState.READY
        } catch (_: FocusCheckpointPersistenceException) {
            _runtimeState.value = restored
            _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
        }
    }

    private suspend fun resumePendingFinishLocked(pending: PendingFocusFinish) {
        _runtimeState.value = null
        activeInstanceId = pending.instanceId
        val outcome = completePendingFinishSteps3To6Locked(pending, checkpointSaveFailed = false)
        _recoveryState.value = if (outcome.isCleanlyResolved) {
            FocusRecoveryState.READY
        } else {
            FocusRecoveryState.REPAIR_PENDING
        }
    }

    private suspend fun recoverOrphanRunningRowsLocked(excludeSessionId: Long? = null) {
        val dao = db.focusSessionDao()
        val orphans = dao.getAllRunning()
        val nowWall = System.currentTimeMillis()
        for (orphan in orphans) {
            if (excludeSessionId != null && orphan.id == excludeSessionId) continue
            if (orphan.actualDurationMs <= FocusSessionEngine.MIN_PERSIST_DURATION_MS) {
                dao.discardIfRunning(orphan.id, orphan.startWallMs)
            } else {
                dao.finalizeIfRunning(
                    id = orphan.id,
                    expectedStartWallMs = orphan.startWallMs,
                    tagId = orphan.tagId,
                    targetDurationMs = orphan.targetDurationMs,
                    actualDurationMs = orphan.actualDurationMs,
                    pauseCount = orphan.pauseCount,
                    completedPomodoroRounds = orphan.completedPomodoroRounds,
                    isStrictMode = orphan.isStrictMode,
                    terminalStatus = FocusSessionStatus.ABANDONED,
                    endWallMs = maxOf(nowWall, orphan.startWallMs)
                )
            }
            db.strictLockStateDao().deleteIfOwnerMatches(
                lockId = STRICT_LOCK_ID,
                sourceType = "FOCUS_SESSION",
                sourceId = orphan.id.toString(),
                startWallMs = orphan.startWallMs
            )
        }
    }

    private fun reconcileExpiredCheckpointState(
        saved: FocusRuntimeState,
        rawFirstPhaseElapsed: Long,
        baseTotalFocusMs: Long,
        nowElapsed: Long,
        bootCount: Int
    ): FocusRuntimeState {
        if (saved.isOnManualBreak) {
            val overshootMs = (rawFirstPhaseElapsed - saved.phaseTargetMs).coerceAtLeast(0L)
            val resumedTargetMs = if (saved.config.mode == FocusMode.TIMER) saved.config.timerDurationMs else 0L
            val rawResumedFocus = baseTotalFocusMs + overshootMs
            val clampedPhaseElapsed = if (resumedTargetMs > 0L) {
                minOf(rawResumedFocus, resumedTargetMs)
            } else {
                rawResumedFocus
            }
            val addedFocus = (clampedPhaseElapsed - baseTotalFocusMs).coerceAtLeast(0L)
            return saved.copy(
                isOnManualBreak = false,
                phaseTargetMs = resumedTargetMs,
                phaseElapsedMs = clampedPhaseElapsed,
                totalFocusElapsedMs = baseTotalFocusMs + addedFocus,
                clockState = MonotonicClockState(
                    phaseStartElapsedMs = nowElapsed,
                    accumulatedPhaseElapsedMs = clampedPhaseElapsed,
                    bootCountAtStart = bootCount,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = false
                )
            )
        }
        if (saved.config.mode != FocusMode.POMODORO) {
            return saved.copy(
                phaseElapsedMs = saved.phaseTargetMs,
                totalFocusElapsedMs = baseTotalFocusMs,
                clockState = MonotonicClockState(
                    phaseStartElapsedMs = nowElapsed,
                    accumulatedPhaseElapsedMs = saved.phaseTargetMs,
                    bootCountAtStart = bootCount,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = false
                )
            )
        }
        var current = saved
        var leftoverMs = (rawFirstPhaseElapsed - saved.phaseTargetMs).coerceAtLeast(0L)
        var accFocusMs = baseTotalFocusMs
        // Step bounded number of expired Pomodoro phases so clock stays truthful.
        for (step in 0 until (saved.config.pomodoroTotalRounds.coerceAtLeast(1) * 2 + 2)) {
            when (val transition = FocusSessionEngine.stepPomodoroTransition(
                currentRound = current.currentRound,
                currentPhase = current.pomodoroPhase,
                config = current.config
            )) {
                is PomodoroTransitionResult.SessionCompleted -> {
                    return current.copy(
                        completedFocusRounds = transition.totalCompletedRounds,
                        phaseElapsedMs = current.phaseTargetMs,
                        totalFocusElapsedMs = accFocusMs,
                        clockState = MonotonicClockState(
                            phaseStartElapsedMs = nowElapsed,
                            accumulatedPhaseElapsedMs = current.phaseTargetMs,
                            bootCountAtStart = bootCount,
                            lastCheckpointElapsedMs = nowElapsed,
                            isPaused = false
                        )
                    )
                }
                is PomodoroTransitionResult.NextPhase -> {
                    val nextTarget = transition.nextTargetMs
                    val nextFocusRound = transition.nextPhase == PomodoroPhase.FOCUS
                    val nextRound = transition.nextRound
                    val nextCompleted = current.completedFocusRounds + transition.completedFocusDelta
                    if (leftoverMs < nextTarget) {
                        val clampedInPhase = leftoverMs.coerceAtLeast(0L)
                        if (nextFocusRound) {
                            accFocusMs += clampedInPhase
                        }
                        return current.copy(
                            pomodoroPhase = transition.nextPhase,
                            currentRound = nextRound,
                            completedFocusRounds = nextCompleted,
                            phaseTargetMs = nextTarget,
                            phaseElapsedMs = clampedInPhase,
                            totalFocusElapsedMs = accFocusMs,
                            clockState = MonotonicClockState(
                                phaseStartElapsedMs = nowElapsed,
                                accumulatedPhaseElapsedMs = clampedInPhase,
                                bootCountAtStart = bootCount,
                                lastCheckpointElapsedMs = nowElapsed,
                                isPaused = false
                            )
                        )
                    } else {
                        if (nextFocusRound) {
                            accFocusMs += nextTarget
                        }
                        leftoverMs -= nextTarget
                        current = current.copy(
                            pomodoroPhase = transition.nextPhase,
                            currentRound = nextRound,
                            completedFocusRounds = nextCompleted,
                            phaseTargetMs = nextTarget,
                            phaseElapsedMs = nextTarget,
                            totalFocusElapsedMs = accFocusMs
                        )
                    }
                }
            }
        }
        return current
    }

    suspend fun startSession(config: FocusSessionConfig): FocusRuntimeState =
        startSessionOrNull(config)
            ?: throw IllegalStateException("Cannot start focus session while recovery state is ${_recoveryState.value}")

    suspend fun startSessionOrNull(config: FocusSessionConfig): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        if (_recoveryState.value != FocusRecoveryState.READY) return@withLock null
        _runtimeState.value?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            val sanitizedBlocked = config.blockedPackages
                .filterNot { AppCategoryClassifier.isAlwaysAllowed(it, db.appCategoryDao().getByPackage(it)) }
                .toSet()
            val baseUltra = if (config.mode == FocusMode.STOPWATCH) {
                config.ultraFocus.copy(strictMode = false)
            } else {
                config.ultraFocus
            }
            val normalizedUltra = if (baseUltra.strictMode) {
                baseUltra.copy(uninstallProtection = true)
            } else {
                baseUltra
            }
            val studyYtConsistent = normalizedUltra.blockHomeScreen && normalizedUltra.youtubeStudyMode
            val finalBlocked = if (studyYtConsistent) {
                sanitizedBlocked - ShortsDetectionRules.YOUTUBE_PACKAGE
            } else {
                sanitizedBlocked
            }
            val finalAllowedStudy = if (studyYtConsistent) {
                config.allowedStudyPackages + ShortsDetectionRules.YOUTUBE_PACKAGE
            } else {
                config.allowedStudyPackages
            }
            val safeConfig = config.copy(
                blockedPackages = finalBlocked,
                allowedStudyPackages = finalAllowedStudy,
                ultraFocus = normalizedUltra
            )
            val nowElapsed = SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)

            val initialTargetMs = when (safeConfig.mode) {
                FocusMode.TIMER -> safeConfig.timerDurationMs.coerceAtLeast(60_000L)
                FocusMode.POMODORO -> safeConfig.pomodoroFocusMs.coerceAtLeast(60_000L)
                FocusMode.STOPWATCH -> 0L
            }

            // Insert a RUNNING record into Room only to hold an ID; cleaned up if stopped <= 60s
            val sessionId = db.focusSessionDao().insertNew(
                FocusSessionEntity(
                    mode = safeConfig.mode,
                    tagId = safeConfig.tagId,
                    targetDurationMs = initialTargetMs,
                    actualDurationMs = 0L,
                    pauseCount = 0,
                    completedPomodoroRounds = 0,
                    isStrictMode = safeConfig.ultraFocus.strictMode,
                    status = FocusSessionStatus.RUNNING,
                    dayKey = LocalDate.now().toString(),
                    startWallMs = nowWall,
                    endWallMs = null
                )
            )

            val initial = FocusRuntimeState(
                sessionId = sessionId,
                config = safeConfig,
                pomodoroPhase = PomodoroPhase.FOCUS,
                currentRound = 1,
                completedFocusRounds = 0,
                isOnManualBreak = false,
                manualBreakTargetMs = safeConfig.manualBreakDurationMs.coerceAtLeast(60_000L),
                breaksTaken = 0,
                isPaused = false,
                pauseCount = 0,
                phaseTargetMs = initialTargetMs,
                phaseElapsedMs = 0L,
                totalFocusElapsedMs = 0L,
                startWallMs = nowWall,
                clockState = MonotonicClockState(
                    phaseStartElapsedMs = nowElapsed,
                    accumulatedPhaseElapsedMs = 0L,
                    bootCountAtStart = bootCount,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = false
                )
            )

            val instanceId = generateInstanceId(sessionId, nowWall)
            saveRunningLocked(initial, instanceId)
            lastCheckpointSaveElapsedMs = nowElapsed
            focusJustExpired.set(false)
            _runtimeState.value = initial

            applySideEffectsOnStart(initial, nowWall, nowElapsed, bootCount)
            initial
        }
    }

    suspend fun tick(): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        if (current.isPaused) return current

        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val clock = FocusSessionEngine.reconcileClock(current.clockState, nowElapsed, bootCount)
        val rawPhaseElapsed = FocusSessionEngine.computePhaseElapsedMs(clock, nowElapsed, bootCount)
        val phaseElapsed = computeClampedPhaseElapsed(current, rawPhaseElapsed)
        val deltaSinceLastPhaseTick = (phaseElapsed - current.phaseElapsedMs).coerceAtLeast(0L)
        val newTotalFocusMs = if (!current.isBreakActive) {
            current.totalFocusElapsedMs + deltaSinceLastPhaseTick
        } else {
            current.totalFocusElapsedMs
        }

        if (current.isOnManualBreak && rawPhaseElapsed >= current.phaseTargetMs) {
            val overshootMs = (rawPhaseElapsed - current.phaseTargetMs).coerceAtLeast(0L)
            val resumedTargetMs = if (current.config.mode == FocusMode.TIMER) {
                current.config.timerDurationMs
            } else {
                0L
            }
            val rawResumedFocus = current.totalFocusElapsedMs + overshootMs
            val resumedPhaseElapsed = if (resumedTargetMs > 0L) {
                minOf(rawResumedFocus, resumedTargetMs)
            } else {
                rawResumedFocus
            }
            val addedFocus = (resumedPhaseElapsed - current.totalFocusElapsedMs).coerceAtLeast(0L)
            val resumedTotalFocus = newTotalFocusMs + addedFocus
            if (current.config.mode == FocusMode.TIMER &&
                resumedTargetMs > 0L &&
                resumedPhaseElapsed >= resumedTargetMs
            ) {
                finishLocked(
                    current.copy(
                        isOnManualBreak = false,
                        phaseTargetMs = resumedTargetMs,
                        phaseElapsedMs = resumedTargetMs,
                        totalFocusElapsedMs = resumedTotalFocus
                    ),
                    completedNaturally = true
                )
                return null
            }
            val resumedFocus = current.copy(
                isOnManualBreak = false,
                phaseTargetMs = resumedTargetMs,
                phaseElapsedMs = resumedPhaseElapsed,
                totalFocusElapsedMs = resumedTotalFocus,
                clockState = MonotonicClockState(
                    phaseStartElapsedMs = nowElapsed,
                    accumulatedPhaseElapsedMs = resumedPhaseElapsed,
                    bootCountAtStart = bootCount,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = false
                )
            )
            withContext(Dispatchers.IO) {
                saveRunningLocked(resumedFocus)
                lastCheckpointSaveElapsedMs = nowElapsed
            }
            _runtimeState.value = resumedFocus
            FocusChimePlayer.playShortChime(appContext)
            return resumedFocus
        }

        if (current.config.mode == FocusMode.POMODORO &&
            current.phaseTargetMs > 0L &&
            rawPhaseElapsed >= current.phaseTargetMs
        ) {
            val overshootMs = (rawPhaseElapsed - current.phaseTargetMs).coerceAtLeast(0L)
            return handlePomodoroPhaseCompletion(current, newTotalFocusMs, nowElapsed, bootCount, overshootMs)
        }

        if (current.config.mode == FocusMode.TIMER &&
            current.phaseTargetMs > 0L &&
            rawPhaseElapsed >= current.phaseTargetMs
        ) {
            finishLocked(
                current.copy(
                    phaseElapsedMs = current.phaseTargetMs,
                    totalFocusElapsedMs = newTotalFocusMs
                ),
                completedNaturally = true
            )
            return null
        }

        val updated = current.copy(
            phaseElapsedMs = phaseElapsed,
            totalFocusElapsedMs = newTotalFocusMs,
            clockState = clock.copy(lastCheckpointElapsedMs = nowElapsed)
        )
        _runtimeState.value = updated
        if (nowElapsed - lastCheckpointSaveElapsedMs >= CHECKPOINT_SAVE_INTERVAL_MS ||
            nowElapsed < lastCheckpointSaveElapsedMs
        ) {
            withContext(Dispatchers.IO) {
                saveRunningLocked(updated)
                lastCheckpointSaveElapsedMs = nowElapsed
            }
        }
        return updated
    }

    private suspend fun handlePomodoroPhaseCompletion(
        current: FocusRuntimeState,
        newTotalFocusMs: Long,
        nowElapsed: Long,
        bootCount: Int,
        overshootMs: Long = 0L,
        playChimeOnTransition: Boolean = true
    ): FocusRuntimeState? {
        var state = current
        var leftoverMs = overshootMs.coerceAtLeast(0L)
        var accFocusMs = newTotalFocusMs
        val maxSteps = current.config.pomodoroTotalRounds.coerceAtLeast(1) * 2 + 2

        for (step in 0 until maxSteps) {
            when (val transition = FocusSessionEngine.stepPomodoroTransition(
                currentRound = state.currentRound,
                currentPhase = state.pomodoroPhase,
                config = state.config
            )) {
                is PomodoroTransitionResult.SessionCompleted -> {
                    finishLocked(
                        state.copy(
                            completedFocusRounds = transition.totalCompletedRounds,
                            phaseElapsedMs = state.phaseTargetMs,
                            totalFocusElapsedMs = accFocusMs
                        ),
                        completedNaturally = true
                    )
                    return null
                }
                is PomodoroTransitionResult.NextPhase -> {
                    val nextTarget = transition.nextTargetMs
                    val nextIsFocus = transition.nextPhase == PomodoroPhase.FOCUS
                    val nextCompleted = state.completedFocusRounds + transition.completedFocusDelta
                    if (leftoverMs < nextTarget || nextTarget <= 0L) {
                        val inPhaseElapsed = leftoverMs.coerceAtLeast(0L)
                        if (nextIsFocus) {
                            accFocusMs += inPhaseElapsed
                        }
                        val next = state.copy(
                            pomodoroPhase = transition.nextPhase,
                            currentRound = transition.nextRound,
                            completedFocusRounds = nextCompleted,
                            phaseTargetMs = nextTarget,
                            phaseElapsedMs = inPhaseElapsed,
                            totalFocusElapsedMs = accFocusMs,
                            clockState = MonotonicClockState(
                                phaseStartElapsedMs = nowElapsed,
                                accumulatedPhaseElapsedMs = inPhaseElapsed,
                                bootCountAtStart = bootCount,
                                lastCheckpointElapsedMs = nowElapsed,
                                isPaused = false
                            )
                        )
                        withContext(Dispatchers.IO) {
                            saveRunningLocked(next)
                            lastCheckpointSaveElapsedMs = nowElapsed
                        }
                        _runtimeState.value = next
                        if (playChimeOnTransition) {
                            FocusChimePlayer.playShortChime(appContext)
                        }
                        return next
                    } else {
                        if (nextIsFocus) {
                            accFocusMs += nextTarget
                        }
                        leftoverMs -= nextTarget
                        state = state.copy(
                            pomodoroPhase = transition.nextPhase,
                            currentRound = transition.nextRound,
                            completedFocusRounds = nextCompleted,
                            phaseTargetMs = nextTarget,
                            phaseElapsedMs = nextTarget,
                            totalFocusElapsedMs = accFocusMs
                        )
                    }
                }
            }
        }
        return state
    }

    suspend fun checkpointNow() = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return@withLock
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val reconciled = FocusSessionEngine.reconcileClock(current.clockState, nowElapsed, bootCount)
        val phaseElapsed = computeClampedPhaseElapsed(
            current,
            FocusSessionEngine.computePhaseElapsedMs(reconciled, nowElapsed, bootCount)
        )
        val delta = if (!current.isBreakActive && !current.isPaused) {
            (phaseElapsed - current.phaseElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val updated = current.copy(
            phaseElapsedMs = phaseElapsed,
            totalFocusElapsedMs = current.totalFocusElapsedMs + delta,
            clockState = reconciled.copy(lastCheckpointElapsedMs = nowElapsed)
        )
        withContext(Dispatchers.IO) {
            saveRunningLocked(updated)
            lastCheckpointSaveElapsedMs = nowElapsed
        }
        _runtimeState.value = updated
    }

    suspend fun togglePause(): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        if (!current.canPause) return current

        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val next = if (current.isPaused) {
            current.copy(
                isPaused = false,
                clockState = current.clockState.copy(
                    phaseStartElapsedMs = nowElapsed,
                    accumulatedPhaseElapsedMs = current.phaseElapsedMs,
                    bootCountAtStart = bootCount,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = false
                )
            )
        } else {
            val phaseElapsed = computeClampedPhaseElapsed(
                current,
                FocusSessionEngine.computePhaseElapsedMs(current.clockState, nowElapsed, bootCount)
            )
            val delta = if (!current.isBreakActive) (phaseElapsed - current.phaseElapsedMs).coerceAtLeast(0L) else 0L
            current.copy(
                isPaused = true,
                pauseCount = current.pauseCount + 1,
                phaseElapsedMs = phaseElapsed,
                totalFocusElapsedMs = current.totalFocusElapsedMs + delta,
                clockState = current.clockState.copy(
                    accumulatedPhaseElapsedMs = phaseElapsed,
                    lastCheckpointElapsedMs = nowElapsed,
                    isPaused = true
                )
            )
        }
        withContext(Dispatchers.IO) {
            saveRunningLocked(next)
            lastCheckpointSaveElapsedMs = nowElapsed
        }
        _runtimeState.value = next
        return next
    }

    suspend fun takeManualBreak(): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        if (!current.canTakeBreak) return current

        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val liveFocusElapsed = computeClampedPhaseElapsed(
            current,
            FocusSessionEngine.computePhaseElapsedMs(current.clockState, nowElapsed, bootCount)
        )
        val delta = (liveFocusElapsed - current.phaseElapsedMs).coerceAtLeast(0L)
        val updatedFocusTotal = current.totalFocusElapsedMs + delta

        val breakState = current.copy(
            isOnManualBreak = true,
            breaksTaken = current.breaksTaken + 1,
            isPaused = false,
            phaseTargetMs = current.manualBreakTargetMs,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = updatedFocusTotal,
            clockState = MonotonicClockState(
                phaseStartElapsedMs = nowElapsed,
                accumulatedPhaseElapsedMs = 0L,
                bootCountAtStart = bootCount,
                lastCheckpointElapsedMs = nowElapsed,
                isPaused = false
            )
        )
        withContext(Dispatchers.IO) {
            saveRunningLocked(breakState)
            lastCheckpointSaveElapsedMs = nowElapsed
        }
        _runtimeState.value = breakState
        return breakState
    }

    suspend fun endManualBreakEarly(): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        if (!current.isBreakActive) return current

        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)

        if (current.config.mode == FocusMode.POMODORO) {
            return handlePomodoroPhaseCompletion(
                current = current,
                newTotalFocusMs = current.totalFocusElapsedMs,
                nowElapsed = nowElapsed,
                bootCount = bootCount,
                playChimeOnTransition = false
            )
        }

        val resumed = current.copy(
            isOnManualBreak = false,
            isPaused = false,
            phaseTargetMs = if (current.config.mode == FocusMode.TIMER) current.config.timerDurationMs else 0L,
            phaseElapsedMs = current.totalFocusElapsedMs,
            clockState = MonotonicClockState(
                phaseStartElapsedMs = nowElapsed,
                accumulatedPhaseElapsedMs = current.totalFocusElapsedMs,
                bootCountAtStart = bootCount,
                lastCheckpointElapsedMs = nowElapsed,
                isPaused = false
            )
        )
        withContext(Dispatchers.IO) {
            saveRunningLocked(resumed)
            lastCheckpointSaveElapsedMs = nowElapsed
        }
        _runtimeState.value = resumed
        return resumed
    }

    suspend fun updateActiveTag(tag: FocusTagEntity) = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return@withLock
        val updated = current.copy(
            config = current.config.copy(tagId = tag.id, tagName = tag.name)
        )
        _runtimeState.value = updated
        withContext(Dispatchers.IO) {
            saveRunningLocked(updated)
            lastCheckpointSaveElapsedMs = SystemClock.elapsedRealtime()
            db.focusSessionDao().getById(current.sessionId)?.let { entity ->
                db.focusSessionDao().update(entity.copy(tagId = tag.id))
            }
        }
    }

    suspend fun updateActiveAllowedStudyPackages(packages: Set<String>): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        if (current.config.ultraFocus.strictMode) return current
        val sanitized = packages
            .filterNot { it == appContext.packageName }
            .toSet()
        val effectiveAllowed = if (current.config.ultraFocus.blockHomeScreen &&
            current.config.ultraFocus.youtubeStudyMode
        ) {
            sanitized + ShortsDetectionRules.YOUTUBE_PACKAGE
        } else {
            sanitized
        }
        val updated = current.copy(
            config = current.config.copy(allowedStudyPackages = effectiveAllowed)
        )
        _runtimeState.value = updated
        withContext(Dispatchers.IO) {
            saveRunningLocked(updated)
            lastCheckpointSaveElapsedMs = SystemClock.elapsedRealtime()
        }
        updated
    }

    suspend fun updateActiveUltraFocus(requestedUltra: UltraFocusConfig): FocusRuntimeState? = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return null
        val prevUltra = current.config.ultraFocus
        // Once Strict mode is enabled during a running session, it CANNOT be turned back OFF.
        // Whenever Strict mode is ON, Uninstall Protection is automatically enabled and locked ON.
        // Once Minimalist Study Home is ON with Strict mode, it stays locked ON until timer ends.
        // Stopwatch mode never permits Strict mode (prevents infinite lockout).
        val effectiveStrict = if (current.config.mode == FocusMode.STOPWATCH) {
            false
        } else {
            prevUltra.strictMode || requestedUltra.strictMode
        }
        val effectiveBlockHome = if (effectiveStrict && prevUltra.blockHomeScreen) {
            true
        } else {
            requestedUltra.blockHomeScreen
        }
        val effectiveYoutubeStudyMode = when {
            prevUltra.strictMode && prevUltra.youtubeStudyMode -> true
            prevUltra.strictMode && !prevUltra.youtubeStudyMode -> false
            else -> requestedUltra.youtubeStudyMode
        }
        val safeUltra = requestedUltra.copy(
            strictMode = effectiveStrict,
            uninstallProtection = if (effectiveStrict) true else requestedUltra.uninstallProtection,
            blockHomeScreen = effectiveBlockHome,
            youtubeStudyMode = effectiveYoutubeStudyMode
        )
        val studyYtConsistent = safeUltra.blockHomeScreen && safeUltra.youtubeStudyMode
        val nextBlocked = if (studyYtConsistent) {
            current.config.blockedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
        } else {
            current.config.blockedPackages
        }
        val nextAllowedStudy = when {
            studyYtConsistent ->
                current.config.allowedStudyPackages + ShortsDetectionRules.YOUTUBE_PACKAGE
            prevUltra.youtubeStudyMode && !safeUltra.youtubeStudyMode && safeUltra.blockHomeScreen ->
                current.config.allowedStudyPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
            else ->
                current.config.allowedStudyPackages
        }
        if (safeUltra == prevUltra &&
            nextBlocked == current.config.blockedPackages &&
            nextAllowedStudy == current.config.allowedStudyPackages
        ) {
            return current
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)

        val reconciledClock = FocusSessionEngine.reconcileClock(current.clockState, nowElapsed, bootCount)
        val rawLivePhaseElapsed = FocusSessionEngine.computePhaseElapsedMs(reconciledClock, nowElapsed, bootCount)
        val livePhaseElapsed = computeClampedPhaseElapsed(current, rawLivePhaseElapsed)
        val deltaSinceLastTick = if (!current.isBreakActive && !current.isPaused) {
            (livePhaseElapsed - current.phaseElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val liveTotalFocusElapsed = current.totalFocusElapsedMs + deltaSinceLastTick

        val unpauseForStrict = safeUltra.strictMode && current.isPaused
        val nextClock = if (unpauseForStrict) {
            reconciledClock.copy(
                phaseStartElapsedMs = nowElapsed,
                accumulatedPhaseElapsedMs = livePhaseElapsed,
                bootCountAtStart = bootCount,
                lastCheckpointElapsedMs = nowElapsed,
                isPaused = false
            )
        } else {
            reconciledClock.copy(lastCheckpointElapsedMs = nowElapsed)
        }

        val updated = current.copy(
            isPaused = if (unpauseForStrict) false else current.isPaused,
            phaseElapsedMs = livePhaseElapsed,
            totalFocusElapsedMs = liveTotalFocusElapsed,
            config = current.config.copy(
                blockedPackages = nextBlocked,
                allowedStudyPackages = nextAllowedStudy,
                ultraFocus = safeUltra
            ),
            clockState = nextClock
        )
        val remainingMs = computeTotalEstimatedRemainingMs(
            state = updated,
            minDurationMs = 0L,
            rawPhaseElapsedOverride = rawLivePhaseElapsed
        )
        if (current.config.mode != FocusMode.STOPWATCH &&
            !current.isBreakActive &&
            remainingMs <= 0L
        ) {
            val completedRounds = if (current.config.mode == FocusMode.POMODORO &&
                current.pomodoroPhase == PomodoroPhase.FOCUS &&
                current.currentRound >= current.config.pomodoroTotalRounds
            ) {
                maxOf(current.completedFocusRounds, current.config.pomodoroTotalRounds)
            } else {
                current.completedFocusRounds
            }
            finishLocked(
                updated.copy(completedFocusRounds = completedRounds),
                completedNaturally = true
            )
            return null
        }

        _runtimeState.value = updated
        withContext(Dispatchers.IO) {
            saveRunningLocked(updated)
            lastCheckpointSaveElapsedMs = nowElapsed

            val needsLockEntity = safeUltra.strictMode ||
                safeUltra.uninstallProtection ||
                safeUltra.blockHomeScreen
            if (needsLockEntity && remainingMs > 0L) {
                val lockInstanceId = if (activeLockInstanceId != null && activeLockStartWallMs == updated.startWallMs) {
                    activeLockInstanceId!!
                } else {
                    generatePolicyInstanceId(updated.sessionId, updated.startWallMs)
                }
                val lockEntity = StrictLockStateEntity(
                    lockId = STRICT_LOCK_ID,
                    sourceType = "FOCUS_SESSION",
                    sourceId = updated.sessionId.toString(),
                    startWallMs = updated.startWallMs,
                    startElapsedRealtimeMs = nowElapsed,
                    durationMs = remainingMs,
                    bootCountAtStart = bootCount,
                    accumulatedPreRebootMs = 0L,
                    hideHomeScreen = safeUltra.blockHomeScreen,
                    blockSplitScreen = safeUltra.strictMode,
                    blockFloatingWindow = safeUltra.strictMode,
                    uninstallProtected = safeUltra.uninstallProtection
                )
                val persisted = lockRepository.upsertValidatedLock(
                    entity = lockEntity,
                    instanceId = lockInstanceId,
                    nowElapsedMs = nowElapsed,
                    nowWallMs = nowWall
                )
                if (persisted) {
                    activeLockInstanceId = lockInstanceId
                    activeLockStartWallMs = updated.startWallMs
                } else {
                    _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
                }
            } else {
                val lockInstance = activeLockInstanceId
                    ?: FocusCheckpointStore.legacyInstanceId(updated.sessionId, updated.startWallMs)
                val removed = lockRepository.terminateLockOwner(
                    owner = LockOwnerKey(STRICT_LOCK_ID, "FOCUS_SESSION", updated.sessionId.toString()),
                    instanceId = lockInstance,
                    expectedStartWallMs = updated.startWallMs,
                    reason = LockTerminalReason.POLICY_REMOVED,
                    terminalWallMs = nowWall,
                    deleteRoomRow = true
                )
                activeLockInstanceId = null
                activeLockStartWallMs = null
                if (!removed) {
                    _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
                }
            }

            if (safeUltra.blockNotifications && !prevUltra.blockNotifications) {
                FocusDndManager.enableFocusDnd(appContext)
            } else if (!safeUltra.blockNotifications && prevUltra.blockNotifications) {
                if (!ScheduleAlarmManager.isScheduleNotificationBlockingActive(appContext)) {
                    FocusDndManager.disableFocusDnd(appContext)
                }
            }

            if (safeUltra.youtubeStudyMode != prevUltra.youtubeStudyMode) {
                val ytDurationMs = if (updated.phaseTargetMs > 0L) remainingMs else 4 * 3_600_000L
                if (!safeUltra.youtubeStudyMode || ytDurationMs > 0L) {
                    syncYoutubeDetoxTimerForFocus(
                        enable = safeUltra.youtubeStudyMode,
                        durationMs = ytDurationMs,
                        nowElapsed = nowElapsed,
                        bootCount = bootCount
                    )
                }
            }

            db.focusSessionDao().getById(updated.sessionId)?.let { entity ->
                db.focusSessionDao().update(entity.copy(isStrictMode = safeUltra.strictMode))
            }
        }

        return updated
    }

    suspend fun stopSession(completedNaturally: Boolean) = mutex.withLock {
        ensureRestoredLocked()
        val current = _runtimeState.value ?: return@withLock
        if (!completedNaturally && !current.canQuitEarly) return@withLock
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val livePhaseElapsed = computeClampedPhaseElapsed(
            current,
            FocusSessionEngine.computePhaseElapsedMs(current.clockState, nowElapsed, bootCount)
        )
        val delta = if (!current.isBreakActive) (livePhaseElapsed - current.phaseElapsedMs).coerceAtLeast(0L) else 0L
        val finalFocusTotal = current.totalFocusElapsedMs + delta
        finishLocked(current.copy(totalFocusElapsedMs = finalFocusTotal), completedNaturally)
    }

    private suspend fun finalizeRoomSessionLocked(pending: PendingFocusFinish): FinalizeResult {
        val state = pending.finalState
        val dao = db.focusSessionDao()
        val existing = dao.getById(state.sessionId)
        if (existing == null) {
            return if (pending.kind == FocusFinishKind.DISCARD) {
                FinalizeResult.ALREADY_FINALIZED
            } else {
                FinalizeResult.INCONSISTENT
            }
        }
        if (existing.startWallMs != state.startWallMs) {
            return FinalizeResult.STALE_OWNER
        }
        if (existing.status != FocusSessionStatus.RUNNING) {
            return if (
                pending.kind == FocusFinishKind.PERSIST &&
                existing.status == pending.terminalStatus &&
                existing.actualDurationMs == state.totalFocusElapsedMs &&
                existing.endWallMs == pending.endWallMs
            ) {
                FinalizeResult.ALREADY_FINALIZED
            } else {
                FinalizeResult.INCONSISTENT
            }
        }

        return when (pending.kind) {
            FocusFinishKind.DISCARD -> {
                val affected = dao.discardIfRunning(
                    id = state.sessionId,
                    expectedStartWallMs = state.startWallMs
                )
                if (affected == 1) FinalizeResult.APPLIED else FinalizeResult.INCONSISTENT
            }
            FocusFinishKind.PERSIST -> {
                val terminalStatus = pending.terminalStatus ?: return FinalizeResult.INCONSISTENT
                if (terminalStatus == FocusSessionStatus.RUNNING) {
                    return FinalizeResult.INCONSISTENT
                }
                val targetMs = when (state.config.mode) {
                    FocusMode.TIMER -> state.config.timerDurationMs
                    FocusMode.POMODORO -> {
                        if (state.config.pomodoroFocusMs <= 0L ||
                            state.config.pomodoroTotalRounds !in 1..FocusCheckpointStore.MAX_POMODORO_ROUNDS
                        ) {
                            return FinalizeResult.INCONSISTENT
                        }
                        try {
                            Math.multiplyExact(
                                state.config.pomodoroFocusMs,
                                state.config.pomodoroTotalRounds.toLong()
                            )
                        } catch (_: ArithmeticException) {
                            return FinalizeResult.INCONSISTENT
                        }
                    }
                    FocusMode.STOPWATCH -> 0L
                }
                val affected = dao.finalizeIfRunning(
                    id = state.sessionId,
                    expectedStartWallMs = state.startWallMs,
                    tagId = state.config.tagId,
                    targetDurationMs = targetMs,
                    actualDurationMs = state.totalFocusElapsedMs,
                    pauseCount = state.pauseCount,
                    completedPomodoroRounds = state.completedFocusRounds,
                    isStrictMode = state.config.ultraFocus.strictMode,
                    terminalStatus = terminalStatus,
                    endWallMs = pending.endWallMs
                )
                if (affected == 1) FinalizeResult.APPLIED else FinalizeResult.INCONSISTENT
            }
        }
    }

    private suspend fun withdrawFocusLockRestrictionLocked(
        state: FocusRuntimeState,
        reason: LockTerminalReason,
        terminalWallMs: Long,
        lockInstanceId: String
    ): Boolean {
        val owner = LockOwnerKey(STRICT_LOCK_ID, "FOCUS_SESSION", state.sessionId.toString())
        val resolvedInstanceId = lockRepository.findActiveInstanceIdLocked(owner, state.startWallMs)
            ?: lockInstanceId
        return lockRepository.terminateLockOwnerLocked(
            owner = owner,
            instanceId = resolvedInstanceId,
            expectedStartWallMs = state.startWallMs,
            reason = reason,
            terminalWallMs = terminalWallMs,
            deleteRoomRow = false
        )
    }

    private suspend fun finishLocked(
        finalState: FocusRuntimeState,
        completedNaturally: Boolean
    ): FinishOutcome {
        // Step 1: Compute immutable final state, endWallMs, and outcome once.
        val endWallMs = System.currentTimeMillis()
        val outcome = FocusSessionEngine.evaluatePersistenceOnStop(
            mode = finalState.config.mode,
            totalFocusElapsedMs = finalState.totalFocusElapsedMs,
            completedNaturally = completedNaturally
        )
        val instanceId = activeInstanceId
            ?: FocusCheckpointStore.legacyInstanceId(finalState.sessionId, finalState.startWallMs)
        val pending = when (outcome) {
            SessionStopOutcome.DiscardShortSession -> PendingFocusFinish(
                instanceId = instanceId,
                finalState = finalState,
                endWallMs = endWallMs,
                completedNaturally = completedNaturally,
                kind = FocusFinishKind.DISCARD,
                terminalStatus = null
            )
            is SessionStopOutcome.PersistSession -> PendingFocusFinish(
                instanceId = instanceId,
                finalState = finalState,
                endWallMs = endWallMs,
                completedNaturally = completedNaturally,
                kind = FocusFinishKind.PERSIST,
                terminalStatus = outcome.status
            )
        }

        // Step 2: Suppress obsolete running UI immediately and persist checked FINISHING envelope.
        _runtimeState.value = null
        lastCheckpointSaveElapsedMs = 0L
        if (completedNaturally) {
            focusJustExpired.set(true)
        }

        var checkpointSaveFailed = false
        return withContext(Dispatchers.IO) {
            try {
                checkpointStore.saveFinishing(pending)
            } catch (_: FocusCheckpointPersistenceException) {
                checkpointSaveFailed = true
                _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
            }
            completePendingFinishSteps3To6Locked(pending, checkpointSaveFailed)
        }
    }

    private suspend fun completePendingFinishSteps3To6Locked(
        pending: PendingFocusFinish,
        checkpointSaveFailed: Boolean = false
    ): FinishOutcome {
        val finalState = pending.finalState
        val lockReason = if (pending.completedNaturally) {
            LockTerminalReason.COMPLETED
        } else {
            LockTerminalReason.CANCELLED
        }
        val lockInstanceId = activeLockInstanceId ?: pending.instanceId

        // Step 4 goalMinutes read strictly OUTSIDE Room transaction and lock coordinator.
        val configuredGoalMinutes = runCatching {
            prefsRepo.userPreferences.first().dailyFocusGoalMinutes
        }.getOrDefault(480)

        var lockWithdrawFailed = false
        val finalizeResult = StrictLockMutationCoordinator.serialized {
            // Step 3: Withdraw active DE/fast-path restriction with durable terminal evidence.
            val withdrawn = withdrawFocusLockRestrictionLocked(
                state = finalState,
                reason = lockReason,
                terminalWallMs = pending.endWallMs,
                lockInstanceId = lockInstanceId
            )
            if (!withdrawn) {
                lockWithdrawFailed = true
            }

            // Step 4: Finalize Room atomically inside the same serialization boundary.
            db.withTransaction {
                val result = finalizeRoomSessionLocked(pending)
                db.strictLockStateDao().deleteIfOwnerMatches(
                    lockId = STRICT_LOCK_ID,
                    sourceType = "FOCUS_SESSION",
                    sourceId = finalState.sessionId.toString(),
                    startWallMs = finalState.startWallMs
                )
                if (
                    pending.kind == FocusFinishKind.PERSIST &&
                    result == FinalizeResult.APPLIED &&
                    pending.terminalStatus == FocusSessionStatus.COMPLETED
                ) {
                    val persisted = db.focusSessionDao().getById(finalState.sessionId)
                    val day = persisted?.dayKey?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    if (day != null) {
                        updateStreakForDayInTransaction(day, configuredGoalMinutes)
                    }
                }
                result
            }
        }

        // Step 5: Clear checkpoint only on APPLIED or ALREADY_FINALIZED; preserve evidence otherwise.
        activeInstanceId = null
        activeLockInstanceId = null
        activeLockStartWallMs = null
        var checkpointClearFailed = false
        if (finalizeResult == FinalizeResult.APPLIED || finalizeResult == FinalizeResult.ALREADY_FINALIZED) {
            try {
                checkpointStore.clearIfInstanceMatches(pending.instanceId)
                if (checkpointSaveFailed || lockWithdrawFailed) {
                    _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
                }
            } catch (_: FocusCheckpointPersistenceException) {
                checkpointClearFailed = true
                _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
            }
        } else {
            _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
        }

        // Step 6: Best-effort side effects.
        runCatching {
            if (pending.completedNaturally && finalState.config.mode != FocusMode.STOPWATCH) {
                FocusChimePlayer.playShortChime(appContext)
            }
        }
        runCatching {
            if (finalState.config.ultraFocus.blockNotifications &&
                !ScheduleAlarmManager.isScheduleNotificationBlockingActive(appContext)
            ) {
                FocusDndManager.disableFocusDnd(appContext)
            }
        }
        runCatching {
            if (finalState.config.ultraFocus.youtubeStudyMode) {
                syncYoutubeDetoxTimerForFocus(
                    enable = false,
                    durationMs = 0L,
                    nowElapsed = SystemClock.elapsedRealtime(),
                    bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
                )
            }
        }
        runCatching {
            GemVaultWidgetUpdater.requestUpdateAll(appContext)
        }
        return FinishOutcome(
            result = finalizeResult,
            checkpointSaveFailed = checkpointSaveFailed,
            checkpointClearFailed = checkpointClearFailed
        )
    }

    private suspend fun applySideEffectsOnStart(
        state: FocusRuntimeState,
        nowWall: Long,
        nowElapsed: Long,
        bootCount: Int
    ) {
        val ultra = state.config.ultraFocus
        val estimatedTotalMs = computeTotalEstimatedRemainingMs(state)
        val needsLockEntity = ultra.strictMode ||
            ultra.uninstallProtection ||
            ultra.blockHomeScreen
        if (needsLockEntity) {
            val lockInstanceId = generatePolicyInstanceId(state.sessionId, nowWall)
            val lockEntity = StrictLockStateEntity(
                lockId = STRICT_LOCK_ID,
                sourceType = "FOCUS_SESSION",
                sourceId = state.sessionId.toString(),
                startWallMs = nowWall,
                startElapsedRealtimeMs = nowElapsed,
                durationMs = estimatedTotalMs,
                bootCountAtStart = bootCount,
                accumulatedPreRebootMs = 0L,
                hideHomeScreen = ultra.blockHomeScreen,
                blockSplitScreen = ultra.strictMode,
                blockFloatingWindow = ultra.strictMode,
                uninstallProtected = ultra.uninstallProtection
            )
            val persisted = lockRepository.upsertValidatedLock(
                entity = lockEntity,
                instanceId = lockInstanceId,
                nowElapsedMs = nowElapsed,
                nowWallMs = nowWall
            )
            if (persisted) {
                activeLockInstanceId = lockInstanceId
                activeLockStartWallMs = nowWall
            } else {
                _recoveryState.value = FocusRecoveryState.REPAIR_PENDING
            }
        }

        if (ultra.blockNotifications) {
            FocusDndManager.enableFocusDnd(appContext)
        }

        if (ultra.youtubeStudyMode) {
            val durationMs = if (state.phaseTargetMs > 0L) estimatedTotalMs else 4 * 3_600_000L
            syncYoutubeDetoxTimerForFocus(
                enable = true,
                durationMs = durationMs,
                nowElapsed = nowElapsed,
                bootCount = bootCount
            )
        }
    }

    internal fun closeForTest() {
        runCatching { scope.cancel() }
    }

    private fun computeClampedPhaseElapsed(state: FocusRuntimeState, rawElapsed: Long): Long =
        if (state.phaseTargetMs > 0L) minOf(rawElapsed, state.phaseTargetMs) else rawElapsed

    private fun computeTotalEstimatedRemainingMs(
        state: FocusRuntimeState,
        minDurationMs: Long = 60_000L,
        rawPhaseElapsedOverride: Long? = null
    ): Long {
        if (state.config.mode == FocusMode.STOPWATCH && !state.isOnManualBreak) {
            return 24 * 3_600_000L
        }
        val effectiveElapsed = rawPhaseElapsedOverride ?: state.phaseElapsedMs
        val currentRemaining = (state.phaseTargetMs - effectiveElapsed).coerceAtLeast(0L)
        if (state.config.mode != FocusMode.POMODORO) {
            return if (minDurationMs > 0L) currentRemaining.coerceAtLeast(minDurationMs) else currentRemaining
        }
        var total = currentRemaining
        var overshoot = (effectiveElapsed - state.phaseTargetMs).coerceAtLeast(0L)
        var round = state.currentRound
        var phase = state.pomodoroPhase
        val maxIterations = state.config.pomodoroTotalRounds.coerceAtLeast(1) * 2 + 2
        for (i in 0 until maxIterations) {
            when (val next = FocusSessionEngine.stepPomodoroTransition(round, phase, state.config)) {
                is PomodoroTransitionResult.SessionCompleted -> break
                is PomodoroTransitionResult.NextPhase -> {
                    val phaseRemaining = (next.nextTargetMs - overshoot).coerceAtLeast(0L)
                    overshoot = (overshoot - next.nextTargetMs).coerceAtLeast(0L)
                    total += phaseRemaining
                    round = next.nextRound
                    phase = next.nextPhase
                }
            }
        }
        return if (minDurationMs > 0L) total.coerceAtLeast(minDurationMs) else total
    }

    private fun syncYoutubeDetoxTimerForFocus(
        enable: Boolean,
        durationMs: Long,
        nowElapsed: Long,
        bootCount: Int
    ) {
        val detoxPrefs = appContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val storage = DetoxTimerManager.SharedPrefsStorage(detoxPrefs)
        if (enable) {
            val existing = DetoxTimerManager.reconcileTimer(
                storage = storage,
                platform = DetoxTimerManager.Platform.YOUTUBE,
                currentElapsed = nowElapsed,
                bootCount = bootCount,
                persistCheckpoint = false
            )
            if (!existing.isActive) {
                detoxPrefs.edit().putBoolean(PREF_FOCUS_OWNS_YT_DETOX, true).apply()
                DetoxTimerManager.startTimer(
                    storage = storage,
                    platform = DetoxTimerManager.Platform.YOUTUBE,
                    durationMillis = durationMs,
                    currentElapsed = nowElapsed,
                    bootCount = bootCount
                )
            } else {
                // Keep pre-existing user-started YouTube Detox timer untouched on stop.
                detoxPrefs.edit().putBoolean(PREF_FOCUS_OWNS_YT_DETOX, false).apply()
            }
        } else {
            val ownsTimer = detoxPrefs.getBoolean(PREF_FOCUS_OWNS_YT_DETOX, false)
            detoxPrefs.edit().remove(PREF_FOCUS_OWNS_YT_DETOX).apply()
            if (ownsTimer) {
                DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            }
        }
    }

    suspend fun updateTodayStreakRecord() {
        updateStreakRecordForDay(LocalDate.now().toString())
    }

    suspend fun updateStreakRecordForDay(dayKey: String) {
        val targetDate = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return
        val configuredGoalMinutes = prefsRepo.userPreferences.first().dailyFocusGoalMinutes
        db.withTransaction {
            updateStreakForDayInTransaction(targetDate, configuredGoalMinutes)
        }
    }

    private suspend fun updateStreakForDayInTransaction(
        targetDate: LocalDate,
        configuredGoalMinutes: Int,
        today: LocalDate = LocalDate.now()
    ) {
        val normalizedDayKey = targetDate.toString()
        val yesterdayKey = targetDate.minusDays(1).toString()
        val isHistoricalDay = targetDate != today

        val totalFocusedMs = db.focusSessionDao().getTotalFocusedMsForDay(normalizedDayKey)
        val focusedMinutes = (totalFocusedMs / 60_000L).toInt()
        val streakDao = db.streakRecordDao()
        val existing = streakDao.getByDay(normalizedDayKey)
        val effectiveGoalMinutes = if (isHistoricalDay && existing != null) {
            existing.dailyGoalMinutes
        } else {
            configuredGoalMinutes
        }
        val goalMet = focusedMinutes >= effectiveGoalMinutes
        val yesterday = streakDao.getByDay(yesterdayKey)
        val baseStreak = StreakCalculator.computeBaseStreak(yesterday)
        val activeCredit = goalMet ||
            (existing?.freezeUsed == true) ||
            (existing?.repaired == true)
        val newStreak = if (activeCredit) baseStreak + 1 else baseStreak

        streakDao.insertIfAbsent(
            StreakRecordEntity(
                dayKey = normalizedDayKey,
                dailyGoalMinutes = effectiveGoalMinutes,
                currentStreakCount = baseStreak
            )
        )
        check(
            streakDao.updateFocusDerivedFields(
                dayKey = normalizedDayKey,
                focusMinutesLogged = focusedMinutes,
                dailyGoalMinutes = effectiveGoalMinutes,
                goalMet = goalMet,
                currentStreakCount = newStreak
            ) == 1
        ) {
            "Expected streak record row for $normalizedDayKey to exist after insertIfAbsent"
        }
    }

    fun reconcileExpirationIfNeeded() {
        val current = _runtimeState.value ?: return
        if (current.isPaused || current.phaseTargetMs <= 0L) return
        val liveElapsed = FocusSessionEngine.computePhaseElapsedMs(
            current.clockState,
            SystemClock.elapsedRealtime(),
            DetoxTimerManager.getCurrentBootCount(appContext)
        )
        if (liveElapsed >= current.phaseTargetMs) {
            scope.launch { tick() }
        }
    }

    fun launchSaveBlockedPackages(packages: Set<String>) {
        scope.launch {
            val sanitized = packages
                .filterNot { AppCategoryClassifier.isAlwaysAllowed(it, db.appCategoryDao().getByPackage(it)) }
                .toSet()
            prefsRepo.setFocusBlockedPackages(sanitized)
        }
    }

    companion object {
        private const val STRICT_LOCK_ID = "active_focus_session"
        private const val PREF_STRICT_BLOCK_UNINSTALL = "pref_strict_block_uninstall"
        private const val PREF_FOCUS_OWNS_YT_DETOX = "pref_focus_owns_yt_detox"
        private const val CHECKPOINT_SAVE_INTERVAL_MS = 5_000L
        private const val GEMINI_PACKAGE = "com.google.android.apps.bard"
        private const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"

        @Volatile
        private var INSTANCE: FocusEngineCoordinator? = null

        fun getInstance(context: Context): FocusEngineCoordinator {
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
                    if (locked != null && locked.appContext !== appCtx) {
                        runCatching { locked.scope.cancel() }
                    }
                    FocusEngineCoordinator(appCtx).also { INSTANCE = it }
                }
            }
        }

        internal fun resetForTest() {
            synchronized(this) {
                runCatching { INSTANCE?.scope?.cancel() }
                INSTANCE = null
                StrictLockRecoveryRepository.resetForTest()
            }
        }

        internal fun createForTest(
            context: Context,
            database: GemVaultDatabase,
            checkpointStore: FocusCheckpointStore,
            lockRepository: StrictLockRecoveryRepository? = null,
            autoRestoreOnInit: Boolean = false
        ): FocusEngineCoordinator = FocusEngineCoordinator(
            context = context,
            databaseOverride = database,
            checkpointStoreOverride = checkpointStore,
            lockRepositoryOverride = lockRepository,
            autoRestoreOnInit = autoRestoreOnInit
        )

        fun isPackageBlockedByActiveFocus(
            runtime: FocusRuntimeState?,
            packageName: String,
            isAlwaysAllowed: Boolean,
            rules: ExternalDetectionRules = ExternalDetectionRules()
        ): Boolean {
            if (runtime == null || runtime.isBreakActive || isAlwaysAllowed) return false
            if (runtime.config.ultraFocus.blockHomeScreen) {
                if (!ShortsDetectionRules.isPackageInstaller(packageName) &&
                    ShortsDetectionRules.isSettingsPackage(packageName, rules)
                ) {
                    return false
                }
                val ytStudyAllowed = runtime.config.ultraFocus.youtubeStudyMode &&
                    packageName == ShortsDetectionRules.YOUTUBE_PACKAGE &&
                    packageName !in runtime.config.blockedPackages
                if (ytStudyAllowed) return false
                // Launching Gemini runs its UI inside com.google.android.googlequicksearchbox.
                if (packageName == GOOGLE_APP_PACKAGE &&
                    GEMINI_PACKAGE in runtime.config.allowedStudyPackages
                ) {
                    return false
                }
                return packageName !in runtime.config.allowedStudyPackages
            }
            return packageName in runtime.config.blockedPackages
        }

        fun setStrictBlockUninstallFlag(context: Context, enabled: Boolean) {
            val prefs = context.applicationContext.getSharedPreferences(
                DetoxTimerManager.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            prefs.edit().putBoolean(PREF_STRICT_BLOCK_UNINSTALL, enabled).apply()
        }

        fun isStrictBlockUninstallFlagEnabled(context: Context): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(
                DetoxTimerManager.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            return prefs.getBoolean(PREF_STRICT_BLOCK_UNINSTALL, false)
        }

        fun isFocusOwnedYoutubeDetox(context: Context): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(
                DetoxTimerManager.PREFS_NAME,
                Context.MODE_PRIVATE
            )
            return prefs.getBoolean(PREF_FOCUS_OWNS_YT_DETOX, false)
        }

        fun releaseDeviceAdminIfIdle(context: Context): Boolean {
            val appContext = context.applicationContext
            val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(appContext, AppDeviceAdminReceiver::class.java)
            if (!dpm.isAdminActive(admin)) return false

            if (isStrictBlockUninstallFlagEnabled(appContext)) {
                return false
            }

            val prefs = appContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
            val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
            val elapsed = SystemClock.elapsedRealtime()
            val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
            val ytActive = DetoxTimerManager.reconcileTimer(
                storage, DetoxTimerManager.Platform.YOUTUBE, elapsed, bootCount, persistCheckpoint = false
            ).isActive
            val igActive = DetoxTimerManager.reconcileTimer(
                storage, DetoxTimerManager.Platform.INSTAGRAM, elapsed, bootCount, persistCheckpoint = false
            ).isActive

            if (ytActive || igActive || DirectBootLockStore.hasActiveStrictLock(appContext)) {
                return false
            }

            runCatching { dpm.removeActiveAdmin(admin) }
            return !dpm.isAdminActive(admin)
        }
    }
}
