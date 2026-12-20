package com.example.gemvault

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.gemvault.data.local.ThemeAppearanceMode
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createRepo(): UserPreferencesRepository {
        val file = tempFolder.newFile("test_prefs.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        return UserPreferencesRepository(dataStore)
    }

    @Test
    fun defaultsMatchSpec() = runTest {
        val repo = createRepo()
        val prefs = repo.userPreferences.first()
        assertEquals(0, prefs.onboardingStep)
        assertFalse(prefs.onboardingCompleted)
        assertEquals(UserPreferences.DEFAULT_EXAM, prefs.selectedExam)
        assertEquals(UserPreferences.DEFAULT_TARGET_YEAR, prefs.targetYear)
        assertEquals(480, prefs.dailyFocusGoalMinutes)
        assertEquals("obsidian_forest", prefs.selectedThemeId)
        assertEquals("none", prefs.selectedAudioId)
        assertEquals(ThemeAppearanceMode.DARK, prefs.appearanceMode)
    }

    @Test
    fun onboardingStepAndPreferencesPersistAcrossUpdates() = runTest {
        val repo = createRepo()
        repo.setOnboardingStep(1)
        repo.setExamAndTargetYear("GATE", 2028)
        repo.setDailyFocusGoalMinutes(600)
        repo.setSelectedThemeId("aurora_mint")
        repo.setSelectedAudioId("brown_noise")
        repo.setAppearanceMode(ThemeAppearanceMode.LIGHT)

        val mid = repo.userPreferences.first()
        assertEquals(1, mid.onboardingStep)
        assertFalse(mid.onboardingCompleted)
        assertEquals("GATE", mid.selectedExam)
        assertEquals(2028, mid.targetYear)
        assertEquals(600, mid.dailyFocusGoalMinutes)
        assertEquals("aurora_mint", mid.selectedThemeId)
        assertEquals("brown_noise", mid.selectedAudioId)
        assertEquals(ThemeAppearanceMode.LIGHT, mid.appearanceMode)

        repo.completeOnboarding()
        val done = repo.userPreferences.first()
        assertTrue(done.onboardingCompleted)
        assertEquals(UserPreferencesRepository.MAX_ONBOARDING_STEP, done.onboardingStep)
    }
}
