package com.example.gemvault

import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.StartFocusLauncherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartFocusLauncherStateTest {

    @Test
    fun launcherState_validatesAllThreeModes() {
        val timerValid = StartFocusLauncherState(selectedMode = FocusMode.TIMER, timerMinutes = 25)
        val timerInvalid = StartFocusLauncherState(selectedMode = FocusMode.TIMER, timerMinutes = 0)
        assertTrue(timerValid.isConfigurationValid())
        assertFalse(timerInvalid.isConfigurationValid())

        val stopwatchValid = StartFocusLauncherState(
            selectedMode = FocusMode.STOPWATCH,
            timerMinutes = 0,
            breakDurationMinutes = 5
        )
        assertTrue(stopwatchValid.isConfigurationValid())

        val pomoValid = StartFocusLauncherState(
            selectedMode = FocusMode.POMODORO,
            pomodoroFocusMinutes = 25,
            pomodoroShortBreakMinutes = 5,
            pomodoroLongBreakMinutes = 15,
            pomodoroTotalRounds = 4
        )
        val pomoInvalidRounds = pomoValid.copy(pomodoroTotalRounds = 0)
        assertTrue(pomoValid.isConfigurationValid())
        assertFalse(pomoInvalidRounds.isConfigurationValid())
    }

    @Test
    fun launcherState_mapsBreakDurationAndUltraFocusToSessionConfig() {
        val state = StartFocusLauncherState(
            selectedMode = FocusMode.TIMER,
            timerMinutes = 45,
            maxBreaksAllowed = 2,
            breakDurationMinutes = 10,
            strictMode = true,
            blockNotifications = true,
            blockHomeScreen = false
        )

        val config = state.toSessionConfig(
            blockedPackages = setOf("com.google.android.youtube"),
            youtubeStudyMode = true,
            uninstallProtection = false
        )

        assertEquals(FocusMode.TIMER, config.mode)
        assertEquals(45 * 60_000L, config.timerDurationMs)
        assertEquals(2, config.maxBreaksAllowed)
        assertEquals(10 * 60_000L, config.manualBreakDurationMs)
        assertEquals(setOf("com.google.android.youtube"), config.blockedPackages)
        assertTrue(config.ultraFocus.strictMode)
        assertTrue(config.ultraFocus.youtubeStudyMode)
        assertTrue(config.ultraFocus.blockNotifications)
        assertFalse(config.ultraFocus.uninstallProtection)
    }
}
