package com.example.gemvault.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.ui.theme.GemVaultAccentPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.gemVaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "gemvault_user_prefs"
)

enum class ThemeAppearanceMode(val key: String) {
    DARK("dark"),
    LIGHT("light"),
    SYSTEM("system");

    companion object {
        fun fromKey(key: String?): ThemeAppearanceMode =
            entries.firstOrNull { it.key == key } ?: DARK
    }
}

data class UserPreferences(
    val onboardingStep: Int = 0,
    val onboardingCompleted: Boolean = false,
    val selectedExam: String = DEFAULT_EXAM,
    val targetYear: Int = DEFAULT_TARGET_YEAR,
    val dailyFocusGoalMinutes: Int = DEFAULT_DAILY_FOCUS_GOAL_MINUTES,
    val selectedThemeId: String = GemVaultAccentPreset.OBSIDIAN_FOREST.id,
    val selectedFocusWallpaperId: String = DEFAULT_FOCUS_WALLPAPER_ID,
    val selectedAudioId: String = DEFAULT_AUDIO_ID,
    val ambientAudioVolume: Float = DEFAULT_AMBIENT_VOLUME,
    val focusBlockedPackages: Set<String> = emptySet(),
    val appearanceMode: ThemeAppearanceMode = ThemeAppearanceMode.DARK,
    val youtubeStudyModeEnabled: Boolean = false,
    val youtubeBlockHomeFeed: Boolean = false,
    val blockWebsitesEnabled: Boolean = false,
    val browserStudyModeEnabled: Boolean = false,
    val adultContentFilterEnabled: Boolean = false,
    val strictBlockUninstall: Boolean = false,
    val strictBlockSplitScreen: Boolean = false,
    val strictBlockFloatingWindow: Boolean = false,
    val guidedOverlayEnabled: Boolean = true,
    val studyHomeAllowedPackages: Set<String> = emptySet(),
    val studyHomeInitialized: Boolean = false,
    val appLimitPolicies: Map<String, AppLimitPolicy> = emptyMap(),
    val schedulePolicies: Map<Long, ScheduleExtraPolicy> = emptyMap()
) {
    companion object {
        const val DEFAULT_EXAM = "JEE"
        const val DEFAULT_TARGET_YEAR = 2027
        const val DEFAULT_DAILY_FOCUS_GOAL_MINUTES = 480
        const val DEFAULT_AUDIO_ID = "none"
        const val DEFAULT_FOCUS_WALLPAPER_ID = "green_aurora"
        const val DEFAULT_AMBIENT_VOLUME = 0.65f
    }
}

class UserPreferencesRepository(
    private val dataStore: DataStore<Preferences>
) {

    val userPreferences: Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserPreferences(
                onboardingStep = prefs[Keys.ONBOARDING_STEP] ?: 0,
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
                selectedExam = prefs[Keys.SELECTED_EXAM] ?: UserPreferences.DEFAULT_EXAM,
                targetYear = prefs[Keys.TARGET_YEAR] ?: UserPreferences.DEFAULT_TARGET_YEAR,
                dailyFocusGoalMinutes = (prefs[Keys.DAILY_FOCUS_GOAL_MINUTES]
                    ?: UserPreferences.DEFAULT_DAILY_FOCUS_GOAL_MINUTES).coerceIn(15, 1440),
                selectedThemeId = prefs[Keys.SELECTED_THEME_ID]
                    ?: GemVaultAccentPreset.OBSIDIAN_FOREST.id,
                selectedFocusWallpaperId = prefs[Keys.SELECTED_FOCUS_WALLPAPER_ID]
                    ?: UserPreferences.DEFAULT_FOCUS_WALLPAPER_ID,
                selectedAudioId = prefs[Keys.SELECTED_AUDIO_ID] ?: UserPreferences.DEFAULT_AUDIO_ID,
                ambientAudioVolume = (prefs[Keys.AMBIENT_AUDIO_VOLUME]
                    ?: UserPreferences.DEFAULT_AMBIENT_VOLUME).coerceIn(0f, 1f),
                focusBlockedPackages = prefs[Keys.FOCUS_BLOCKED_PACKAGES] ?: emptySet(),
                appearanceMode = ThemeAppearanceMode.fromKey(prefs[Keys.APPEARANCE_MODE]),
                youtubeStudyModeEnabled = prefs[Keys.YOUTUBE_STUDY_MODE_ENABLED] ?: false,
                youtubeBlockHomeFeed = prefs[Keys.YOUTUBE_BLOCK_HOME_FEED] ?: false,
                blockWebsitesEnabled = prefs[Keys.BLOCK_WEBSITES_ENABLED] ?: false,
                browserStudyModeEnabled = prefs[Keys.BROWSER_STUDY_MODE_ENABLED] ?: false,
                adultContentFilterEnabled = prefs[Keys.ADULT_CONTENT_FILTER_ENABLED] ?: false,
                strictBlockUninstall = prefs[Keys.STRICT_BLOCK_UNINSTALL] ?: false,
                strictBlockSplitScreen = prefs[Keys.STRICT_BLOCK_SPLIT_SCREEN] ?: false,
                strictBlockFloatingWindow = prefs[Keys.STRICT_BLOCK_FLOATING_WINDOW] ?: false,
                guidedOverlayEnabled = prefs[Keys.GUIDED_OVERLAY_ENABLED] ?: true,
                studyHomeAllowedPackages = prefs[Keys.STUDY_HOME_ALLOWED_PACKAGES] ?: emptySet(),
                studyHomeInitialized = prefs[Keys.STUDY_HOME_INITIALIZED] ?: false,
                appLimitPolicies = AppLimitPolicy.decodeMap(prefs[Keys.APP_LIMIT_POLICIES_JSON]),
                schedulePolicies = ScheduleExtraPolicy.decodeMap(prefs[Keys.SCHEDULE_POLICIES_JSON])
            )
        }

    suspend fun setOnboardingStep(step: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_STEP] = step.coerceIn(0, MAX_ONBOARDING_STEP)
        }
    }

    suspend fun completeOnboarding() {
        dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_STEP] = MAX_ONBOARDING_STEP
            prefs[Keys.ONBOARDING_COMPLETED] = true
        }
    }

    suspend fun skipOnboarding() {
        dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = true
        }
    }

    suspend fun resetOnboardingForReview() {
        dataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_STEP] = 0
            prefs[Keys.ONBOARDING_COMPLETED] = false
        }
    }

    suspend fun setExamAndTargetYear(exam: String, targetYear: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.SELECTED_EXAM] = exam.ifBlank { UserPreferences.DEFAULT_EXAM }
            prefs[Keys.TARGET_YEAR] = targetYear
        }
    }

    suspend fun setDailyFocusGoalMinutes(minutes: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.DAILY_FOCUS_GOAL_MINUTES] = minutes.coerceIn(15, 1440)
        }
    }

    suspend fun setSelectedThemeId(themeId: String) {
        dataStore.edit { prefs ->
            prefs[Keys.SELECTED_THEME_ID] = themeId
        }
    }

    suspend fun setSelectedAudioId(audioId: String) {
        dataStore.edit { prefs ->
            prefs[Keys.SELECTED_AUDIO_ID] = audioId
        }
    }

    suspend fun setSelectedFocusWallpaperId(wallpaperId: String) {
        dataStore.edit { prefs ->
            prefs[Keys.SELECTED_FOCUS_WALLPAPER_ID] = wallpaperId
        }
    }

    suspend fun setAmbientAudioVolume(volume: Float) {
        dataStore.edit { prefs ->
            prefs[Keys.AMBIENT_AUDIO_VOLUME] = volume.coerceIn(0f, 1f)
        }
    }

    suspend fun setFocusBlockedPackages(packages: Set<String>) {
        dataStore.edit { prefs ->
            prefs[Keys.FOCUS_BLOCKED_PACKAGES] = packages
        }
    }

    suspend fun setAppearanceMode(mode: ThemeAppearanceMode) {
        dataStore.edit { prefs ->
            prefs[Keys.APPEARANCE_MODE] = mode.key
        }
    }

    suspend fun setYoutubeStudyModeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.YOUTUBE_STUDY_MODE_ENABLED] = enabled
        }
    }

    suspend fun setYoutubeBlockHomeFeed(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.YOUTUBE_BLOCK_HOME_FEED] = enabled
        }
    }

    suspend fun setBlockWebsitesEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.BLOCK_WEBSITES_ENABLED] = enabled
        }
    }

    suspend fun setBrowserStudyModeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.BROWSER_STUDY_MODE_ENABLED] = enabled
        }
    }

    suspend fun setAdultContentFilterEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.ADULT_CONTENT_FILTER_ENABLED] = enabled
        }
    }

    suspend fun setStrictBlockUninstall(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_BLOCK_UNINSTALL] = enabled
        }
    }

    suspend fun setStrictBlockSplitScreen(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_BLOCK_SPLIT_SCREEN] = enabled
        }
    }

    suspend fun setStrictBlockFloatingWindow(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.STRICT_BLOCK_FLOATING_WINDOW] = enabled
        }
    }

    suspend fun setGuidedOverlayEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.GUIDED_OVERLAY_ENABLED] = enabled
        }
    }

    suspend fun setStudyHomeAllowedPackages(packages: Set<String>) {
        dataStore.edit { prefs ->
            prefs[Keys.STUDY_HOME_ALLOWED_PACKAGES] = packages
            prefs[Keys.STUDY_HOME_INITIALIZED] = true
        }
    }

    suspend fun upsertAppLimitPolicy(policy: AppLimitPolicy) {
        dataStore.edit { prefs ->
            val current = AppLimitPolicy.decodeMap(prefs[Keys.APP_LIMIT_POLICIES_JSON]).toMutableMap()
            current[policy.packageName] = policy.normalized()
            prefs[Keys.APP_LIMIT_POLICIES_JSON] = AppLimitPolicy.encodeMap(current)
        }
    }

    suspend fun removeAppLimitPolicy(packageName: String) {
        dataStore.edit { prefs ->
            val current = AppLimitPolicy.decodeMap(prefs[Keys.APP_LIMIT_POLICIES_JSON]).toMutableMap()
            if (current.remove(packageName) != null) {
                prefs[Keys.APP_LIMIT_POLICIES_JSON] = AppLimitPolicy.encodeMap(current)
            }
        }
    }

    suspend fun consumeEmergencyUse(packageName: String, todayDayKey: String): Boolean {
        var granted = false
        dataStore.edit { prefs ->
            val current = AppLimitPolicy.decodeMap(prefs[Keys.APP_LIMIT_POLICIES_JSON]).toMutableMap()
            val existing = current[packageName]?.reconcileForDay(todayDayKey) ?: return@edit
            if (existing.canUseEmergencyPass(todayDayKey)) {
                current[packageName] = existing.copy(
                    emergencyUsesUsedToday = (existing.emergencyUsesUsedToday + 1)
                        .coerceAtMost(AppLimitPolicy.MAX_EMERGENCY_USES),
                    lastResetDayKey = todayDayKey
                )
                prefs[Keys.APP_LIMIT_POLICIES_JSON] = AppLimitPolicy.encodeMap(current)
                granted = true
            }
        }
        return granted
    }

    suspend fun resetAppLimitPoliciesForDayIfNeeded(todayDayKey: String) {
        dataStore.edit { prefs ->
            val current = AppLimitPolicy.decodeMap(prefs[Keys.APP_LIMIT_POLICIES_JSON])
            if (current.isEmpty()) return@edit
            var changed = false
            val reconciled = current.mapValues { (_, policy) ->
                val next = policy.reconcileForDay(todayDayKey)
                if (next != policy) changed = true
                next
            }
            if (changed) {
                prefs[Keys.APP_LIMIT_POLICIES_JSON] = AppLimitPolicy.encodeMap(reconciled)
            }
        }
    }

    val confirmedOemHealthSteps: Flow<Set<String>> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs[Keys.OEM_HEALTH_CONFIRMED_STEPS] ?: emptySet() }

    suspend fun setOemHealthStepConfirmed(stepId: String, confirmed: Boolean) {
        if (stepId.isBlank()) return
        dataStore.edit { prefs ->
            val current = prefs[Keys.OEM_HEALTH_CONFIRMED_STEPS]?.toMutableSet() ?: mutableSetOf()
            if (confirmed) {
                current.add(stepId)
            } else {
                current.remove(stepId)
            }
            prefs[Keys.OEM_HEALTH_CONFIRMED_STEPS] = current
        }
    }

    suspend fun clearOemHealthConfirmations() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.OEM_HEALTH_CONFIRMED_STEPS)
        }
    }

    suspend fun upsertSchedulePolicy(policy: ScheduleExtraPolicy) {
        if (policy.scheduleId <= 0L) return
        dataStore.edit { prefs ->
            val current = ScheduleExtraPolicy.decodeMap(prefs[Keys.SCHEDULE_POLICIES_JSON]).toMutableMap()
            current[policy.scheduleId] = policy.normalized()
            prefs[Keys.SCHEDULE_POLICIES_JSON] = ScheduleExtraPolicy.encodeMap(current)
        }
    }

    suspend fun removeSchedulePolicy(scheduleId: Long) {
        dataStore.edit { prefs ->
            val current = ScheduleExtraPolicy.decodeMap(prefs[Keys.SCHEDULE_POLICIES_JSON]).toMutableMap()
            if (current.remove(scheduleId) != null) {
                prefs[Keys.SCHEDULE_POLICIES_JSON] = ScheduleExtraPolicy.encodeMap(current)
            }
        }
    }

    private object Keys {
        val ONBOARDING_STEP = intPreferencesKey("onboarding_step")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val SELECTED_EXAM = stringPreferencesKey("selected_exam")
        val TARGET_YEAR = intPreferencesKey("target_year")
        val DAILY_FOCUS_GOAL_MINUTES = intPreferencesKey("daily_focus_goal_minutes")
        val SELECTED_THEME_ID = stringPreferencesKey("selected_theme_id")
        val SELECTED_FOCUS_WALLPAPER_ID = stringPreferencesKey("selected_focus_wallpaper_id")
        val SELECTED_AUDIO_ID = stringPreferencesKey("selected_audio_id")
        val AMBIENT_AUDIO_VOLUME = floatPreferencesKey("ambient_audio_volume")
        val FOCUS_BLOCKED_PACKAGES = stringSetPreferencesKey("focus_blocked_packages")
        val APPEARANCE_MODE = stringPreferencesKey("appearance_mode")
        val YOUTUBE_STUDY_MODE_ENABLED = booleanPreferencesKey("youtube_study_mode_enabled")
        val YOUTUBE_BLOCK_HOME_FEED = booleanPreferencesKey("youtube_block_home_feed")
        val BLOCK_WEBSITES_ENABLED = booleanPreferencesKey("block_websites_enabled")
        val BROWSER_STUDY_MODE_ENABLED = booleanPreferencesKey("browser_study_mode_enabled")
        val ADULT_CONTENT_FILTER_ENABLED = booleanPreferencesKey("adult_content_filter_enabled")
        val STRICT_BLOCK_UNINSTALL = booleanPreferencesKey("strict_block_uninstall")
        val STRICT_BLOCK_SPLIT_SCREEN = booleanPreferencesKey("strict_block_split_screen")
        val STRICT_BLOCK_FLOATING_WINDOW = booleanPreferencesKey("strict_block_floating_window")
        val GUIDED_OVERLAY_ENABLED = booleanPreferencesKey("guided_overlay_enabled")
        val STUDY_HOME_ALLOWED_PACKAGES = stringSetPreferencesKey("study_home_allowed_packages")
        val STUDY_HOME_INITIALIZED = booleanPreferencesKey("study_home_initialized")
        val APP_LIMIT_POLICIES_JSON = stringPreferencesKey("app_limit_policies_json")
        val SCHEDULE_POLICIES_JSON = stringPreferencesKey("schedule_policies_json")
        val OEM_HEALTH_CONFIRMED_STEPS = stringSetPreferencesKey("oem_health_confirmed_steps")
    }

    companion object {
        const val MAX_ONBOARDING_STEP = 4

        val EXAM_OPTIONS = listOf(
            "JEE",
            "NEET",
            "HSC Boards",
            "UGEE",
            "GATE",
            "Deep Work"
        )

        fun create(context: Context): UserPreferencesRepository =
            UserPreferencesRepository(context.applicationContext.gemVaultDataStore)
    }
}
