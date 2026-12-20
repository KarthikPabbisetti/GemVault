package com.example.gemvault

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.overlay.AppBlockerInterceptor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StabilityHardeningTest {

    @Test
    fun deviceAdminIsNotRevokedDuringIdleRefreshOrSessionStop() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(context, AppDeviceAdminReceiver::class.java)
        Shadows.shadowOf(dpm).setActiveAdmin(admin)
        assertTrue(dpm.isAdminActive(admin))

        FocusEngineCoordinator.setStrictBlockUninstallFlag(context, false)

        // Idle shield refresh must NEVER auto-revoke Device Admin
        val shield = DetoxShieldController(context)
        shield.refresh()
        assertTrue("Device Admin should stay active on DetoxShieldController.refresh()", dpm.isAdminActive(admin))

        // Turning off Ultra Focus / stopping a focus session must NEVER auto-revoke Device Admin
        val coordinator = FocusEngineCoordinator.getInstance(context)
        if (coordinator.runtimeState.value != null) {
            coordinator.stopSession(completedNaturally = false)
        }
        val started = coordinator.startSession(
            FocusSessionConfig(
                mode = FocusMode.TIMER,
                timerDurationMs = 25 * 60_000L,
                ultraFocus = UltraFocusConfig(uninstallProtection = true)
            )
        )
        assertTrue(started.config.ultraFocus.uninstallProtection)
        coordinator.updateActiveUltraFocus(UltraFocusConfig(uninstallProtection = false))
        assertTrue("Device Admin should stay active when Ultra Focus toggles off", dpm.isAdminActive(admin))

        coordinator.stopSession(completedNaturally = true)
        assertTrue("Device Admin should stay active after focus session completes", dpm.isAdminActive(admin))

        // Only explicit releaseDeviceAdminIfIdle (called on manual release / user turning off strict uninstall) removes it
        val released = FocusEngineCoordinator.releaseDeviceAdminIfIdle(context)
        assertTrue(released)
        assertFalse(dpm.isAdminActive(admin))
    }

    @Test
    fun emergencyPassGraceWindowGrantsImmediateFiveMinuteAllowanceAndExpires() {
        val pkg = "com.example.distracting"
        val dayKey = "2026-12-09"
        val t0 = 1_000_000L
        AppBlockerInterceptor.clearEmergencyPassForTest(pkg, dayKey)

        assertFalse(AppBlockerInterceptor.hasActiveEmergencyPass(pkg, dayKey, nowElapsedMs = t0))

        AppBlockerInterceptor.grantEmergencyPassGrace(pkg, dayKey, nowElapsedMs = t0)
        assertTrue(AppBlockerInterceptor.hasActiveEmergencyPass(pkg, dayKey, nowElapsedMs = t0))
        assertTrue(AppBlockerInterceptor.hasActiveEmergencyPass(pkg, dayKey, nowElapsedMs = t0 + 60_000L))

        val exactExpiry = t0 + AppLimitPolicy.EMERGENCY_PASS_MINUTES * 60_000L
        assertTrue(AppBlockerInterceptor.hasActiveEmergencyPass(pkg, dayKey, nowElapsedMs = exactExpiry - 1L))
        assertFalse(AppBlockerInterceptor.hasActiveEmergencyPass(pkg, dayKey, nowElapsedMs = exactExpiry))

        AppBlockerInterceptor.clearEmergencyPassForTest(pkg, dayKey)
    }

    @Test
    fun focusEngineCoordinatorDoubleStartReturnsSameActiveSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = FocusEngineCoordinator.getInstance(context)
        if (coordinator.runtimeState.value != null) {
            coordinator.stopSession(completedNaturally = false)
        }

        val config1 = FocusSessionConfig(
            mode = FocusMode.TIMER,
            timerDurationMs = 25 * 60_000L,
            blockedPackages = setOf("com.google.android.youtube")
        )
        val config2 = FocusSessionConfig(
            mode = FocusMode.STOPWATCH,
            blockedPackages = setOf("com.instagram.android")
        )

        val (first, second) = listOf(
            async { coordinator.startSession(config1) },
            async { coordinator.startSession(config2) }
        ).awaitAll()

        assertEquals(first.sessionId, second.sessionId)
        assertEquals(first.config.mode, second.config.mode)

        coordinator.stopSession(completedNaturally = false)
    }

    @Test
    fun settingsTamperPredicateAllowsPermissionPagesAndBlocksTamperDialogs() {
        // Permission screens mentioning GemVault should NOT be blocked
        assertFalse(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("Battery usage", "GemVault", "Unrestricted", "Optimized")
            )
        )
        assertFalse(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("Usage access", "GemVault", "Permit usage access")
            )
        )

        // Tampering dialogs mentioning GemVault MUST be detected
        assertTrue(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("App info", "GemVault", "Uninstall", "Force stop")
            )
        )
        assertTrue(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("Device admin apps", "GemVault", "Deactivate this device admin app")
            )
        )
        assertTrue(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("Accessibility", "GemVault", "Use GemVault", "Stop")
            )
        )
        assertTrue(
            ShortsDetectionRules.isSettingsTamperScreen(
                listOf("Storage & cache", "GemVault", "Clear storage", "Clear cache")
            )
        )
    }
}
