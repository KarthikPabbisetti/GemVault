package com.example.gemvault.focus

import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import java.util.Locale

sealed interface PomodoroTransitionResult {
    data class NextPhase(
        val nextRound: Int,
        val nextPhase: PomodoroPhase,
        val nextTargetMs: Long,
        val completedFocusDelta: Int
    ) : PomodoroTransitionResult

    data class SessionCompleted(
        val totalCompletedRounds: Int
    ) : PomodoroTransitionResult
}

sealed interface SessionStopOutcome {
    data object DiscardShortSession : SessionStopOutcome
    data class PersistSession(val status: FocusSessionStatus) : SessionStopOutcome
}

/**
 * Pure monotonic clock math, Pomodoro transition machine, and <=60s discard policy
 * shared across [FocusEngineService], ViewModels, and unit tests.
 */
object FocusSessionEngine {

    const val MIN_PERSIST_DURATION_MS = 60_000L
    const val DEFAULT_MANUAL_BREAK_MS = 5 * 60_000L

    fun isRebootDetected(
        clock: MonotonicClockState,
        currentElapsedMs: Long,
        currentBootCount: Int
    ): Boolean {
        val bootChanged = currentBootCount >= 0 &&
            clock.bootCountAtStart >= 0 &&
            currentBootCount != clock.bootCountAtStart
        val elapsedWentBackwards =
            !clock.isPaused &&
                clock.lastCheckpointElapsedMs > 0L &&
                currentElapsedMs < clock.lastCheckpointElapsedMs
        return bootChanged || elapsedWentBackwards
    }

    fun reconcileClock(
        clock: MonotonicClockState,
        currentElapsedMs: Long,
        currentBootCount: Int
    ): MonotonicClockState {
        if (clock.isPaused) {
            return clock.copy(
                bootCountAtStart = if (currentBootCount >= 0) currentBootCount else clock.bootCountAtStart,
                lastCheckpointElapsedMs = currentElapsedMs
            )
        }
        return if (isRebootDetected(clock, currentElapsedMs, currentBootCount)) {
            val preRebootDelta =
                (clock.lastCheckpointElapsedMs - clock.phaseStartElapsedMs).coerceAtLeast(0L)
            clock.copy(
                phaseStartElapsedMs = currentElapsedMs,
                accumulatedPhaseElapsedMs = clock.accumulatedPhaseElapsedMs + preRebootDelta,
                bootCountAtStart = currentBootCount,
                lastCheckpointElapsedMs = currentElapsedMs
            )
        } else {
            clock
        }
    }

    fun computePhaseElapsedMs(
        clock: MonotonicClockState,
        currentElapsedMs: Long,
        currentBootCount: Int
    ): Long {
        if (clock.isPaused) return clock.accumulatedPhaseElapsedMs.coerceAtLeast(0L)
        if (isRebootDetected(clock, currentElapsedMs, currentBootCount)) {
            val preRebootDelta =
                (clock.lastCheckpointElapsedMs - clock.phaseStartElapsedMs).coerceAtLeast(0L)
            return (clock.accumulatedPhaseElapsedMs + preRebootDelta).coerceAtLeast(0L)
        }
        val liveDelta = (currentElapsedMs - clock.phaseStartElapsedMs).coerceAtLeast(0L)
        return (clock.accumulatedPhaseElapsedMs + liveDelta).coerceAtLeast(0L)
    }

    fun computeRemainingMs(phaseTargetMs: Long, phaseElapsedMs: Long): Long =
        (phaseTargetMs - phaseElapsedMs).coerceAtLeast(0L)

    fun stepPomodoroTransition(
        currentRound: Int,
        currentPhase: PomodoroPhase,
        config: FocusSessionConfig
    ): PomodoroTransitionResult {
        val safeTotalRounds = config.pomodoroTotalRounds.coerceAtLeast(1)
        return when (currentPhase) {
            PomodoroPhase.FOCUS -> {
                if (currentRound >= safeTotalRounds) {
                    PomodoroTransitionResult.SessionCompleted(totalCompletedRounds = safeTotalRounds)
                } else {
                    val isLongBreak = currentRound % 4 == 0
                    val nextPhase = if (isLongBreak) PomodoroPhase.LONG_BREAK else PomodoroPhase.SHORT_BREAK
                    val nextDuration = if (isLongBreak) {
                        config.pomodoroLongBreakMs
                    } else {
                        config.pomodoroShortBreakMs
                    }
                    PomodoroTransitionResult.NextPhase(
                        nextRound = currentRound,
                        nextPhase = nextPhase,
                        nextTargetMs = nextDuration.coerceAtLeast(60_000L),
                        completedFocusDelta = 1
                    )
                }
            }
            PomodoroPhase.SHORT_BREAK,
            PomodoroPhase.LONG_BREAK -> {
                val nextRound = (currentRound + 1).coerceAtMost(safeTotalRounds)
                PomodoroTransitionResult.NextPhase(
                    nextRound = nextRound,
                    nextPhase = PomodoroPhase.FOCUS,
                    nextTargetMs = config.pomodoroFocusMs.coerceAtLeast(60_000L),
                    completedFocusDelta = 0
                )
            }
        }
    }

    /**
     * Evaluates whether a finished/stopped focus session should be discarded or persisted.
     * Sessions stopped at <= 60 seconds are discarded cleanly without polluting `focus_sessions`.
     */
    fun evaluatePersistenceOnStop(
        mode: FocusMode,
        totalFocusElapsedMs: Long,
        completedNaturally: Boolean
    ): SessionStopOutcome {
        if (completedNaturally) {
            return if (mode == FocusMode.STOPWATCH && totalFocusElapsedMs <= MIN_PERSIST_DURATION_MS) {
                SessionStopOutcome.DiscardShortSession
            } else {
                SessionStopOutcome.PersistSession(FocusSessionStatus.COMPLETED)
            }
        }
        return if (totalFocusElapsedMs <= MIN_PERSIST_DURATION_MS) {
            SessionStopOutcome.DiscardShortSession
        } else if (mode == FocusMode.STOPWATCH) {
            SessionStopOutcome.PersistSession(FocusSessionStatus.COMPLETED)
        } else {
            SessionStopOutcome.PersistSession(FocusSessionStatus.ABANDONED)
        }
    }

    fun formatCompactCriticalText(remainingOrElapsedMs: Long): String {
        val totalSeconds = ((remainingOrElapsedMs.coerceAtLeast(0L) + 999L) / 1000L)
        val hours = totalSeconds / 3600L
        val mins = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%dh%02dm", hours, mins)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatImmersionTimer(totalMillis: Long): String {
        val totalSeconds = ((totalMillis.coerceAtLeast(0L) + 999L) / 1000L)
        val hours = totalSeconds / 3600L
        val mins = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}
