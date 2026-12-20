package com.example.gemvault

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.FocusSessionEngine
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.PomodoroPhase
import com.example.gemvault.focus.PomodoroTransitionResult
import com.example.gemvault.focus.SessionStopOutcome
import com.example.gemvault.ui.focus.FocusThemeCategory
import com.example.gemvault.ui.focus.FocusThemesCatalog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FocusSessionEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pomodoroTransitions_followShortLongBreakAndCompletionRules() {
        val config = FocusSessionConfig(
            mode = FocusMode.POMODORO,
            pomodoroFocusMs = 25 * 60_000L,
            pomodoroShortBreakMs = 5 * 60_000L,
            pomodoroLongBreakMs = 15 * 60_000L,
            pomodoroTotalRounds = 5
        )

        // Round 1 Focus -> Short Break
        val r1Break = FocusSessionEngine.stepPomodoroTransition(1, PomodoroPhase.FOCUS, config)
        assertTrue(r1Break is PomodoroTransitionResult.NextPhase)
        r1Break as PomodoroTransitionResult.NextPhase
        assertEquals(PomodoroPhase.SHORT_BREAK, r1Break.nextPhase)
        assertEquals(1, r1Break.nextRound)
        assertEquals(5 * 60_000L, r1Break.nextTargetMs)
        assertEquals(1, r1Break.completedFocusDelta)

        // Short Break -> Round 2 Focus
        val r2Focus = FocusSessionEngine.stepPomodoroTransition(1, PomodoroPhase.SHORT_BREAK, config)
        r2Focus as PomodoroTransitionResult.NextPhase
        assertEquals(PomodoroPhase.FOCUS, r2Focus.nextPhase)
        assertEquals(2, r2Focus.nextRound)
        assertEquals(25 * 60_000L, r2Focus.nextTargetMs)
        assertEquals(0, r2Focus.completedFocusDelta)

        // Round 4 Focus (multiple of 4, < total 5) -> Long Break
        val r4Long = FocusSessionEngine.stepPomodoroTransition(4, PomodoroPhase.FOCUS, config)
        r4Long as PomodoroTransitionResult.NextPhase
        assertEquals(PomodoroPhase.LONG_BREAK, r4Long.nextPhase)
        assertEquals(15 * 60_000L, r4Long.nextTargetMs)
        assertEquals(4, r4Long.nextRound)

        // Long Break -> Round 5 Focus
        val r5Focus = FocusSessionEngine.stepPomodoroTransition(4, PomodoroPhase.LONG_BREAK, config)
        r5Focus as PomodoroTransitionResult.NextPhase
        assertEquals(PomodoroPhase.FOCUS, r5Focus.nextPhase)
        assertEquals(5, r5Focus.nextRound)

        // Round 5 Focus (final round) -> SessionCompleted
        val done = FocusSessionEngine.stepPomodoroTransition(5, PomodoroPhase.FOCUS, config)
        assertEquals(PomodoroTransitionResult.SessionCompleted(5), done)
    }

    @Test
    fun pomodoroSingleRound_completesDirectlyAfterRoundOneFocus() {
        val singleConfig = FocusSessionConfig(
            mode = FocusMode.POMODORO,
            pomodoroTotalRounds = 1
        )
        val result = FocusSessionEngine.stepPomodoroTransition(1, PomodoroPhase.FOCUS, singleConfig)
        assertEquals(PomodoroTransitionResult.SessionCompleted(1), result)
    }

    @Test
    fun discardPolicy_discardsAtOrUnderSixtySecondsAndPersistsLongerOrCompleted() {
        // <= 60s stopped early -> discard
        assertEquals(
            SessionStopOutcome.DiscardShortSession,
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.TIMER, 0L, completedNaturally = false)
        )
        assertEquals(
            SessionStopOutcome.DiscardShortSession,
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.TIMER, 60_000L, completedNaturally = false)
        )
        assertEquals(
            SessionStopOutcome.DiscardShortSession,
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.STOPWATCH, 60_000L, completedNaturally = true)
        )
        assertEquals(
            SessionStopOutcome.DiscardShortSession,
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.POMODORO, 45_000L, completedNaturally = false)
        )

        // > 60s Stopwatch -> COMPLETED
        assertEquals(
            SessionStopOutcome.PersistSession(FocusSessionStatus.COMPLETED),
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.STOPWATCH, 60_001L, completedNaturally = true)
        )
        assertEquals(
            SessionStopOutcome.PersistSession(FocusSessionStatus.COMPLETED),
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.STOPWATCH, 120_000L, completedNaturally = false)
        )

        // > 60s Timer stopped early -> ABANDONED; completed naturally -> COMPLETED
        assertEquals(
            SessionStopOutcome.PersistSession(FocusSessionStatus.ABANDONED),
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.TIMER, 90_000L, completedNaturally = false)
        )
        assertEquals(
            SessionStopOutcome.PersistSession(FocusSessionStatus.COMPLETED),
            FocusSessionEngine.evaluatePersistenceOnStop(FocusMode.TIMER, 1_500_000L, completedNaturally = true)
        )
    }

    @Test
    fun monotonicTimerMath_tracksLiveElapsedPausedAndRebootSafeCheckpoints() {
        val initialClock = MonotonicClockState(
            phaseStartElapsedMs = 10_000L,
            accumulatedPhaseElapsedMs = 0L,
            bootCountAtStart = 3,
            lastCheckpointElapsedMs = 10_000L,
            isPaused = false
        )

        // Live progression at 70_000ms (60s elapsed)
        val liveElapsed = FocusSessionEngine.computePhaseElapsedMs(initialClock, 70_000L, 3)
        assertEquals(60_000L, liveElapsed)
        assertEquals(
            1_440_000L,
            FocusSessionEngine.computeRemainingMs(1_500_000L, liveElapsed)
        )

        // Paused clock freezes elapsed time even as monotonic clock advances
        val pausedClock = initialClock.copy(
            accumulatedPhaseElapsedMs = 60_000L,
            lastCheckpointElapsedMs = 70_000L,
            isPaused = true
        )
        assertEquals(60_000L, FocusSessionEngine.computePhaseElapsedMs(pausedClock, 95_000L, 3))

        // Reboot detected via bootCount increment preserves accumulated delta up to last checkpoint
        val checkpointedClock = initialClock.copy(lastCheckpointElapsedMs = 130_000L) // 120s elapsed before reboot
        assertTrue(FocusSessionEngine.isRebootDetected(checkpointedClock, 5_000L, 4))
        val reconciled = FocusSessionEngine.reconcileClock(checkpointedClock, 5_000L, 4)
        assertEquals(120_000L, reconciled.accumulatedPhaseElapsedMs)
        assertEquals(5_000L, reconciled.phaseStartElapsedMs)
        assertEquals(4, reconciled.bootCountAtStart)
        assertFalse(FocusSessionEngine.isRebootDetected(reconciled, 15_000L, 4))
        assertEquals(130_000L, FocusSessionEngine.computePhaseElapsedMs(reconciled, 15_000L, 4))

        // Reboot detected via elapsed going backwards even when bootCount is unavailable (-1)
        val noBootClock = checkpointedClock.copy(bootCountAtStart = -1)
        assertTrue(FocusSessionEngine.isRebootDetected(noBootClock, 2_000L, -1))
        assertEquals(120_000L, FocusSessionEngine.computePhaseElapsedMs(noBootClock, 2_000L, -1))
    }

    @Test
    fun formattersAndCatalogs_produceCompactCriticalAndValidPresets() {
        assertEquals("25:00", FocusSessionEngine.formatImmersionTimer(25 * 60_000L))
        assertEquals("01:05:00", FocusSessionEngine.formatImmersionTimer(65 * 60_000L))
        assertEquals("24:56", FocusSessionEngine.formatCompactCriticalText(24 * 60_000L + 56_000L))
        assertEquals("1h05m", FocusSessionEngine.formatCompactCriticalText(65 * 60_000L))

        assertEquals(6, FocusThemesCatalog.byCategory(FocusThemeCategory.NATURE).size)
        assertEquals(6, FocusThemesCatalog.byCategory(FocusThemeCategory.LOFI).size)
        assertEquals(AmbientTrack.PINK_NOISE, AmbientTrack.fromId("pink_noise"))
        assertEquals(AmbientTrack.NONE, AmbientTrack.fromId("unknown_id"))
    }

    @Test
    fun preferencesRepository_persistsPart2WallpaperVolumeAndBlockedApps() = runTest {
        val file = tempFolder.newFile("part2_prefs.preferences_pb")
        val repo = UserPreferencesRepository(PreferenceDataStoreFactory.create(produceFile = { file }))

        val defaults = repo.userPreferences.first()
        assertEquals(UserPreferences.DEFAULT_FOCUS_WALLPAPER_ID, defaults.selectedFocusWallpaperId)
        assertEquals(UserPreferences.DEFAULT_AMBIENT_VOLUME, defaults.ambientAudioVolume, 0.001f)
        assertTrue(defaults.focusBlockedPackages.isEmpty())

        repo.setSelectedFocusWallpaperId("warm_lofi")
        repo.setAmbientAudioVolume(0.42f)
        repo.setFocusBlockedPackages(setOf("com.instagram.android", "com.google.android.youtube"))

        val updated = repo.userPreferences.first()
        assertEquals("warm_lofi", updated.selectedFocusWallpaperId)
        assertEquals(0.42f, updated.ambientAudioVolume, 0.001f)
        assertEquals(
            setOf("com.instagram.android", "com.google.android.youtube"),
            updated.focusBlockedPackages
        )
    }
}
