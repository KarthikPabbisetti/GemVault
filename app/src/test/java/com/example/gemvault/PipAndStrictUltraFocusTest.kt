package com.example.gemvault

import android.content.Context
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.blocker.AppWindowInfo
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.MultiWindowCooldownTracker
import com.example.gemvault.blocker.MultiWindowDetector
import com.example.gemvault.blocker.MultiWindowGuard
import com.example.gemvault.blocker.MultiWindowMode
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.overlay.TransientShieldOverlay
import com.example.gemvault.ui.GemVaultViewModel
import com.example.gemvault.ui.blocks.buildStudyInjectionScript
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.resolveAppDisplayName
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PipAndStrictUltraFocusTest {

    @After
    fun tearDown() {
        TransientShieldOverlay.dismiss()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun multiWindowGuard_detectsSmallFloatingOrPipBounds_andCooldownLastsAtLeast1500ms() {
        val screen = RectBounds(0, 0, 1080, 2400)

        // Typical YouTube PiP window (small width & height)
        val pipBounds = RectBounds(620, 1700, 1040, 1940) // 420x240
        assertTrue(MultiWindowGuard.isSmallFloatingOrPipWindow(pipBounds, screen))

        // Narrow floating window (< 65% width)
        val narrowFloating = RectBounds(100, 300, 750, 1600) // 650x1300
        assertTrue(MultiWindowGuard.isSmallFloatingOrPipWindow(narrowFloating, screen))

        // Wide short split pane (< 45% height)
        val shortSplit = RectBounds(0, 0, 1080, 900)
        assertTrue(MultiWindowGuard.isSmallFloatingOrPipWindow(shortSplit, screen))

        // Standard 50/50 split screen pane (>= 65% width and >= 45% height)
        val halfSplit = RectBounds(0, 0, 1080, 1200)
        assertFalse(MultiWindowGuard.isSmallFloatingOrPipWindow(halfSplit, screen))

        // Cooldown >= 1500ms per package
        assertTrue(MultiWindowCooldownTracker.DEFAULT_COOLDOWN_MS >= 1_500L)
        val tracker = MultiWindowCooldownTracker()
        val pkg = ShortsDetectionRules.YOUTUBE_PACKAGE
        assertFalse(tracker.isInCooldown(pkg, 10_000L))
        tracker.recordCooldown(pkg, 10_000L)
        assertTrue(tracker.isInCooldown(pkg, 11_400L))
        assertFalse(tracker.isInCooldown("com.instagram.android", 11_400L))
        assertFalse(tracker.isInCooldown(pkg, 10_000L + MultiWindowCooldownTracker.DEFAULT_COOLDOWN_MS))
    }

    @Test
    fun transientShieldOverlay_reusesViewForSameKey_andInvokesCloseAndReturnAction() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowSettings.setCanDrawOverlays(true)

        val key = MultiWindowGuard.buildShieldKey(
            ShortsDetectionRules.YOUTUBE_PACKAGE,
            MultiWindowMode.FLOATING_OR_PIP
        )
        var actionClicked = false
        val appName = resolveAppDisplayName(context, ShortsDetectionRules.YOUTUBE_PACKAGE)
        assertNotEquals(ShortsDetectionRules.YOUTUBE_PACKAGE, appName)

        TransientShieldOverlay.showFullScreenShield(
            context = context,
            title = "$appName blocked",
            subtitle = "$appName cannot be used in a floating or PiP window during focus",
            durationMs = 4_000L,
            shieldKey = key,
            actionLabel = "Close & Return to Focus",
            onAction = { actionClicked = true }
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(TransientShieldOverlay.isShowingFor(key))
        val firstView = TransientShieldOverlay.currentViewForTest()
        assertNotNull(firstView)

        // Re-triggering same key must extend timer without tearing down and re-adding view
        TransientShieldOverlay.showFullScreenShield(
            context = context,
            title = "$appName blocked",
            subtitle = "$appName cannot be used in a floating or PiP window during focus",
            durationMs = 4_000L,
            shieldKey = key,
            actionLabel = "Close & Return to Focus",
            onAction = { actionClicked = true }
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val secondView = TransientShieldOverlay.currentViewForTest()
        assertSame(firstView, secondView)

        // Clicking "Close & Return to Focus" dismisses overlay and runs callback
        val button = findButton(firstView as ViewGroup)
        assertNotNull(button)
        assertEquals("Close & Return to Focus", button!!.text.toString())
        button.performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(actionClicked)
        assertFalse(TransientShieldOverlay.isShowing())

        // Different key creates a distinct view
        TransientShieldOverlay.showFullScreenShield(
            context = context,
            title = "Other",
            subtitle = "Other",
            durationMs = 2_000L,
            shieldKey = "com.instagram.android:SPLIT_SCREEN"
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertNotSame(firstView, TransientShieldOverlay.currentViewForTest())
    }

    @Test
    fun focusEngineCoordinator_strictModeForcesUninstallProtection_whileKeepingNotificationsAndHomeUnlocked() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        if (coordinator.runtimeState.value != null) {
            coordinator.stopSession(completedNaturally = false)
        }

        // 1) startSession with strictMode=true and uninstallProtection=false -> forces uninstallProtection=true
        //    and leaves blockHomeScreen=false (optional)
        val startedStrict = coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                ultraFocus = UltraFocusConfig(
                    strictMode = true,
                    uninstallProtection = false,
                    blockNotifications = true,
                    blockHomeScreen = false
                )
            )
        )
        assertTrue(startedStrict.config.ultraFocus.strictMode)
        assertTrue(startedStrict.config.ultraFocus.uninstallProtection)
        assertFalse(startedStrict.config.ultraFocus.blockHomeScreen)
        assertTrue(startedStrict.config.ultraFocus.blockNotifications)

        // 2) While Strict mode is ON, Uninstall Protection cannot be turned OFF,
        //    whereas Block Notifications remains completely unlocked (toggles OFF and back ON freely)
        val attemptUnlock = coordinator.updateActiveUltraFocus(
            startedStrict.config.ultraFocus.copy(
                strictMode = false,
                uninstallProtection = false,
                blockNotifications = false,
                blockHomeScreen = true
            )
        )
        assertNotNull(attemptUnlock)
        assertTrue(attemptUnlock!!.config.ultraFocus.strictMode)
        assertTrue(attemptUnlock.config.ultraFocus.uninstallProtection)
        assertFalse(attemptUnlock.config.ultraFocus.blockNotifications)
        assertTrue(attemptUnlock.config.ultraFocus.blockHomeScreen)

        coordinator.stopSession(completedNaturally = true)

        // 3) When Strict mode is OFF, Uninstall Protection is freely toggleable ON/OFF
        val startedNonStrict = coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                ultraFocus = UltraFocusConfig(strictMode = false, uninstallProtection = false)
            )
        )
        assertFalse(startedNonStrict.config.ultraFocus.uninstallProtection)

        val enabledUninstall = coordinator.updateActiveUltraFocus(
            UltraFocusConfig(strictMode = false, uninstallProtection = true)
        )
        assertTrue(enabledUninstall!!.config.ultraFocus.uninstallProtection)

        val disabledUninstall = coordinator.updateActiveUltraFocus(
            UltraFocusConfig(strictMode = false, uninstallProtection = false)
        )
        assertFalse(disabledUninstall!!.config.ultraFocus.uninstallProtection)

        // Enabling Strict mode mid-session automatically forces Uninstall Protection ON
        val strictMidSession = coordinator.updateActiveUltraFocus(
            UltraFocusConfig(strictMode = true, uninstallProtection = false)
        )
        assertTrue(strictMidSession!!.config.ultraFocus.strictMode)
        assertTrue(strictMidSession.config.ultraFocus.uninstallProtection)

        coordinator.stopSession(completedNaturally = true)
    }

    @Test
    fun viewModelRules_disableYoutubeStudyModeWhenYoutubeCompletelyBlocked_andKeepNonStrictUnlockable() {
        val blockedYoutubeConfig = GemVaultViewModel.sanitizeSessionConfigForUltraFocus(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                blockedPackages = setOf(ShortsDetectionRules.YOUTUBE_PACKAGE),
                ultraFocus = UltraFocusConfig(
                    strictMode = true,
                    youtubeStudyMode = true,
                    uninstallProtection = false,
                    blockNotifications = true,
                    blockHomeScreen = false
                )
            )
        )
        assertFalse(blockedYoutubeConfig.ultraFocus.youtubeStudyMode)
        assertTrue(blockedYoutubeConfig.ultraFocus.strictMode)
        assertTrue(blockedYoutubeConfig.ultraFocus.uninstallProtection)
        assertFalse(blockedYoutubeConfig.ultraFocus.blockHomeScreen)
        assertTrue(blockedYoutubeConfig.ultraFocus.blockNotifications)

        // When YouTube is NOT in blockedPackages, Study Mode can be toggled ON
        val allowedYoutubeUltra = GemVaultViewModel.sanitizeUltraFocusUpdate(
            requested = UltraFocusConfig(strictMode = false, youtubeStudyMode = true),
            blockedPackages = setOf("com.instagram.android")
        )
        assertTrue(allowedYoutubeUltra.youtubeStudyMode)
        assertFalse(allowedYoutubeUltra.uninstallProtection)

        // Non-strict session with Uninstall Protection ON must NOT report isStrictModeActiveForUi=true,
        // so user can freely toggle Uninstall Protection OFF while Strict mode is OFF.
        val nonStrictFocusLock = StrictLockStateEntity(
            lockId = "active_focus_session",
            sourceType = "FOCUS_SESSION",
            sourceId = "1",
            startWallMs = 1_000L,
            startElapsedRealtimeMs = 1_000L,
            durationMs = 60_000L,
            bootCountAtStart = 1,
            hideHomeScreen = false,
            blockSplitScreen = false,
            blockFloatingWindow = false,
            uninstallProtected = true
        )
        val nonStrictRuntime = FocusRuntimeState(
            sessionId = 1L,
            config = FocusSessionConfig(
                ultraFocus = UltraFocusConfig(strictMode = false, uninstallProtection = true)
            ),
            phaseTargetMs = 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(1_000L, 0L, 1, 1_000L, false)
        )
        assertFalse(
            GemVaultViewModel.isStrictModeActiveForUi(
                ytStrictActive = false,
                igStrictActive = false,
                runtimeState = nonStrictRuntime,
                strictLocks = listOf(nonStrictFocusLock),
                anyStrictSchedule = false
            )
        )
        assertTrue(
            GemVaultViewModel.isStrictModeActiveForUi(
                ytStrictActive = false,
                igStrictActive = false,
                runtimeState = nonStrictRuntime.copy(
                    config = nonStrictRuntime.config.copy(
                        ultraFocus = UltraFocusConfig(strictMode = true, uninstallProtection = true)
                    )
                ),
                strictLocks = listOf(nonStrictFocusLock.copy(blockSplitScreen = true, blockFloatingWindow = true)),
                anyStrictSchedule = false
            )
        )
    }

    @Test
    fun nonStrictFocusWithNotificationsOrStudyMode_doesNotActivateStrictMode_andDoesNotPersistStrictLock() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val focusCoordinator = FocusEngineCoordinator.getInstance(context)
        val blockerCoordinator = BlockerEngineCoordinator.getInstance(context)
        val detoxPrefs = context.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val storage = DetoxTimerManager.SharedPrefsStorage(detoxPrefs)

        try {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = false)
            }
            DirectBootLockStore.replaceAllFromEntities(context, emptyList())
            db.strictLockStateDao().deleteById("active_focus_session")

            focusCoordinator.startSession(
                FocusSessionConfig(
                    mode = FocusMode.TIMER,
                    timerDurationMs = 25 * 60_000L,
                    ultraFocus = UltraFocusConfig(
                        strictMode = false,
                        youtubeStudyMode = true,
                        blockNotifications = true,
                        uninstallProtection = false,
                        blockHomeScreen = false
                    )
                )
            )
            delay(100L)

            // Neither Room nor DirectBootLockStore should hold a strict lock solely for DND/YT Study Mode
            assertNull(db.strictLockStateDao().getById("active_focus_session"))
            assertFalse(DirectBootLockStore.hasActiveStrictLock(context))

            val emptyState = DetoxTimerManager.TimerState(
                isActive = false,
                remainingMillis = 0L,
                justExpired = false
            )
            assertFalse(blockerCoordinator.isStrictModeActive(emptyState, emptyState, storage))

            // Adding blockHomeScreen without strictMode persists hideHomeScreen lock,
            // activates isHideHomeScreenActive(), yet MUST NOT trigger isStrictModeActive()
            focusCoordinator.updateActiveUltraFocus(
                UltraFocusConfig(
                    strictMode = false,
                    blockHomeScreen = true,
                    uninstallProtection = true,
                    blockNotifications = true
                )
            )
            delay(150L)
            assertNotNull(db.strictLockStateDao().getById("active_focus_session"))
            assertFalse(blockerCoordinator.isStrictModeActive(emptyState, emptyState, storage))
            assertTrue(blockerCoordinator.isHideHomeScreenActive())
            assertTrue(blockerCoordinator.isUninstallProtectedNow(ytDetoxStrict = false, igDetoxStrict = false))
        } finally {
            if (focusCoordinator.runtimeState.value != null) {
                focusCoordinator.stopSession(completedNaturally = true)
            }
            DetoxTimerManager.cancelTimer(storage, DetoxTimerManager.Platform.YOUTUBE)
            DirectBootLockStore.replaceAllFromEntities(context, emptyList())
        }
    }

    @Test
    fun staleActiveScheduleAfterEnd_isNotReturnedByResolveActiveScheduleBlockedPackages() {
        val expiredButStaleActive = ScheduleEntity(
            id = 777L,
            title = "Morning Study",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
            startMinuteOfDay = 8 * 60,
            endMinuteOfDay = 10 * 60,
            isEnabled = true,
            status = ScheduleStatus.ACTIVE,
            blockedPackagesJson = """["com.google.android.youtube","com.instagram.android"]"""
        )

        val duringWindow = LocalDateTime.of(2026, 12, 12, 9, 30)
        val afterWindow = LocalDateTime.of(2026, 12, 12, 10, 5)

        val activeSet = BlockerEngineCoordinator.resolveActiveScheduleBlockedPackages(
            schedules = listOf(expiredButStaleActive),
            now = duringWindow
        )
        assertTrue("com.google.android.youtube" in activeSet)

        val expiredSet = BlockerEngineCoordinator.resolveActiveScheduleBlockedPackages(
            schedules = listOf(expiredButStaleActive),
            now = afterWindow
        )
        assertTrue(expiredSet.isEmpty())
    }

    @Test
    fun unexhaustedDailyAppLimit_doesNotTriggerMultiWindowRestriction_andGemVaultPipClassifiesCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        val blockerCoordinator = BlockerEngineCoordinator.getInstance(context)
        val pkg = "com.example.unexhaustedapp"
        val todayKey = LocalDate.now().toString()

        try {
            db.appLimitDao().upsert(
                AppLimitEntity(
                    packageName = pkg,
                    dailyBudgetMs = 60 * 60_000L, // 60m budget, 0m used today
                    isEnabled = true,
                    mindfulPauseEnabled = true,
                    lastResetDayKey = todayKey
                )
            )
            blockerCoordinator.ensureUnlockedRulesStarted()
            var tries = 0
            while (blockerCoordinator.snapshot.appLimitsByPackage[pkg] == null && tries < 30) {
                delay(50L)
                tries++
            }
            assertNotNull(blockerCoordinator.snapshot.appLimitsByPackage[pkg])
            assertFalse(blockerCoordinator.isPackageBlockedByFocusOrLimitOrRules(pkg))

            // MultiWindow classification with fullscreen GemVault + PiP vs Split-Screen
            val screen = RectBounds(0, 0, 1080, 2400)
            val gemVaultFullscreenPlusPip = listOf(
                AppWindowInfo(context.packageName, RectBounds(0, 80, 1080, 2340)),
                AppWindowInfo(ShortsDetectionRules.YOUTUBE_PACKAGE, RectBounds(620, 1700, 1040, 1940))
            )
            assertEquals(MultiWindowMode.FLOATING_OR_PIP, MultiWindowDetector.classify(gemVaultFullscreenPlusPip, screen))

            val gemVaultSplitWithYoutube = listOf(
                AppWindowInfo(context.packageName, RectBounds(0, 80, 1080, 1180)),
                AppWindowInfo(ShortsDetectionRules.YOUTUBE_PACKAGE, RectBounds(0, 1200, 1080, 2340))
            )
            assertEquals(MultiWindowMode.SPLIT_SCREEN, MultiWindowDetector.classify(gemVaultSplitWithYoutube, screen))
            val splitViolation = MultiWindowDetector.detectViolation(
                windows = gemVaultSplitWithYoutube,
                screenBounds = screen,
                blockSplitScreen = true,
                blockFloatingWindow = false,
                excludedPackages = setOf(context.packageName),
                isPackageRestricted = { it == ShortsDetectionRules.YOUTUBE_PACKAGE }
            )
            assertNotNull(splitViolation)
            assertEquals(ShortsDetectionRules.YOUTUBE_PACKAGE, splitViolation!!.offendingWindow.packageName)

            // Verify YouTubeStudyWebView JS updates globals, throttles, and restores browse display
            val js = buildStudyInjectionScript("""["khanacademy"]""", blockHomeFeed = false)
            assertTrue(js.contains("window.__gemvaultWhitelist"))
            assertTrue(js.contains("window.__gemvaultBlockHome"))
            assertTrue(js.contains("browse.style.display = ''"))
            assertTrue(js.contains("150"))
        } finally {
            db.appLimitDao().deleteByPackage(pkg)
        }
    }

    private fun findButton(root: ViewGroup): Button? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is Button) return child
            if (child is LinearLayout || child is ViewGroup) {
                val found = findButton(child as ViewGroup)
                if (found != null) return found
            }
        }
        return null
    }
}
