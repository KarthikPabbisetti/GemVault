package com.example.gemvault

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.focus.FocusCheckpointPersistenceException
import com.example.gemvault.focus.FocusCheckpointPhase
import com.example.gemvault.focus.FocusCheckpointRead
import com.example.gemvault.focus.FocusCheckpointStore
import com.example.gemvault.focus.FocusFinishKind
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.PendingFocusFinish
import com.example.gemvault.focus.PomodoroPhase
import com.example.gemvault.focus.UltraFocusConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusCheckpointStoreTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var store: FocusCheckpointStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences(FocusCheckpointStore.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        store = FocusCheckpointStore(prefs)
    }

    private fun sampleState(
        sessionId: Long = 42L,
        mode: FocusMode = FocusMode.POMODORO,
        startWallMs: Long = 1_700_000_000_000L,
        strictMode: Boolean = true
    ): FocusRuntimeState = FocusRuntimeState(
        sessionId = sessionId,
        config = FocusSessionConfig(
            mode = mode,
            timerDurationMs = 45 * 60_000L,
            maxBreaksAllowed = 2,
            manualBreakDurationMs = 10 * 60_000L,
            pomodoroFocusMs = 25 * 60_000L,
            pomodoroShortBreakMs = 5 * 60_000L,
            pomodoroLongBreakMs = 15 * 60_000L,
            pomodoroTotalRounds = 4,
            tagId = 3L,
            tagName = "Physics",
            blockedPackages = setOf("com.instagram.android"),
            allowedStudyPackages = setOf("org.khanacademy.android"),
            ultraFocus = UltraFocusConfig(
                strictMode = strictMode,
                youtubeStudyMode = false,
                uninstallProtection = strictMode,
                blockNotifications = true,
                blockHomeScreen = false
            )
        ),
        pomodoroPhase = if (mode == FocusMode.POMODORO) PomodoroPhase.SHORT_BREAK else PomodoroPhase.FOCUS,
        currentRound = if (mode == FocusMode.POMODORO) 2 else 1,
        completedFocusRounds = if (mode == FocusMode.POMODORO) 1 else 0,
        isOnManualBreak = false,
        manualBreakTargetMs = 10 * 60_000L,
        breaksTaken = 1,
        isPaused = false,
        pauseCount = 0,
        phaseTargetMs = when (mode) {
            FocusMode.TIMER -> 45 * 60_000L
            FocusMode.POMODORO -> 5 * 60_000L
            FocusMode.STOPWATCH -> 0L
        },
        phaseElapsedMs = 90_000L,
        totalFocusElapsedMs = 25 * 60_000L,
        startWallMs = startWallMs,
        clockState = MonotonicClockState(
            phaseStartElapsedMs = 10_000L,
            accumulatedPhaseElapsedMs = 0L,
            bootCountAtStart = 2,
            lastCheckpointElapsedMs = 100_000L,
            isPaused = false
        )
    )

    private fun writeRawLegacyState(hasActive: Boolean = true, state: FocusRuntimeState = sampleState()) {
        prefs.edit().apply {
            clear()
            putBoolean(FocusCheckpointStore.KEY_HAS_ACTIVE, hasActive)
            putLong("session_id", state.sessionId)
            putString("mode", state.config.mode.name)
            putLong("timer_duration_ms", state.config.timerDurationMs)
            putInt("max_breaks", state.config.maxBreaksAllowed)
            putLong("manual_break_config_ms", state.config.manualBreakDurationMs)
            putLong("pomo_focus_ms", state.config.pomodoroFocusMs)
            putLong("pomo_short_ms", state.config.pomodoroShortBreakMs)
            putLong("pomo_long_ms", state.config.pomodoroLongBreakMs)
            putInt("pomo_rounds", state.config.pomodoroTotalRounds)
            putLong("tag_id", state.config.tagId)
            putString("tag_name", state.config.tagName)
            putStringSet("blocked_packages", HashSet(state.config.blockedPackages))
            putStringSet("allowed_study_packages", HashSet(state.config.allowedStudyPackages))
            putBoolean("ultra_strict", state.config.ultraFocus.strictMode)
            putBoolean("ultra_yt", state.config.ultraFocus.youtubeStudyMode)
            putBoolean("ultra_uninstall", state.config.ultraFocus.uninstallProtection)
            putBoolean("ultra_dnd", state.config.ultraFocus.blockNotifications)
            putBoolean("ultra_home", state.config.ultraFocus.blockHomeScreen)
            putString("pomo_phase", state.pomodoroPhase.name)
            putInt("current_round", state.currentRound)
            putInt("completed_rounds", state.completedFocusRounds)
            putBoolean("is_manual_break", state.isOnManualBreak)
            putLong("manual_break_ms", state.manualBreakTargetMs)
            putInt("breaks_taken", state.breaksTaken)
            putBoolean("is_paused", state.isPaused)
            putInt("pause_count", state.pauseCount)
            putLong("phase_target_ms", state.phaseTargetMs)
            putLong("phase_elapsed_ms", state.phaseElapsedMs)
            putLong("total_focus_elapsed_ms", state.totalFocusElapsedMs)
            putLong("start_wall_ms", state.startWallMs)
            putLong("clock_start_elapsed", state.clockState.phaseStartElapsedMs)
            putLong("clock_accum_elapsed", state.clockState.accumulatedPhaseElapsedMs)
            putInt("clock_boot_count", state.clockState.bootCountAtStart)
            putLong("clock_last_checkpoint", state.clockState.lastCheckpointElapsedMs)
        }.commit()
    }

    @Test
    fun saveRunning_andRead_roundTripsV2State() {
        val state = sampleState()
        store.saveRunning("inst-1", state)

        assertEquals(FocusCheckpointStore.CURRENT_VERSION, prefs.getInt(FocusCheckpointStore.KEY_VERSION, -1))
        assertEquals(FocusCheckpointPhase.RUNNING.name, prefs.getString(FocusCheckpointStore.KEY_RECORD_PHASE, null))
        assertTrue(prefs.getBoolean(FocusCheckpointStore.KEY_HAS_ACTIVE, false))

        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Running)
        read as FocusCheckpointRead.Running
        assertEquals("inst-1", read.instanceId)
        assertEquals(state, read.state)
    }

    @Test
    fun saveFinishing_persist_setsHasActiveFalse_andReadsAsFinishingNeverRunning() {
        val state = sampleState()
        val pending = PendingFocusFinish(
            instanceId = "inst-finish-1",
            finalState = state,
            endWallMs = state.startWallMs + 1_500_000L,
            completedNaturally = true,
            kind = FocusFinishKind.PERSIST,
            terminalStatus = FocusSessionStatus.COMPLETED
        )

        store.saveFinishing(pending)
        assertFalse(prefs.getBoolean(FocusCheckpointStore.KEY_HAS_ACTIVE, true))
        assertEquals(FocusCheckpointPhase.FINISHING.name, prefs.getString(FocusCheckpointStore.KEY_RECORD_PHASE, null))

        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Finishing)
        assertEquals(pending, (read as FocusCheckpointRead.Finishing).pending)
    }

    @Test
    fun saveFinishing_discard_setsHasActiveFalse_andReadsAsFinishing() {
        val state = sampleState(mode = FocusMode.TIMER, strictMode = false)
        val pending = PendingFocusFinish(
            instanceId = "inst-discard-1",
            finalState = state.copy(totalFocusElapsedMs = 30_000L),
            endWallMs = state.startWallMs + 30_000L,
            completedNaturally = false,
            kind = FocusFinishKind.DISCARD,
            terminalStatus = null
        )

        store.saveFinishing(pending)
        assertFalse(prefs.getBoolean(FocusCheckpointStore.KEY_HAS_ACTIVE, true))
        assertNull(prefs.getString(FocusCheckpointStore.KEY_FINISH_STATUS, null))

        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Finishing)
        assertEquals(pending, (read as FocusCheckpointRead.Finishing).pending)
    }

    @Test
    fun saveFinishing_rejectsInvalidKindStatusCombinations() {
        val state = sampleState()

        val discardWithStatus = runCatching {
            store.saveFinishing(
                PendingFocusFinish(
                    instanceId = "bad-1",
                    finalState = state,
                    endWallMs = state.startWallMs + 10_000L,
                    completedNaturally = false,
                    kind = FocusFinishKind.DISCARD,
                    terminalStatus = FocusSessionStatus.ABANDONED
                )
            )
        }
        assertTrue(discardWithStatus.exceptionOrNull() is IllegalArgumentException)

        val persistWithNull = runCatching {
            store.saveFinishing(
                PendingFocusFinish(
                    instanceId = "bad-2",
                    finalState = state,
                    endWallMs = state.startWallMs + 10_000L,
                    completedNaturally = true,
                    kind = FocusFinishKind.PERSIST,
                    terminalStatus = null
                )
            )
        }
        assertTrue(persistWithNull.exceptionOrNull() is IllegalArgumentException)

        val persistWithRunning = runCatching {
            store.saveFinishing(
                PendingFocusFinish(
                    instanceId = "bad-3",
                    finalState = state,
                    endWallMs = state.startWallMs + 10_000L,
                    completedNaturally = true,
                    kind = FocusFinishKind.PERSIST,
                    terminalStatus = FocusSessionStatus.RUNNING
                )
            )
        }
        assertTrue(persistWithRunning.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun legacyV1_activeCheckpoint_decodesAsRunning() {
        val state = sampleState()
        writeRawLegacyState(hasActive = true, state = state)

        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Running)
        read as FocusCheckpointRead.Running
        assertEquals("legacy-${state.sessionId}-${state.startWallMs}", read.instanceId)
        assertEquals(state, read.state)
    }

    @Test
    fun legacyV1_inactiveCheckpoint_decodesAsMissing() {
        writeRawLegacyState(hasActive = false)
        assertEquals(FocusCheckpointRead.Missing, store.read())
    }

    @Test
    fun missingRequiredIdentityOrTimingFields_returnCorruptWithoutDefaults() {
        val state = sampleState()

        // Missing session_id
        store.saveRunning("inst-missing-1", state)
        prefs.edit().remove("session_id").commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)

        // Missing start_wall_ms
        store.saveRunning("inst-missing-2", state)
        prefs.edit().remove("start_wall_ms").commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)

        // Missing phase_target_ms
        store.saveRunning("inst-missing-3", state)
        prefs.edit().remove("phase_target_ms").commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)

        // Mismatched has_active on RUNNING
        store.saveRunning("inst-mismatch", state)
        prefs.edit().putBoolean(FocusCheckpointStore.KEY_HAS_ACTIVE, false).commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)
    }

    @Test
    fun strictStopwatchCheckpoint_returnsCorrupt() {
        val stopwatch = sampleState(mode = FocusMode.STOPWATCH, strictMode = false)
        store.saveRunning("inst-sw", stopwatch)
        prefs.edit().putBoolean("ultra_strict", true).commit()

        val read = store.read()
        assertTrue(read is FocusCheckpointRead.Corrupt)
    }

    @Test
    fun wrongPrefType_orInvalidEnum_returnsCorrupt() {
        val state = sampleState()

        store.saveRunning("inst-type", state)
        prefs.edit().putString("session_id", "not-a-long").commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)

        store.saveRunning("inst-enum", state)
        prefs.edit().putString("mode", "UNKNOWN_MODE").commit()
        assertTrue(store.read() is FocusCheckpointRead.Corrupt)
    }

    @Test
    fun unsupportedVersion_returnsUnsupportedVersionAndPreservesData() {
        val state = sampleState()
        store.saveRunning("inst-future", state)
        prefs.edit().putInt(FocusCheckpointStore.KEY_VERSION, 99).commit()

        val read = store.read()
        assertEquals(FocusCheckpointRead.UnsupportedVersion(99), read)
        assertFalse(store.clearIfInstanceMatches("inst-future"))
        assertEquals(99, prefs.getInt(FocusCheckpointStore.KEY_VERSION, -1))
        assertEquals("inst-future", prefs.getString(FocusCheckpointStore.KEY_INSTANCE_ID, null))
    }

    @Test
    fun clearIfInstanceMatches_onlyClearsMatchingInstance() {
        val state = sampleState()
        store.saveRunning("inst-a", state)

        assertFalse(store.clearIfInstanceMatches("inst-b"))
        assertNotNull(prefs.getString(FocusCheckpointStore.KEY_INSTANCE_ID, null))

        assertTrue(store.clearIfInstanceMatches("inst-a"))
        assertEquals(FocusCheckpointRead.Missing, store.read())
    }

    @Test
    fun failedCommit_throwsFocusCheckpointPersistenceException() {
        val failingPrefs = FailingCommitSharedPreferences(prefs)
        val failingStore = FocusCheckpointStore(failingPrefs)

        val saveResult = runCatching { failingStore.saveRunning("inst-fail", sampleState()) }
        assertTrue(saveResult.exceptionOrNull() is FocusCheckpointPersistenceException)

        val clearResult = runCatching { failingStore.clearChecked() }
        assertTrue(clearResult.exceptionOrNull() is FocusCheckpointPersistenceException)
    }

    private class FailingCommitSharedPreferences(
        private val delegate: SharedPreferences
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = FailingCommitEditor(delegate.edit())
    }

    private class FailingCommitEditor(
        private val delegate: SharedPreferences.Editor
    ) : SharedPreferences.Editor by delegate {
        override fun commit(): Boolean = false
    }
}
