package com.example.gemvault

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.PomodoroPhase
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.service.FocusChimePlayer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusChimePlayerTest {

    @Before
    fun setUp() {
        FocusChimePlayer.resetForTest()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
    }

    @After
    fun tearDown() {
        FocusChimePlayer.resetForTest()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
    }

    @Test
    fun playShortChime_andStop_doNotCrashInHeadlessEnvironment() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FocusChimePlayer.playShortChime(context)
        assertEquals(1, FocusChimePlayer.chimePlayCountForTest)
        assertEquals(5_000L, FocusChimePlayer.lastChimeDurationMsForTest)
        FocusChimePlayer.stop()
    }

    @Test
    fun timerNaturalCompletionPlaysChime_earlyAndStopwatchStopsDoNot() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)

        // Manual early stop on Timer -> no chime
        coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 5 * 60_000L
            )
        )
        coordinator.stopSession(completedNaturally = false)
        assertEquals(0, FocusChimePlayer.chimePlayCountForTest)

        // Stopwatch stops -> no chime
        coordinator.startSession(FocusSessionConfig(mode = FocusMode.STOPWATCH))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        coordinator.stopSession(completedNaturally = false)
        assertEquals(0, FocusChimePlayer.chimePlayCountForTest)

        coordinator.startSession(FocusSessionConfig(mode = FocusMode.STOPWATCH))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        coordinator.stopSession(completedNaturally = true)
        assertEquals(0, FocusChimePlayer.chimePlayCountForTest)

        // Natural Timer completion via tick() -> plays 5s chime
        coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 60_000L
            )
        )
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        val afterTick = coordinator.tick()
        assertNull(afterTick)
        assertEquals(1, FocusChimePlayer.chimePlayCountForTest)
        assertEquals(5_000L, FocusChimePlayer.lastChimeDurationMsForTest)
    }

    @Test
    fun pomodoroPhaseTransition_andManualBreakFinish_playChime() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)

        coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.POMODORO,
                pomodoroFocusMs = 60_000L,
                pomodoroShortBreakMs = 60_000L,
                pomodoroTotalRounds = 2
            )
        )

        // Focus -> Short Break transition plays chime
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        val breakState = coordinator.tick()
        assertEquals(PomodoroPhase.SHORT_BREAK, breakState?.pomodoroPhase)
        assertEquals(1, FocusChimePlayer.chimePlayCountForTest)

        // Short Break -> Focus Round 2 transition plays chime
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        val round2State = coordinator.tick()
        assertEquals(PomodoroPhase.FOCUS, round2State?.pomodoroPhase)
        assertEquals(2, FocusChimePlayer.chimePlayCountForTest)

        // Final Focus completion plays chime
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        val finished = coordinator.tick()
        assertNull(finished)
        assertEquals(3, FocusChimePlayer.chimePlayCountForTest)

        // Manual break on Timer auto-completes in tick() -> plays chime
        coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 10 * 60_000L,
                manualBreakDurationMs = 60_000L
            )
        )
        coordinator.takeManualBreak()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        coordinator.tick()
        assertEquals(4, FocusChimePlayer.chimePlayCountForTest)
        coordinator.stopSession(completedNaturally = false)
    }

    @Test
    fun scheduleStartNotification_ringsFiveSecondChimeOnlyWhenNotSilent() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val ringingSchedule = ScheduleEntity(
            id = 42L,
            title = "Deep Work",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = 127,
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 11 * 60,
            isStrict = false,
            ringStartAlarm = true,
            status = ScheduleStatus.ACTIVE,
            isEnabled = true
        )

        ScheduleAlarmManager.postScheduleStartNotificationIfAllowed(
            context = app,
            schedule = ringingSchedule,
            alarmToneLabel = "Silent Banner"
        )
        assertEquals(0, FocusChimePlayer.chimePlayCountForTest)

        ScheduleAlarmManager.postScheduleStartNotificationIfAllowed(
            context = app,
            schedule = ringingSchedule.copy(ringStartAlarm = false),
            alarmToneLabel = "Gentle Bell"
        )
        assertEquals(0, FocusChimePlayer.chimePlayCountForTest)

        ScheduleAlarmManager.postScheduleStartNotificationIfAllowed(
            context = app,
            schedule = ringingSchedule,
            alarmToneLabel = "Gentle Bell"
        )
        assertEquals(1, FocusChimePlayer.chimePlayCountForTest)
        assertEquals(5_000L, FocusChimePlayer.lastChimeDurationMsForTest)
    }
}
