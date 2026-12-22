package com.example.gemvault

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration as WorkConfiguration
import androidx.work.WorkManager
import java.time.Duration
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.focus.FocusCheckpointRead
import com.example.gemvault.focus.FocusCheckpointStore
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.ui.GemVaultViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudyHomeAllowlistTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultStudyHomePackages_includesVerifiedStudyAndAiApps_andExcludesGemVaultAndShopping() {
        val installed = setOf(
            "com.example.gemvault",
            "digital.allen.study",
            "in.allen.allenapp",
            "com.allen.digital",
            "xyz.penpencil.physicswala",
            "com.google.android.apps.bard",
            "com.openai.chatgpt",
            "com.anthropic.claude",
            "com.google.android.apps.nbu.files",
            "com.google.android.documentsui",
            "com.ichi2.anki",
            "notion.id",
            "md.obsidian",
            "com.amazon.mShop.android.shopping",
            "com.flipkart.android",
            "com.instagram.android"
        )

        val defaults = AppCategoryClassifier.defaultStudyHomePackages(installed)

        assertTrue("digital.allen.study" in defaults)
        assertTrue("in.allen.allenapp" in defaults)
        assertTrue("com.allen.digital" in defaults)
        assertTrue("xyz.penpencil.physicswala" in defaults)
        assertTrue("com.google.android.apps.bard" in defaults)
        assertTrue("com.openai.chatgpt" in defaults)
        assertTrue("com.anthropic.claude" in defaults)
        assertTrue("com.google.android.apps.nbu.files" in defaults)
        assertTrue("com.google.android.documentsui" in defaults)
        assertTrue("com.ichi2.anki" in defaults)
        assertTrue("notion.id" in defaults)
        assertTrue("md.obsidian" in defaults)

        assertFalse("com.example.gemvault" in defaults)
        assertFalse("com.amazon.mShop.android.shopping" in defaults)
        assertFalse("com.flipkart.android" in defaults)
        assertFalse("com.instagram.android" in defaults)
    }

    @Test
    fun userPreferencesRepository_persistsStudyHomeAllowedPackagesAndInitializedFlag() = runTest {
        val file = tempFolder.newFile("study_home_prefs.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        val repo = UserPreferencesRepository(dataStore)

        val initial = repo.userPreferences.first()
        assertFalse(initial.studyHomeInitialized)
        assertTrue(initial.studyHomeAllowedPackages.isEmpty())

        val allowed = setOf("digital.allen.study", "xyz.penpencil.physicswala", "com.google.android.apps.bard")
        repo.setStudyHomeAllowedPackages(allowed)

        val updated = repo.userPreferences.first()
        assertTrue(updated.studyHomeInitialized)
        assertEquals(allowed, updated.studyHomeAllowedPackages)
    }

    @Test
    fun allowlistEnforcement_blocksNonAllowedApps_allowsStudyAndEssentialApps_andExitsCleanlyOnStop() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        if (coordinator.runtimeState.value != null) {
            coordinator.stopSession(completedNaturally = false)
        }

        val allowedStudy = setOf(
            "digital.allen.study",
            "xyz.penpencil.physicswala",
            "com.google.android.apps.bard"
        )

        // Start session with blockHomeScreen=true and youtubeStudyMode=true while YouTube was in blockedPackages:
        // consistency must keep YouTube in allowedStudyPackages and remove it from blockedPackages.
        val started = coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                blockedPackages = setOf(ShortsDetectionRules.YOUTUBE_PACKAGE, "com.instagram.android"),
                allowedStudyPackages = allowedStudy,
                ultraFocus = UltraFocusConfig(
                    blockHomeScreen = true,
                    youtubeStudyMode = true
                )
            )
        )

        assertTrue(ShortsDetectionRules.YOUTUBE_PACKAGE in started.config.allowedStudyPackages)
        assertFalse(ShortsDetectionRules.YOUTUBE_PACKAGE in started.config.blockedPackages)

        // CheckpointStore round-trips allowedStudyPackages
        val checkpointStore = FocusCheckpointStore(context)
        val reloaded = (checkpointStore.read() as? FocusCheckpointRead.Running)?.state
        assertEquals(started.config.allowedStudyPackages, reloaded?.config?.allowedStudyPackages)

        // Shopping & social apps NOT in allowedStudyPackages must be blocked even if not in blockedPackages
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.amazon.mShop.android.shopping",
                isAlwaysAllowed = false
            )
        )
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.flipkart.android",
                isAlwaysAllowed = false
            )
        )
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.instagram.android",
                isAlwaysAllowed = false
            )
        )

        // Allowed study apps pass cleanly
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "digital.allen.study",
                isAlwaysAllowed = false
            )
        )
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "xyz.penpencil.physicswala",
                isAlwaysAllowed = false
            )
        )
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.google.android.apps.bard",
                isAlwaysAllowed = false
            )
        )

        // Always-Allowed apps (Dialer / UPI) pass cleanly
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.google.android.dialer",
                isAlwaysAllowed = AppCategoryClassifier.isAlwaysAllowed("com.google.android.dialer", null)
            )
        )
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = "com.google.android.apps.nbu.paisa.user",
                isAlwaysAllowed = AppCategoryClassifier.isAlwaysAllowed("com.google.android.apps.nbu.paisa.user", null)
            )
        )

        // YouTube is allowed for Study Mode when youtubeStudyMode=true + blockHomeScreen=true
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = started,
                packageName = ShortsDetectionRules.YOUTUBE_PACKAGE,
                isAlwaysAllowed = false
            )
        )

        // Ending the session immediately clears runtimeState, strict lock, and disables allowlist blocking
        coordinator.stopSession(completedNaturally = true)
        assertNull(coordinator.runtimeState.value)
        assertFalse(DirectBootLockStore.hasActiveStrictLock(context))
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = coordinator.runtimeState.value,
                packageName = "com.amazon.mShop.android.shopping",
                isAlwaysAllowed = false
            )
        )
    }

    @Test
    fun standardBlocklistMode_andSanitizerBehavior_preserveExpectedPrecedence() {
        val sanitizedStudyHome = GemVaultViewModel.sanitizeSessionConfigForUltraFocus(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                blockedPackages = setOf(ShortsDetectionRules.YOUTUBE_PACKAGE, "com.instagram.android"),
                allowedStudyPackages = setOf("digital.allen.study"),
                ultraFocus = UltraFocusConfig(
                    blockHomeScreen = true,
                    youtubeStudyMode = true
                )
            )
        )
        assertTrue(sanitizedStudyHome.ultraFocus.youtubeStudyMode)
        assertTrue(ShortsDetectionRules.YOUTUBE_PACKAGE in sanitizedStudyHome.allowedStudyPackages)
        assertFalse(ShortsDetectionRules.YOUTUBE_PACKAGE in sanitizedStudyHome.blockedPackages)

        // When blockHomeScreen=false, only packages in blockedPackages are blocked
        val nonStudyHomeRuntime = FocusRuntimeState(
            sessionId = 2L,
            config = FocusSessionConfig(
                blockedPackages = setOf("com.instagram.android"),
                allowedStudyPackages = setOf("digital.allen.study"),
                ultraFocus = UltraFocusConfig(blockHomeScreen = false)
            ),
            phaseTargetMs = 25 * 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(1_000L, 0L, 1, 1_000L, false)
        )
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = nonStudyHomeRuntime,
                packageName = "com.instagram.android",
                isAlwaysAllowed = false
            )
        )
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = nonStudyHomeRuntime,
                packageName = "com.amazon.mShop.android.shopping",
                isAlwaysAllowed = false
            )
        )
    }

    @Test
    fun systemHelpersAndSettingsPassAllowlist_whilePackageInstallerRemainsProtected() {
        val studyHomeRuntime = FocusRuntimeState(
            sessionId = 3L,
            config = FocusSessionConfig(
                allowedStudyPackages = setOf("digital.allen.study"),
                ultraFocus = UltraFocusConfig(blockHomeScreen = true, strictMode = true)
            ),
            phaseTargetMs = 25 * 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(1_000L, 0L, 1, 1_000L, false)
        )

        val helpers = listOf(
            "com.google.android.providers.media.module",
            "com.android.providers.media.module",
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.google.android.gms",
            "com.android.intentresolver"
        )
        helpers.forEach { pkg ->
            val alwaysAllowed = AppCategoryClassifier.isAlwaysAllowed(pkg, null)
            assertTrue("Expected $pkg to be always allowed", alwaysAllowed)
            assertFalse(
                "Expected $pkg to pass Allowlist Mode",
                FocusEngineCoordinator.isPackageBlockedByActiveFocus(studyHomeRuntime, pkg, alwaysAllowed)
            )
        }

        // Settings passes Allowlist Mode (protected from GemVault tamper in Step 2 of ShortsBlockerService)
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = studyHomeRuntime,
                packageName = "com.android.settings",
                isAlwaysAllowed = false
            )
        )

        // PackageInstaller must NOT be marked Always-Allowed so uninstall protection remains intact
        assertFalse(AppCategoryClassifier.isAlwaysAllowed("com.google.android.packageinstaller", null))
        assertFalse(AppCategoryClassifier.isAlwaysAllowed("com.android.packageinstaller", null))
    }

    @Test
    fun strictModeLocksStudyHomeOn_ytStudyOffRemovesYouTube_andBreakDisablesHomeBounce() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val focusCoordinator = FocusEngineCoordinator.getInstance(context)
        val blockerCoordinator = BlockerEngineCoordinator.getInstance(context)

        try {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = false)
            }
            db.strictLockStateDao().deleteById("active_focus_session")

            // 1) Non-strict session with Study Home ON: taking a manual break disables isHideHomeScreenActive()
            val started = focusCoordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    maxBreaksAllowed = 2,
                    allowedStudyPackages = setOf("digital.allen.study"),
                    ultraFocus = UltraFocusConfig(
                        strictMode = false,
                        blockHomeScreen = true,
                        youtubeStudyMode = true
                    )
                )
            )
            assertTrue(ShortsDetectionRules.YOUTUBE_PACKAGE in started.config.allowedStudyPackages)

            blockerCoordinator.ensureUnlockedRulesStarted()
            var tries = 0
            while (db.strictLockStateDao().getById("active_focus_session") == null && tries < 30) {
                delay(40L)
                tries++
            }
            delay(100L)
            assertTrue(blockerCoordinator.isHideHomeScreenActive())

            // On break -> isHideHomeScreenActive() must return false despite FOCUS_SESSION lock row
            val onBreak = focusCoordinator.takeManualBreak()
            assertTrue(onBreak!!.isBreakActive)
            assertFalse(blockerCoordinator.isHideHomeScreenActive())

            // End break, then turn YouTube Study Mode OFF mid-session -> removes YouTube from allowedStudyPackages
            focusCoordinator.endManualBreakEarly()
            assertTrue(blockerCoordinator.isHideHomeScreenActive())

            val ytOff = focusCoordinator.updateActiveUltraFocus(
                UltraFocusConfig(
                    strictMode = false,
                    blockHomeScreen = true,
                    youtubeStudyMode = false
                )
            )
            assertFalse(ytOff!!.config.ultraFocus.youtubeStudyMode)
            assertFalse(ShortsDetectionRules.YOUTUBE_PACKAGE in ytOff.config.allowedStudyPackages)

            // Enable Strict mode while Study Home is ON -> attempting to turn blockHomeScreen OFF must be rejected
            val strictOn = focusCoordinator.updateActiveUltraFocus(
                UltraFocusConfig(
                    strictMode = true,
                    blockHomeScreen = true,
                    youtubeStudyMode = false
                )
            )
            assertTrue(strictOn!!.config.ultraFocus.strictMode)
            assertTrue(strictOn.config.ultraFocus.blockHomeScreen)

            val attemptStudyHomeOff = focusCoordinator.updateActiveUltraFocus(
                UltraFocusConfig(
                    strictMode = true,
                    blockHomeScreen = false,
                    youtubeStudyMode = false
                )
            )
            assertTrue(attemptStudyHomeOff!!.config.ultraFocus.blockHomeScreen)

            // Non-strict schedule lock with only hideHomeScreen=true must NOT trigger isStrictModeActiveForUi
            val nonStrictScheduleLock = StrictLockStateEntity(
                lockId = "schedule_99",
                sourceType = "SCHEDULE",
                sourceId = "99",
                startWallMs = 1_000L,
                startElapsedRealtimeMs = 1_000L,
                durationMs = 60_000L,
                bootCountAtStart = 1,
                hideHomeScreen = true,
                blockSplitScreen = false,
                blockFloatingWindow = false,
                uninstallProtected = false
            )
            assertFalse(
                GemVaultViewModel.isStrictModeActiveForUi(
                    ytStrictActive = false,
                    igStrictActive = false,
                    runtimeState = null,
                    strictLocks = listOf(nonStrictScheduleLock),
                    anyStrictSchedule = false
                )
            )
            // Non-strict Focus session lock with hideHomeScreen=true and uninstallProtected=true must NOT trigger strict mode
            val nonStrictFocusLock = nonStrictScheduleLock.copy(
                lockId = "active_focus_session",
                sourceType = "FOCUS_SESSION",
                sourceId = "100",
                hideHomeScreen = true,
                uninstallProtected = true
            )
            assertFalse(
                GemVaultViewModel.isStrictModeActiveForUi(
                    ytStrictActive = false,
                    igStrictActive = false,
                    runtimeState = null,
                    strictLocks = listOf(nonStrictFocusLock),
                    anyStrictSchedule = false
                )
            )
        } finally {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = true)
            }
            db.strictLockStateDao().deleteById("active_focus_session")
            DirectBootLockStore.replaceAllFromEntities(context, emptyList())
        }
    }

    @Test
    fun geminiAllowsGoogleHostAppInStudyHome_andBlocksWhenGeminiNotAllowed() {
        val studyHomeWithGemini = FocusRuntimeState(
            sessionId = 10L,
            config = FocusSessionConfig(
                allowedStudyPackages = setOf("digital.allen.study", "com.google.android.apps.bard"),
                ultraFocus = UltraFocusConfig(blockHomeScreen = true)
            ),
            phaseTargetMs = 25 * 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(1_000L, 0L, 1, 1_000L, false)
        )

        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = studyHomeWithGemini,
                packageName = "com.google.android.apps.bard",
                isAlwaysAllowed = false
            )
        )
        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = studyHomeWithGemini,
                packageName = "com.google.android.googlequicksearchbox",
                isAlwaysAllowed = false
            )
        )

        val studyHomeWithoutGemini = FocusRuntimeState(
            sessionId = 11L,
            config = FocusSessionConfig(
                allowedStudyPackages = setOf("digital.allen.study"),
                ultraFocus = UltraFocusConfig(blockHomeScreen = true)
            ),
            phaseTargetMs = 25 * 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(1_000L, 0L, 1, 1_000L, false)
        )

        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = studyHomeWithoutGemini,
                packageName = "com.google.android.googlequicksearchbox",
                isAlwaysAllowed = false
            )
        )
    }

    @Test
    fun setStrictBlockUninstallFalse_doesNotRevokeActiveDeviceAdmin() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        runCatching {
            WorkManager.initialize(app, WorkConfiguration.Builder().build())
        }
        val dpm = app.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(app, AppDeviceAdminReceiver::class.java)
        Shadows.shadowOf(dpm).setActiveAdmin(admin)
        assertTrue(dpm.isAdminActive(admin))

        val store = ViewModelStore()
        val focusCoordinator = FocusEngineCoordinator.getInstance(app)
        try {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = false)
            }
            val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(app)
            val viewModel = ViewModelProvider(store, factory)[GemVaultViewModel::class.java]
            val prefsRepo = UserPreferencesRepository.create(app)

            // Wait for loadInitialEnvironment() to complete so its initial pref sync cannot race.
            var initTries = 0
            while ((!viewModel.uiState.value.isLoaded || viewModel.uiState.value.isSyncingUsage) && initTries < 120) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(30L)
                initTries++
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            viewModel.setStrictBlockUninstall(true)
            var waitTries = 0
            while (!prefsRepo.userPreferences.first().strictBlockUninstall && waitTries < 50) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(40L)
                waitTries++
            }
            assertTrue(FocusEngineCoordinator.isStrictBlockUninstallFlagEnabled(app))

            viewModel.setStrictBlockUninstall(false)
            waitTries = 0
            while (prefsRepo.userPreferences.first().strictBlockUninstall && waitTries < 50) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(40L)
                waitTries++
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertFalse(prefsRepo.userPreferences.first().strictBlockUninstall)
            assertFalse(FocusEngineCoordinator.isStrictBlockUninstallFlagEnabled(app))
            assertTrue(
                "Turning off Uninstall Protection must NOT revoke Device Admin",
                dpm.isAdminActive(admin)
            )
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun stopwatchMode_neverPermitsStrictModeInStartOrUpdate() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        try {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }

            val started = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.STOPWATCH,
                    allowedStudyPackages = setOf("digital.allen.study"),
                    ultraFocus = UltraFocusConfig(strictMode = true, blockHomeScreen = true)
                )
            )
            assertFalse(started.config.ultraFocus.strictMode)
            assertFalse(started.config.ultraFocus.uninstallProtection)
            assertTrue(started.config.ultraFocus.blockHomeScreen)

            val afterUpdate = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = true, blockHomeScreen = true)
            )
            assertFalse(afterUpdate!!.config.ultraFocus.strictMode)
            assertFalse(afterUpdate.config.ultraFocus.uninstallProtection)

            // Because strictMode is disallowed in Stopwatch, blockHomeScreen can still be turned OFF
            val unlocked = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(strictMode = true, blockHomeScreen = false)
            )
            assertFalse(unlocked!!.config.ultraFocus.blockHomeScreen)
        } finally {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }
        }
    }

    @Test
    fun isSettingsTamperScreen_allowsDeviceAdminActivationAndBlocksDeactivation() {
        val activateTexts = listOf(
            "Activate device admin app?",
            "GemVault",
            "Uninstall app",
            "Activate this device admin app"
        )
        assertTrue(ShortsDetectionRules.isDeviceAdminActivationScreen(activateTexts))
        assertFalse(ShortsDetectionRules.isSettingsTamperScreen(activateTexts))

        val deactivateTexts = listOf(
            "GemVault",
            "Deactivate this device admin app"
        )
        assertFalse(ShortsDetectionRules.isDeviceAdminActivationScreen(deactivateTexts))
        assertTrue(ShortsDetectionRules.isSettingsTamperScreen(deactivateTexts))
    }

    @Test
    fun focusOwnedYoutubeDetox_preventsYoutubeFullBlockAndFalseStrictMode() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
        val focusCoordinator = FocusEngineCoordinator.getInstance(context)
        val blockerCoordinator = BlockerEngineCoordinator.getInstance(context)

        try {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = false)
            }
            DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            prefs.edit().putBoolean(DetoxTimerManager.PREF_YT_STRICT_MODE, true).apply()

            focusCoordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    allowedStudyPackages = setOf("digital.allen.study"),
                    ultraFocus = UltraFocusConfig(
                        strictMode = false,
                        blockHomeScreen = true,
                        youtubeStudyMode = true
                    )
                )
            )

            assertTrue(FocusEngineCoordinator.isFocusOwnedYoutubeDetox(context))
            blockerCoordinator.ensureUnlockedRulesStarted()
            delay(100L)

            assertFalse(
                blockerCoordinator.isPackageBlockedByFocusOrLimitOrRules(ShortsDetectionRules.YOUTUBE_PACKAGE)
            )
            val elapsed = SystemClock.elapsedRealtime()
            val bootCount = DetoxTimerManager.getCurrentBootCount(context)
            val ytState = DetoxTimerManager.reconcileTimer(
                storage, DetoxTimerManager.Platform.YOUTUBE, elapsed, bootCount, persistCheckpoint = false
            )
            val igState = DetoxTimerManager.reconcileTimer(
                storage, DetoxTimerManager.Platform.INSTAGRAM, elapsed, bootCount, persistCheckpoint = false
            )
            assertTrue(ytState.isActive)
            assertFalse(blockerCoordinator.isStrictModeActive(ytState, igState, storage))
        } finally {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = false)
            }
            DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            prefs.edit().remove(DetoxTimerManager.PREF_YT_STRICT_MODE).apply()
        }
    }

    @Test
    fun liveStrictStudyHome_refusesInjectingYoutubeStudyModeMidSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        try {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }
            val started = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    allowedStudyPackages = setOf("digital.allen.study"),
                    ultraFocus = UltraFocusConfig(
                        strictMode = true,
                        blockHomeScreen = true,
                        youtubeStudyMode = false
                    )
                )
            )
            assertFalse(started.config.ultraFocus.youtubeStudyMode)
            assertFalse(ShortsDetectionRules.YOUTUBE_PACKAGE in started.config.allowedStudyPackages)

            val afterAttempt = coordinator.updateActiveUltraFocus(
                UltraFocusConfig(
                    strictMode = true,
                    blockHomeScreen = true,
                    youtubeStudyMode = true
                )
            )
            assertFalse(afterAttempt!!.config.ultraFocus.youtubeStudyMode)
            assertFalse(ShortsDetectionRules.YOUTUBE_PACKAGE in afterAttempt.config.allowedStudyPackages)
        } finally {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = true)
            }
        }
    }

    @Test
    fun reconcileExpirationIfNeeded_finalizesOverdueTimerSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        try {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }
            val started = coordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 60_000L,
                    allowedStudyPackages = setOf("digital.allen.study")
                )
            )
            assertEquals(60_000L, started.phaseTargetMs)

            ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
            coordinator.reconcileExpirationIfNeeded()

            var tries = 0
            while (coordinator.runtimeState.value != null && tries < 50) {
                delay(40L)
                tries++
            }
            assertNull(coordinator.runtimeState.value)
        } finally {
            if (coordinator.runtimeState.value != null) {
                coordinator.stopSession(completedNaturally = false)
            }
        }
    }
}
