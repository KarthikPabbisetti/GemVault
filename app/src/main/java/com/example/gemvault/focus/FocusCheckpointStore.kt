package com.example.gemvault.focus

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.gemvault.data.local.model.FocusMode

/**
 * Persists active focus timer checkpoints and config across process restarts / Recents swipes
 * using monotonic [android.os.SystemClock.elapsedRealtime] and boot count guards.
 */
class FocusCheckpointStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(state: FocusRuntimeState) {
        prefs.edit {
            putBoolean(KEY_HAS_ACTIVE, true)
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
            putStringSet(KEY_BLOCKED_PACKAGES, state.config.blockedPackages)
            putStringSet(KEY_ALLOWED_STUDY_PACKAGES, state.config.allowedStudyPackages)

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
    }

    fun load(): FocusRuntimeState? {
        if (!prefs.getBoolean(KEY_HAS_ACTIVE, false)) return null
        val mode = prefs.getString(KEY_MODE, null)
            ?.let { runCatching { FocusMode.valueOf(it) }.getOrNull() }
            ?: return null
        val pomoPhase = prefs.getString(KEY_POMO_PHASE, PomodoroPhase.FOCUS.name)
            ?.let { runCatching { PomodoroPhase.valueOf(it) }.getOrNull() }
            ?: PomodoroPhase.FOCUS

        val config = FocusSessionConfig(
            mode = mode,
            timerDurationMs = prefs.getLong(KEY_TIMER_DURATION_MS, 25 * 60_000L),
            maxBreaksAllowed = prefs.getInt(KEY_MAX_BREAKS, 1),
            manualBreakDurationMs = prefs.getLong(
                KEY_MANUAL_BREAK_CONFIG_MS,
                FocusSessionEngine.DEFAULT_MANUAL_BREAK_MS
            ),
            pomodoroFocusMs = prefs.getLong(KEY_POMO_FOCUS_MS, 25 * 60_000L),
            pomodoroShortBreakMs = prefs.getLong(KEY_POMO_SHORT_MS, 5 * 60_000L),
            pomodoroLongBreakMs = prefs.getLong(KEY_POMO_LONG_MS, 15 * 60_000L),
            pomodoroTotalRounds = prefs.getInt(KEY_POMO_ROUNDS, 4),
            tagId = prefs.getLong(KEY_TAG_ID, 1L),
            tagName = prefs.getString(KEY_TAG_NAME, "Untagged") ?: "Untagged",
            blockedPackages = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet())?.toSet()
                ?: emptySet(),
            allowedStudyPackages = prefs.getStringSet(KEY_ALLOWED_STUDY_PACKAGES, emptySet())?.toSet()
                ?: emptySet(),
            ultraFocus = UltraFocusConfig(
                strictMode = prefs.getBoolean(KEY_ULTRA_STRICT, false),
                youtubeStudyMode = prefs.getBoolean(KEY_ULTRA_YT, false),
                uninstallProtection = prefs.getBoolean(KEY_ULTRA_UNINSTALL, false),
                blockNotifications = prefs.getBoolean(KEY_ULTRA_DND, false),
                blockHomeScreen = prefs.getBoolean(KEY_ULTRA_HOME, false)
            )
        )

        val isPaused = prefs.getBoolean(KEY_IS_PAUSED, false)
        val clockState = MonotonicClockState(
            phaseStartElapsedMs = prefs.getLong(KEY_CLOCK_START_ELAPSED, 0L),
            accumulatedPhaseElapsedMs = prefs.getLong(KEY_CLOCK_ACCUM_ELAPSED, 0L),
            bootCountAtStart = prefs.getInt(KEY_CLOCK_BOOT_COUNT, -1),
            lastCheckpointElapsedMs = prefs.getLong(KEY_CLOCK_LAST_CHECKPOINT, 0L),
            isPaused = isPaused
        )

        return FocusRuntimeState(
            sessionId = prefs.getLong(KEY_SESSION_ID, 0L),
            config = config,
            pomodoroPhase = pomoPhase,
            currentRound = prefs.getInt(KEY_CURRENT_ROUND, 1),
            completedFocusRounds = prefs.getInt(KEY_COMPLETED_ROUNDS, 0),
            isOnManualBreak = prefs.getBoolean(KEY_IS_MANUAL_BREAK, false),
            manualBreakTargetMs = prefs.getLong(KEY_MANUAL_BREAK_MS, FocusSessionEngine.DEFAULT_MANUAL_BREAK_MS),
            breaksTaken = prefs.getInt(KEY_BREAKS_TAKEN, 0),
            isPaused = isPaused,
            pauseCount = prefs.getInt(KEY_PAUSE_COUNT, 0),
            phaseTargetMs = prefs.getLong(KEY_PHASE_TARGET_MS, 25 * 60_000L),
            phaseElapsedMs = prefs.getLong(KEY_PHASE_ELAPSED_MS, 0L),
            totalFocusElapsedMs = prefs.getLong(KEY_TOTAL_FOCUS_ELAPSED_MS, 0L),
            startWallMs = prefs.getLong(KEY_START_WALL_MS, System.currentTimeMillis()),
            clockState = clockState
        )
    }

    fun clear() {
        prefs.edit { clear() }
    }

    companion object {
        private const val PREFS_NAME = "gemvault_focus_checkpoint"
        private const val KEY_HAS_ACTIVE = "has_active"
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
    }
}
