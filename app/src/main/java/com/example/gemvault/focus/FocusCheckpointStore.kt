package com.example.gemvault.focus

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import java.io.IOException

enum class FocusCheckpointPhase {
    RUNNING,
    FINISHING
}

enum class FocusFinishKind {
    DISCARD,
    PERSIST
}

data class PendingFocusFinish(
    val instanceId: String,
    val finalState: FocusRuntimeState,
    val endWallMs: Long,
    val completedNaturally: Boolean,
    val kind: FocusFinishKind,
    val terminalStatus: FocusSessionStatus?
)

sealed interface FocusCheckpointRead {
    data object Missing : FocusCheckpointRead
    data class Running(val instanceId: String, val state: FocusRuntimeState) : FocusCheckpointRead
    data class Finishing(val pending: PendingFocusFinish) : FocusCheckpointRead
    data class Corrupt(val reason: String) : FocusCheckpointRead
    data class UnsupportedVersion(val version: Int) : FocusCheckpointRead
}

class FocusCheckpointPersistenceException(message: String) : IOException(message)

/**
 * Persists active and finishing focus timer checkpoints and config across process restarts /
 * Recents swipes using monotonic [android.os.SystemClock.elapsedRealtime] and boot count guards.
 */
class FocusCheckpointStore internal constructor(
    private val prefs: SharedPreferences
) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    @SuppressLint("ApplySharedPref")
    private fun commitChecked(operation: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs.edit()
        editor.operation()
        if (!editor.commit()) {
            throw FocusCheckpointPersistenceException("Focus checkpoint commit failed")
        }
    }

    private fun SharedPreferences.Editor.putState(state: FocusRuntimeState) {
        putLong(KEY_SESSION_ID, state.sessionId)
        putString(KEY_MODE, state.config.mode.name)
        putLong(KEY_TIMER_DURATION_MS, state.config.timerDurationMs)
        putInt(KEY_MAX_BREAKS, state.config.maxBreaksAllowed)
        putLong(KEY_MANUAL_BREAK_CONFIG_MS, state.config.manualBreakDurationMs)
        putLong(KEY_POMO_FOCUS_MS, state.config.pomodoroFocusMs)
        putLong(KEY_POMO_SHORT_MS, state.config.pomodoroShortBreakMs)
        putLong(KEY_POMO_LONG_MS, state.config.pomodoroLongBreakMs)
        putInt(KEY_POMO_ROUNDS, state.config.pomodoroTotalRounds)
        putLong(KEY_TAG_ID, state.config.tagId)
        putString(KEY_TAG_NAME, state.config.tagName)
        putStringSet(KEY_BLOCKED_PACKAGES, HashSet(state.config.blockedPackages))
        putStringSet(KEY_ALLOWED_STUDY_PACKAGES, HashSet(state.config.allowedStudyPackages))

        putBoolean(KEY_ULTRA_STRICT, state.config.ultraFocus.strictMode)
        putBoolean(KEY_ULTRA_YT, state.config.ultraFocus.youtubeStudyMode)
        putBoolean(KEY_ULTRA_UNINSTALL, state.config.ultraFocus.uninstallProtection)
        putBoolean(KEY_ULTRA_DND, state.config.ultraFocus.blockNotifications)
        putBoolean(KEY_ULTRA_HOME, state.config.ultraFocus.blockHomeScreen)

        putString(KEY_POMO_PHASE, state.pomodoroPhase.name)
        putInt(KEY_CURRENT_ROUND, state.currentRound)
        putInt(KEY_COMPLETED_ROUNDS, state.completedFocusRounds)
        putBoolean(KEY_IS_MANUAL_BREAK, state.isOnManualBreak)
        putLong(KEY_MANUAL_BREAK_MS, state.manualBreakTargetMs)
        putInt(KEY_BREAKS_TAKEN, state.breaksTaken)
        putBoolean(KEY_IS_PAUSED, state.isPaused)
        putInt(KEY_PAUSE_COUNT, state.pauseCount)
        putLong(KEY_PHASE_TARGET_MS, state.phaseTargetMs)
        putLong(KEY_PHASE_ELAPSED_MS, state.phaseElapsedMs)
        putLong(KEY_TOTAL_FOCUS_ELAPSED_MS, state.totalFocusElapsedMs)
        putLong(KEY_START_WALL_MS, state.startWallMs)

        putLong(KEY_CLOCK_START_ELAPSED, state.clockState.phaseStartElapsedMs)
        putLong(KEY_CLOCK_ACCUM_ELAPSED, state.clockState.accumulatedPhaseElapsedMs)
        putInt(KEY_CLOCK_BOOT_COUNT, state.clockState.bootCountAtStart)
        putLong(KEY_CLOCK_LAST_CHECKPOINT, state.clockState.lastCheckpointElapsedMs)
    }

    fun saveRunning(instanceId: String, state: FocusRuntimeState) {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(state.sessionId > 0L) { "sessionId must be positive" }
        require(state.startWallMs > 0L) { "startWallMs must be positive" }
        require(!(state.config.mode == FocusMode.STOPWATCH && state.config.ultraFocus.strictMode)) {
            "STOPWATCH mode cannot use strictMode"
        }
        commitChecked {
            clear()
            putInt(KEY_VERSION, CURRENT_VERSION)
            putString(KEY_RECORD_PHASE, FocusCheckpointPhase.RUNNING.name)
            putString(KEY_INSTANCE_ID, instanceId)
            putBoolean(KEY_HAS_ACTIVE, true)
            putState(state)
        }
    }

    fun saveFinishing(pending: PendingFocusFinish) {
        require(pending.instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(pending.finalState.sessionId > 0L) { "sessionId must be positive" }
        require(pending.finalState.startWallMs > 0L) { "startWallMs must be positive" }
        require(pending.endWallMs > 0L) { "endWallMs must be positive" }
        when (pending.kind) {
            FocusFinishKind.DISCARD -> require(pending.terminalStatus == null) {
                "DISCARD finish must have null terminalStatus"
            }
            FocusFinishKind.PERSIST -> require(
                pending.terminalStatus != null && pending.terminalStatus != FocusSessionStatus.RUNNING
            ) {
                "PERSIST finish must have a terminal non-RUNNING status"
            }
        }
        commitChecked {
            clear()
            putInt(KEY_VERSION, CURRENT_VERSION)
            putString(KEY_RECORD_PHASE, FocusCheckpointPhase.FINISHING.name)
            putString(KEY_INSTANCE_ID, pending.instanceId)
            putBoolean(KEY_HAS_ACTIVE, false)
            putState(pending.finalState)
            putLong(KEY_FINISH_END_WALL_MS, pending.endWallMs)
            putBoolean(KEY_FINISH_NATURAL, pending.completedNaturally)
            putString(KEY_FINISH_KIND, pending.kind.name)
            if (pending.terminalStatus != null) {
                putString(KEY_FINISH_STATUS, pending.terminalStatus.name)
            }
        }
    }

    fun read(): FocusCheckpointRead {
        val values = try {
            prefs.all
        } catch (e: RuntimeException) {
            return FocusCheckpointRead.Corrupt("Failed to read preferences: ${e.message}")
        }
        if (values.isEmpty()) return FocusCheckpointRead.Missing

        val version = if (KEY_VERSION in values) {
            val rawVersion = values[KEY_VERSION]
            if (rawVersion !is Int) {
                return FocusCheckpointRead.Corrupt("checkpoint_version is not an Int")
            }
            rawVersion
        } else {
            LEGACY_VERSION
        }

        return try {
            when (version) {
                LEGACY_VERSION -> readLegacyCheckpoint(values)
                CURRENT_VERSION -> readVersionTwoCheckpoint(values)
                else -> FocusCheckpointRead.UnsupportedVersion(version)
            }
        } catch (e: ClassCastException) {
            FocusCheckpointRead.Corrupt("Invalid preference type: ${e.message}")
        } catch (e: IllegalArgumentException) {
            FocusCheckpointRead.Corrupt(e.message ?: "Invalid checkpoint value")
        }
    }

    fun clearChecked() {
        commitChecked { clear() }
    }

    fun clearIfInstanceMatches(expectedInstanceId: String): Boolean {
        if (expectedInstanceId.isBlank()) return false
        val values = prefs.all
        if (values.isEmpty()) return false
        val currentInstanceId = resolveInstanceId(values) ?: return false
        if (currentInstanceId != expectedInstanceId) return false
        clearChecked()
        return true
    }

    // Legacy compatibility wrappers retained solely for B2.3 compilation; removed in B2.4.
    fun save(state: FocusRuntimeState) {
        saveRunning(legacyInstanceId(state.sessionId, state.startWallMs), state)
    }

    fun load(): FocusRuntimeState? = when (val read = read()) {
        is FocusCheckpointRead.Running -> read.state
        else -> null
    }

    fun clear() {
        clearChecked()
    }

    private fun resolveInstanceId(values: Map<String, *>): String? {
        val version = if (KEY_VERSION in values) {
            values[KEY_VERSION] as? Int ?: return null
        } else {
            LEGACY_VERSION
        }
        return when (version) {
            LEGACY_VERSION -> {
                if (values[KEY_HAS_ACTIVE] != true) return null
                val sessionId = values[KEY_SESSION_ID] as? Long ?: return null
                val startWallMs = values[KEY_START_WALL_MS] as? Long ?: return null
                if (sessionId <= 0L || startWallMs <= 0L) return null
                legacyInstanceId(sessionId, startWallMs)
            }
            CURRENT_VERSION -> (values[KEY_INSTANCE_ID] as? String)?.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    private fun readLegacyCheckpoint(values: Map<String, *>): FocusCheckpointRead {
        val hasActive = requireBoolean(values, KEY_HAS_ACTIVE)
        if (!hasActive) return FocusCheckpointRead.Missing
        val state = decodeState(values)
        return FocusCheckpointRead.Running(
            instanceId = legacyInstanceId(state.sessionId, state.startWallMs),
            state = state
        )
    }

    private fun readVersionTwoCheckpoint(values: Map<String, *>): FocusCheckpointRead {
        // Inspect record phase BEFORE interpreting KEY_HAS_ACTIVE.
        val phaseRaw = requireString(values, KEY_RECORD_PHASE)
        val phase = FocusCheckpointPhase.valueOf(phaseRaw)
        val instanceId = requireString(values, KEY_INSTANCE_ID)
        require(instanceId.isNotBlank()) { "checkpoint_instance_id must not be blank" }
        val hasActive = requireBoolean(values, KEY_HAS_ACTIVE)

        return when (phase) {
            FocusCheckpointPhase.RUNNING -> {
                require(hasActive) { "RUNNING checkpoint must have has_active=true" }
                val state = decodeState(values)
                FocusCheckpointRead.Running(instanceId = instanceId, state = state)
            }
            FocusCheckpointPhase.FINISHING -> {
                require(!hasActive) { "FINISHING checkpoint must have has_active=false" }
                val finalState = decodeState(values)
                val endWallMs = requireLong(values, KEY_FINISH_END_WALL_MS)
                require(endWallMs > 0L) { "finish_end_wall_ms must be positive" }
                val completedNaturally = requireBoolean(values, KEY_FINISH_NATURAL)
                val kind = FocusFinishKind.valueOf(requireString(values, KEY_FINISH_KIND))
                val statusRaw = values[KEY_FINISH_STATUS]
                val terminalStatus = when (kind) {
                    FocusFinishKind.DISCARD -> {
                        require(statusRaw == null) { "DISCARD finish must not persist finish_status" }
                        null
                    }
                    FocusFinishKind.PERSIST -> {
                        val name = statusRaw as? String
                            ?: throw IllegalArgumentException("PERSIST finish requires finish_status String")
                        val parsed = FocusSessionStatus.valueOf(name)
                        require(parsed != FocusSessionStatus.RUNNING) {
                            "PERSIST finish_status must be terminal, not RUNNING"
                        }
                        parsed
                    }
                }
                FocusCheckpointRead.Finishing(
                    PendingFocusFinish(
                        instanceId = instanceId,
                        finalState = finalState,
                        endWallMs = endWallMs,
                        completedNaturally = completedNaturally,
                        kind = kind,
                        terminalStatus = terminalStatus
                    )
                )
            }
        }
    }

    private fun decodeState(values: Map<String, *>): FocusRuntimeState {
        val sessionId = requireLong(values, KEY_SESSION_ID)
        require(sessionId > 0L) { "session_id must be positive" }
        val startWallMs = requireLong(values, KEY_START_WALL_MS)
        require(startWallMs > 0L) { "start_wall_ms must be positive" }

        val mode = FocusMode.valueOf(requireString(values, KEY_MODE))
        val pomoPhase = PomodoroPhase.valueOf(requireString(values, KEY_POMO_PHASE))

        val timerDurationMs = requireLong(values, KEY_TIMER_DURATION_MS)
        val maxBreaksAllowed = requireInt(values, KEY_MAX_BREAKS)
        val manualBreakConfigMs = requireLong(values, KEY_MANUAL_BREAK_CONFIG_MS)
        val pomodoroFocusMs = requireLong(values, KEY_POMO_FOCUS_MS)
        val pomodoroShortBreakMs = requireLong(values, KEY_POMO_SHORT_MS)
        val pomodoroLongBreakMs = requireLong(values, KEY_POMO_LONG_MS)
        val pomodoroTotalRounds = requireInt(values, KEY_POMO_ROUNDS)
        val tagId = requireLong(values, KEY_TAG_ID)
        val tagName = requireString(values, KEY_TAG_NAME)
        val blockedPackages = readStringSetOrEmpty(values, KEY_BLOCKED_PACKAGES)
        val allowedStudyPackages = readStringSetOrEmpty(values, KEY_ALLOWED_STUDY_PACKAGES)

        val ultraStrict = requireBoolean(values, KEY_ULTRA_STRICT)
        val ultraYt = requireBoolean(values, KEY_ULTRA_YT)
        val ultraUninstall = requireBoolean(values, KEY_ULTRA_UNINSTALL)
        val ultraDnd = requireBoolean(values, KEY_ULTRA_DND)
        val ultraHome = requireBoolean(values, KEY_ULTRA_HOME)

        val currentRound = requireInt(values, KEY_CURRENT_ROUND)
        val completedRounds = requireInt(values, KEY_COMPLETED_ROUNDS)
        val isOnManualBreak = requireBoolean(values, KEY_IS_MANUAL_BREAK)
        val manualBreakTargetMs = requireLong(values, KEY_MANUAL_BREAK_MS)
        val breaksTaken = requireInt(values, KEY_BREAKS_TAKEN)
        val isPaused = requireBoolean(values, KEY_IS_PAUSED)
        val pauseCount = requireInt(values, KEY_PAUSE_COUNT)
        val phaseTargetMs = requireLong(values, KEY_PHASE_TARGET_MS)
        val phaseElapsedMs = requireLong(values, KEY_PHASE_ELAPSED_MS)
        val totalFocusElapsedMs = requireLong(values, KEY_TOTAL_FOCUS_ELAPSED_MS)

        val clockStartElapsed = requireLong(values, KEY_CLOCK_START_ELAPSED)
        val clockAccumElapsed = requireLong(values, KEY_CLOCK_ACCUM_ELAPSED)
        val clockBootCount = requireInt(values, KEY_CLOCK_BOOT_COUNT)
        val clockLastCheckpoint = requireLong(values, KEY_CLOCK_LAST_CHECKPOINT)

        require(maxBreaksAllowed >= 0) { "max_breaks must be non-negative" }
        require(manualBreakConfigMs in 1L..MAX_CONFIG_DURATION_MS) { "manual_break_config_ms out of bounds" }
        require(manualBreakTargetMs in 1L..MAX_CONFIG_DURATION_MS) { "manual_break_ms out of bounds" }
        require(timerDurationMs in 0L..MAX_CONFIG_DURATION_MS) { "timer_duration_ms out of bounds" }
        require(pomodoroFocusMs in 0L..MAX_CONFIG_DURATION_MS) { "pomo_focus_ms out of bounds" }
        require(pomodoroShortBreakMs in 0L..MAX_CONFIG_DURATION_MS) { "pomo_short_ms out of bounds" }
        require(pomodoroLongBreakMs in 0L..MAX_CONFIG_DURATION_MS) { "pomo_long_ms out of bounds" }
        require(pomodoroTotalRounds in 0..MAX_POMODORO_ROUNDS) { "pomo_rounds out of bounds" }
        require(completedRounds >= 0) { "completed_rounds must be non-negative" }
        require(breaksTaken >= 0) { "breaks_taken must be non-negative" }
        require(pauseCount >= 0) { "pause_count must be non-negative" }
        require(phaseTargetMs >= 0L) { "phase_target_ms must be non-negative" }
        require(phaseElapsedMs >= 0L) { "phase_elapsed_ms must be non-negative" }
        require(totalFocusElapsedMs >= 0L) { "total_focus_elapsed_ms must be non-negative" }
        require(clockStartElapsed >= 0L) { "clock_start_elapsed must be non-negative" }
        require(clockAccumElapsed >= 0L) { "clock_accum_elapsed must be non-negative" }
        require(clockBootCount >= -1) { "clock_boot_count must be >= -1" }
        require(clockLastCheckpoint >= 0L) { "clock_last_checkpoint must be non-negative" }

        when (mode) {
            FocusMode.TIMER -> {
                require(timerDurationMs > 0L) { "TIMER mode requires positive timer_duration_ms" }
                require(phaseTargetMs > 0L) { "TIMER mode requires positive phase_target_ms" }
            }
            FocusMode.POMODORO -> {
                require(pomodoroFocusMs > 0L) { "POMODORO mode requires positive pomo_focus_ms" }
                require(pomodoroShortBreakMs > 0L) { "POMODORO mode requires positive pomo_short_ms" }
                require(pomodoroLongBreakMs > 0L) { "POMODORO mode requires positive pomo_long_ms" }
                require(pomodoroTotalRounds in 1..MAX_POMODORO_ROUNDS) { "POMODORO mode requires pomo_rounds in 1..$MAX_POMODORO_ROUNDS" }
                require(currentRound in 1..pomodoroTotalRounds) { "current_round out of bounds for POMODORO" }
                require(phaseTargetMs > 0L) { "POMODORO mode requires positive phase_target_ms" }
                try {
                    Math.multiplyExact(pomodoroFocusMs, pomodoroTotalRounds.toLong())
                } catch (_: ArithmeticException) {
                    throw IllegalArgumentException("POMODORO total target overflows Long")
                }
            }
            FocusMode.STOPWATCH -> {
                require(!ultraStrict) { "STOPWATCH mode must not enable strictMode" }
                require(currentRound >= 0) { "current_round must be non-negative" }
            }
        }

        val config = FocusSessionConfig(
            mode = mode,
            timerDurationMs = timerDurationMs,
            maxBreaksAllowed = maxBreaksAllowed,
            manualBreakDurationMs = manualBreakConfigMs,
            pomodoroFocusMs = pomodoroFocusMs,
            pomodoroShortBreakMs = pomodoroShortBreakMs,
            pomodoroLongBreakMs = pomodoroLongBreakMs,
            pomodoroTotalRounds = pomodoroTotalRounds,
            tagId = tagId,
            tagName = tagName,
            blockedPackages = blockedPackages,
            allowedStudyPackages = allowedStudyPackages,
            ultraFocus = UltraFocusConfig(
                strictMode = ultraStrict,
                youtubeStudyMode = ultraYt,
                uninstallProtection = ultraUninstall,
                blockNotifications = ultraDnd,
                blockHomeScreen = ultraHome
            )
        )

        val clockState = MonotonicClockState(
            phaseStartElapsedMs = clockStartElapsed,
            accumulatedPhaseElapsedMs = clockAccumElapsed,
            bootCountAtStart = clockBootCount,
            lastCheckpointElapsedMs = clockLastCheckpoint,
            isPaused = isPaused
        )

        return FocusRuntimeState(
            sessionId = sessionId,
            config = config,
            pomodoroPhase = pomoPhase,
            currentRound = currentRound,
            completedFocusRounds = completedRounds,
            isOnManualBreak = isOnManualBreak,
            manualBreakTargetMs = manualBreakTargetMs,
            breaksTaken = breaksTaken,
            isPaused = isPaused,
            pauseCount = pauseCount,
            phaseTargetMs = phaseTargetMs,
            phaseElapsedMs = phaseElapsedMs,
            totalFocusElapsedMs = totalFocusElapsedMs,
            startWallMs = startWallMs,
            clockState = clockState
        )
    }

    private fun requireLong(values: Map<String, *>, key: String): Long {
        if (key !in values) throw IllegalArgumentException("Missing required Long key: $key")
        return values[key] as? Long ?: throw ClassCastException("Key $key is not a Long")
    }

    private fun requireInt(values: Map<String, *>, key: String): Int {
        if (key !in values) throw IllegalArgumentException("Missing required Int key: $key")
        return values[key] as? Int ?: throw ClassCastException("Key $key is not an Int")
    }

    private fun requireBoolean(values: Map<String, *>, key: String): Boolean {
        if (key !in values) throw IllegalArgumentException("Missing required Boolean key: $key")
        return values[key] as? Boolean ?: throw ClassCastException("Key $key is not a Boolean")
    }

    private fun requireString(values: Map<String, *>, key: String): String {
        if (key !in values) throw IllegalArgumentException("Missing required String key: $key")
        return values[key] as? String ?: throw ClassCastException("Key $key is not a String")
    }

    private fun readStringSetOrEmpty(values: Map<String, *>, key: String): Set<String> {
        val raw = values[key] ?: return emptySet()
        if (raw !is Set<*>) throw ClassCastException("Key $key is not a Set<String>")
        return raw.mapTo(LinkedHashSet()) { item ->
            item as? String ?: throw ClassCastException("Key $key contains non-String element")
        }
    }

    companion object {
        const val PREFS_NAME = "gemvault_focus_checkpoint"
        const val KEY_HAS_ACTIVE = "has_active"
        const val KEY_VERSION = "checkpoint_version"
        const val KEY_RECORD_PHASE = "checkpoint_record_phase"
        const val KEY_INSTANCE_ID = "checkpoint_instance_id"
        const val KEY_FINISH_END_WALL_MS = "finish_end_wall_ms"
        const val KEY_FINISH_NATURAL = "finish_completed_naturally"
        const val KEY_FINISH_KIND = "finish_kind"
        const val KEY_FINISH_STATUS = "finish_status"
        const val LEGACY_VERSION = 1
        const val CURRENT_VERSION = 2

        internal const val MAX_CONFIG_DURATION_MS = 24L * 3_600_000L
        internal const val MAX_POMODORO_ROUNDS = 100

        private const val KEY_SESSION_ID = "session_id"
        private const val KEY_MODE = "mode"
        private const val KEY_TIMER_DURATION_MS = "timer_duration_ms"
        private const val KEY_MAX_BREAKS = "max_breaks"
        private const val KEY_MANUAL_BREAK_CONFIG_MS = "manual_break_config_ms"
        private const val KEY_POMO_FOCUS_MS = "pomo_focus_ms"
        private const val KEY_POMO_SHORT_MS = "pomo_short_ms"
        private const val KEY_POMO_LONG_MS = "pomo_long_ms"
        private const val KEY_POMO_ROUNDS = "pomo_rounds"
        private const val KEY_TAG_ID = "tag_id"
        private const val KEY_TAG_NAME = "tag_name"
        private const val KEY_BLOCKED_PACKAGES = "blocked_packages"
        private const val KEY_ALLOWED_STUDY_PACKAGES = "allowed_study_packages"
        private const val KEY_ULTRA_STRICT = "ultra_strict"
        private const val KEY_ULTRA_YT = "ultra_yt"
        private const val KEY_ULTRA_UNINSTALL = "ultra_uninstall"
        private const val KEY_ULTRA_DND = "ultra_dnd"
        private const val KEY_ULTRA_HOME = "ultra_home"
        private const val KEY_POMO_PHASE = "pomo_phase"
        private const val KEY_CURRENT_ROUND = "current_round"
        private const val KEY_COMPLETED_ROUNDS = "completed_rounds"
        private const val KEY_IS_MANUAL_BREAK = "is_manual_break"
        private const val KEY_MANUAL_BREAK_MS = "manual_break_ms"
        private const val KEY_BREAKS_TAKEN = "breaks_taken"
        private const val KEY_IS_PAUSED = "is_paused"
        private const val KEY_PAUSE_COUNT = "pause_count"
        private const val KEY_PHASE_TARGET_MS = "phase_target_ms"
        private const val KEY_PHASE_ELAPSED_MS = "phase_elapsed_ms"
        private const val KEY_TOTAL_FOCUS_ELAPSED_MS = "total_focus_elapsed_ms"
        private const val KEY_START_WALL_MS = "start_wall_ms"
        private const val KEY_CLOCK_START_ELAPSED = "clock_start_elapsed"
        private const val KEY_CLOCK_ACCUM_ELAPSED = "clock_accum_elapsed"
        private const val KEY_CLOCK_BOOT_COUNT = "clock_boot_count"
        private const val KEY_CLOCK_LAST_CHECKPOINT = "clock_last_checkpoint"

        internal fun legacyInstanceId(sessionId: Long, startWallMs: Long): String =
            "legacy-$sessionId-$startWallMs"
    }
}
