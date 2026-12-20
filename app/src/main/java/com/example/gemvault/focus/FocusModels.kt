package com.example.gemvault.focus

import com.example.gemvault.data.local.model.FocusMode

enum class PomodoroPhase {
    FOCUS,
    SHORT_BREAK,
    LONG_BREAK
}

enum class AmbientTrack(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    NONE("none", "No music", "Pure silent focus"),
    LOFI_BEATS("lofi_beats", "Lofi Beats", "Warm mellow study chords"),
    DEEP_FOCUS("deep_focus", "Deep Focus Ambience", "Grounded harmonic drone"),
    RAIN_FOCUS("rain_focus", "Rain Focus Ambience", "Gentle steady rainfall"),
    CAFE_JAZZ("cafe_jazz", "Cafe Jazz", "Cozy Rhodes chord loop"),
    BROWN_NOISE("brown_noise", "Brown Noise", "Deep warm low-frequency blanket"),
    PINK_NOISE("pink_noise", "Pink Noise", "Balanced 1/f noise blanket"),
    BINAURAL("binaural", "Binaural Beats", "40Hz gamma focus beats");

    companion object {
        fun fromId(id: String?): AmbientTrack =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class UltraFocusConfig(
    val strictMode: Boolean = false,
    val youtubeStudyMode: Boolean = false,
    val uninstallProtection: Boolean = false,
    val blockNotifications: Boolean = false,
    val blockHomeScreen: Boolean = false
) {
    val activeToggleCount: Int
        get() = listOf(
            strictMode,
            youtubeStudyMode,
            uninstallProtection,
            blockNotifications,
            blockHomeScreen
        ).count { it }

    val anyEnabled: Boolean
        get() = activeToggleCount > 0
}

data class FocusSessionConfig(
    val mode: FocusMode = FocusMode.TIMER,
    val timerDurationMs: Long = 25 * 60_000L,
    val maxBreaksAllowed: Int = 1,
    val manualBreakDurationMs: Long = 5 * 60_000L,
    val pomodoroFocusMs: Long = 25 * 60_000L,
    val pomodoroShortBreakMs: Long = 5 * 60_000L,
    val pomodoroLongBreakMs: Long = 15 * 60_000L,
    val pomodoroTotalRounds: Int = 4,
    val tagId: Long = 1L,
    val tagName: String = "Untagged",
    val blockedPackages: Set<String> = emptySet(),
    val allowedStudyPackages: Set<String> = emptySet(),
    val ultraFocus: UltraFocusConfig = UltraFocusConfig()
)

data class StartFocusLauncherState(
    val selectedMode: FocusMode = FocusMode.TIMER,
    val timerMinutes: Int = 25,
    val maxBreaksAllowed: Int = 1,
    val breakDurationMinutes: Int = 5,
    val pomodoroFocusMinutes: Int = 25,
    val pomodoroShortBreakMinutes: Int = 5,
    val pomodoroLongBreakMinutes: Int = 15,
    val pomodoroTotalRounds: Int = 4,
    val strictMode: Boolean = false,
    val blockNotifications: Boolean = false,
    val blockHomeScreen: Boolean = false
) {
    fun isConfigurationValid(): Boolean = when (selectedMode) {
        FocusMode.TIMER -> timerMinutes >= 1 && breakDurationMinutes >= 1
        FocusMode.STOPWATCH -> breakDurationMinutes >= 1
        FocusMode.POMODORO -> pomodoroFocusMinutes >= 1 &&
            pomodoroShortBreakMinutes >= 1 &&
            pomodoroLongBreakMinutes >= 1 &&
            pomodoroTotalRounds in 1..12
    }

    fun toSessionConfig(
        blockedPackages: Set<String>,
        youtubeStudyMode: Boolean,
        uninstallProtection: Boolean,
        allowedStudyPackages: Set<String> = emptySet()
    ): FocusSessionConfig = FocusSessionConfig(
        mode = selectedMode,
        timerDurationMs = timerMinutes.coerceAtLeast(1) * 60_000L,
        maxBreaksAllowed = maxBreaksAllowed.coerceIn(0, 5),
        manualBreakDurationMs = breakDurationMinutes.coerceAtLeast(1) * 60_000L,
        pomodoroFocusMs = pomodoroFocusMinutes.coerceAtLeast(1) * 60_000L,
        pomodoroShortBreakMs = pomodoroShortBreakMinutes.coerceAtLeast(1) * 60_000L,
        pomodoroLongBreakMs = pomodoroLongBreakMinutes.coerceAtLeast(1) * 60_000L,
        pomodoroTotalRounds = pomodoroTotalRounds.coerceIn(1, 12),
        tagId = 1L,
        tagName = "Untagged",
        blockedPackages = blockedPackages,
        allowedStudyPackages = allowedStudyPackages,
        ultraFocus = UltraFocusConfig(
            strictMode = strictMode,
            youtubeStudyMode = youtubeStudyMode,
            uninstallProtection = uninstallProtection,
            blockNotifications = blockNotifications,
            blockHomeScreen = blockHomeScreen
        )
    )
}

data class MonotonicClockState(
    val phaseStartElapsedMs: Long,
    val accumulatedPhaseElapsedMs: Long,
    val bootCountAtStart: Int,
    val lastCheckpointElapsedMs: Long,
    val isPaused: Boolean
)

data class FocusRuntimeState(
    val sessionId: Long,
    val config: FocusSessionConfig,
    val pomodoroPhase: PomodoroPhase = PomodoroPhase.FOCUS,
    val currentRound: Int = 1,
    val completedFocusRounds: Int = 0,
    val isOnManualBreak: Boolean = false,
    val manualBreakTargetMs: Long = 5 * 60_000L,
    val breaksTaken: Int = 0,
    val isPaused: Boolean = false,
    val pauseCount: Int = 0,
    val phaseTargetMs: Long,
    val phaseElapsedMs: Long,
    val totalFocusElapsedMs: Long,
    val startWallMs: Long,
    val clockState: MonotonicClockState
) {
    val isBreakActive: Boolean
        get() = isOnManualBreak ||
            (config.mode == FocusMode.POMODORO && pomodoroPhase != PomodoroPhase.FOCUS)

    val remainingPhaseMs: Long
        get() = if (config.mode == FocusMode.STOPWATCH && !isOnManualBreak) {
            0L
        } else {
            (phaseTargetMs - phaseElapsedMs).coerceAtLeast(0L)
        }

    val progressFraction: Float
        get() = when {
            config.mode == FocusMode.STOPWATCH && !isOnManualBreak ->
                ((phaseElapsedMs % 3_600_000L) / 3_600_000f).coerceIn(0f, 1f)
            phaseTargetMs <= 0L -> 0f
            else -> (phaseElapsedMs.toFloat() / phaseTargetMs.toFloat()).coerceIn(0f, 1f)
        }

    val canPause: Boolean
        get() = !config.ultraFocus.strictMode

    val canQuitEarly: Boolean
        get() = !config.ultraFocus.strictMode

    val canTakeBreak: Boolean
        get() = !config.ultraFocus.strictMode &&
            !isBreakActive &&
            config.mode != FocusMode.POMODORO &&
            breaksTaken < config.maxBreaksAllowed

    val modeLabel: String
        get() = when {
            isOnManualBreak -> "Break"
            config.mode == FocusMode.POMODORO -> when (pomodoroPhase) {
                PomodoroPhase.FOCUS -> "Pomodoro · Round $currentRound/${config.pomodoroTotalRounds}"
                PomodoroPhase.SHORT_BREAK -> "Short Break · Round $currentRound/${config.pomodoroTotalRounds}"
                PomodoroPhase.LONG_BREAK -> "Long Break · Round $currentRound/${config.pomodoroTotalRounds}"
            }
            config.mode == FocusMode.STOPWATCH -> "Stopwatch"
            else -> "Timer"
        }
}
