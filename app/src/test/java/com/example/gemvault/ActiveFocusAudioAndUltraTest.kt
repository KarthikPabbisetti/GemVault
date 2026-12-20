package com.example.gemvault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.service.ProceduralFocusAudioSynthesizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActiveFocusAudioAndUltraTest {

    @Test
    fun ambientTracksContainAllEightFreeTracks_andProceduralSynthesizerGeneratesValidLoops() {
        assertEquals(
            listOf(
                "No music",
                "Lofi Beats",
                "Deep Focus Ambience",
                "Rain Focus Ambience",
                "Cafe Jazz",
                "Brown Noise",
                "Pink Noise",
                "Binaural Beats"
            ),
            AmbientTrack.entries.map { it.displayName }
        )

        val brownSamples = ProceduralFocusAudioSynthesizer.synthesizeLoopSamples(AmbientTrack.BROWN_NOISE)
        assertEquals(ProceduralFocusAudioSynthesizer.LOOP_SAMPLE_COUNT, brownSamples.size)
        assertTrue(brownSamples.any { it != 0.toShort() })
        // Seamless loop seam: start & end match closely
        val seamDiff = kotlin.math.abs(brownSamples.first().toInt() - brownSamples.last().toInt())
        assertTrue("Expected smooth loop boundary, diff=$seamDiff", seamDiff < 200)

        assertEquals(0, ProceduralFocusAudioSynthesizer.synthesizeLoopSamples(AmbientTrack.NONE).size)
    }

    @Test
    fun updateActiveUltraFocus_updatesLiveEnforcement_andLocksStrictModeUntilTimerEnds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)

        // Ensure clean state before starting
        if (coordinator.runtimeState.value != null) {
            coordinator.stopSession(completedNaturally = false)
        }

        val started = coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                blockedPackages = setOf("com.google.android.youtube"),
                ultraFocus = UltraFocusConfig()
            )
        )
        assertFalse(started.config.ultraFocus.strictMode)

        // Pause session first, then enable Strict Mode live mid-session -> auto-resumes & locks
        coordinator.togglePause()
        assertTrue(coordinator.runtimeState.value?.isPaused == true)

        val afterStrictOn = coordinator.updateActiveUltraFocus(
            UltraFocusConfig(
                strictMode = true,
                youtubeStudyMode = true,
                blockHomeScreen = true
            )
        )
        assertNotNull(afterStrictOn)
        assertTrue(afterStrictOn!!.config.ultraFocus.strictMode)
        assertTrue(afterStrictOn.config.ultraFocus.youtubeStudyMode)
        assertTrue(afterStrictOn.config.ultraFocus.blockHomeScreen)
        assertFalse(afterStrictOn.isPaused)
        assertFalse(afterStrictOn.canPause)
        assertFalse(afterStrictOn.canQuitEarly)
        assertTrue(DirectBootLockStore.hasActiveStrictLock(context))

        // Attempting to turn Strict Mode OFF mid-session MUST be rejected
        val afterAttemptOff = coordinator.updateActiveUltraFocus(
            afterStrictOn.config.ultraFocus.copy(strictMode = false)
        )
        assertTrue(afterAttemptOff!!.config.ultraFocus.strictMode)

        // Complete naturally clears strict lock & session
        coordinator.stopSession(completedNaturally = true)
        assertFalse(DirectBootLockStore.hasActiveStrictLock(context))
    }
}
