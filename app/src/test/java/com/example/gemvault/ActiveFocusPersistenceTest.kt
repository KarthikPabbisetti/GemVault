package com.example.gemvault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusCheckpointRead
import com.example.gemvault.focus.FocusCheckpointStore
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.PomodoroPhase
import com.example.gemvault.focus.UltraFocusConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ActiveFocusPersistenceTest {

    @Test
    fun checkpointStore_persistsAndRestoresBreakPomodoroAndStrictState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FocusCheckpointStore(context)
        store.clearChecked()

        val savedState = FocusRuntimeState(
            sessionId = 42L,
            config = FocusSessionConfig(
                mode = FocusMode.POMODORO,
                timerDurationMs = 45 * 60_000L,
                maxBreaksAllowed = 2,
                manualBreakDurationMs = 10 * 60_000L,
                pomodoroFocusMs = 25 * 60_000L,
                pomodoroShortBreakMs = 5 * 60_000L,
                pomodoroLongBreakMs = 15 * 60_000L,
                pomodoroTotalRounds = 4,
                tagId = 3L,
                tagName = "Physics",
                blockedPackages = setOf("com.google.android.youtube"),
                ultraFocus = UltraFocusConfig(strictMode = true, blockNotifications = true)
            ),
            pomodoroPhase = PomodoroPhase.SHORT_BREAK,
            currentRound = 2,
            completedFocusRounds = 1,
            isOnManualBreak = false,
            manualBreakTargetMs = 10 * 60_000L,
            breaksTaken = 1,
            isPaused = false,
            pauseCount = 0,
            phaseTargetMs = 5 * 60_000L,
            phaseElapsedMs = 90_000L,
            totalFocusElapsedMs = 25 * 60_000L,
            startWallMs = 1_700_000_000_000L,
            clockState = MonotonicClockState(
                phaseStartElapsedMs = 10_000L,
                accumulatedPhaseElapsedMs = 0L,
                bootCountAtStart = 2,
                lastCheckpointElapsedMs = 100_000L,
                isPaused = false
            )
        )

        store.saveRunning("test-inst-42", savedState)
        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Running)
        val restored = (read as FocusCheckpointRead.Running).state
        assertNotNull(restored)

        assertEquals(42L, restored.sessionId)
        assertEquals(FocusMode.POMODORO, restored.config.mode)
        assertEquals(PomodoroPhase.SHORT_BREAK, restored.pomodoroPhase)
        assertEquals(2, restored.currentRound)
        assertEquals(1, restored.completedFocusRounds)
        assertEquals(10 * 60_000L, restored.config.manualBreakDurationMs)
        assertEquals(10 * 60_000L, restored.manualBreakTargetMs)
        assertEquals("Physics", restored.config.tagName)
        assertTrue(restored.config.ultraFocus.strictMode)
        assertTrue(restored.config.ultraFocus.blockNotifications)
        assertEquals("Short Break · Round 2/4", restored.modeLabel)
    }

    @Test
    fun runtimeState_enforcesStrictModeAndBreakAllowanceRules() {
        val baseClock = MonotonicClockState(0L, 0L, 1, 0L, isPaused = false)
        val normalTimer = FocusRuntimeState(
            sessionId = 1L,
            config = FocusSessionConfig(mode = FocusMode.TIMER, maxBreaksAllowed = 1),
            phaseTargetMs = 25 * 60_000L,
            phaseElapsedMs = 60_000L,
            totalFocusElapsedMs = 60_000L,
            startWallMs = 0L,
            clockState = baseClock
        )
        assertTrue(normalTimer.canPause)
        assertTrue(normalTimer.canQuitEarly)
        assertTrue(normalTimer.canTakeBreak)
        assertEquals("Timer", normalTimer.modeLabel)

        val exhaustedBreakTimer = normalTimer.copy(breaksTaken = 1)
        assertFalse(exhaustedBreakTimer.canTakeBreak)

        val strictTimer = normalTimer.copy(
            config = normalTimer.config.copy(ultraFocus = UltraFocusConfig(strictMode = true))
        )
        assertFalse(strictTimer.canPause)
        assertFalse(strictTimer.canQuitEarly)
        assertFalse(strictTimer.canTakeBreak)
    }
}
