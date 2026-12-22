package com.example.gemvault

import android.app.ApplicationExitInfo
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.focus.FocusRecoveryState
import com.example.gemvault.health.AccessibilityHealthState
import com.example.gemvault.health.BackgroundRestrictionState
import com.example.gemvault.health.OemDetector
import com.example.gemvault.health.OemFamily
import com.example.gemvault.health.OemStepPriority
import com.example.gemvault.health.OverallHealthLevel
import com.example.gemvault.health.ServiceHealthDiagnostics
import com.example.gemvault.health.ServiceHealthSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceHealthDiagnosticsTest {

    private val xiaomiProfile = OemDetector.profileForFamily(OemFamily.XIAOMI_HYPEROS_MIUI)
    private val allXiaomiCriticalIds = xiaomiProfile.steps
        .filter { it.priority == OemStepPriority.CRITICAL && it.requiresManualConfirmation }
        .map { it.id }
        .toSet()

    @Test
    fun accessibilityEnabledInSettings_butNotBound_reportsZombieKilled_andActionRequired() {
        val state = ServiceHealthDiagnostics.resolveAccessibilityState(
            enabledInSettings = true,
            isServiceBound = false
        )
        assertEquals(AccessibilityHealthState.ZOMBIE_KILLED, state)

        val level = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = state,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = true,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = false,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds
        )
        assertEquals(OverallHealthLevel.ACTION_REQUIRED, level)
    }

    @Test
    fun accessibilityEnabledAndBound_withAllChecksAndCriticalOemStepsConfirmed_reportsHealthy() {
        val state = ServiceHealthDiagnostics.resolveAccessibilityState(
            enabledInSettings = true,
            isServiceBound = true
        )
        assertEquals(AccessibilityHealthState.ACTIVE, state)

        val level = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = state,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = true,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = false,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds
        )
        assertEquals(OverallHealthLevel.HEALTHY, level)
    }

    @Test
    fun missingExactAlarmOrUnconfirmedCriticalOemStep_reportsNeedsAttention() {
        val missingExactAlarm = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = AccessibilityHealthState.ACTIVE,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = false,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = false,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds
        )
        assertEquals(OverallHealthLevel.NEEDS_ATTENTION, missingExactAlarm)

        val unconfirmedCritical = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = AccessibilityHealthState.ACTIVE,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = true,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = false,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds.drop(1).toSet()
        )
        assertEquals(OverallHealthLevel.NEEDS_ATTENTION, unconfirmedCritical)
    }

    @Test
    fun backgroundRestrictedOrDurabilityRepairPending_reportsActionRequired() {
        val bgRestricted = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = AccessibilityHealthState.ACTIVE,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = true,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.BACKGROUND_RESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = false,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds
        )
        assertEquals(OverallHealthLevel.ACTION_REQUIRED, bgRestricted)

        val repairPending = ServiceHealthDiagnostics.computeOverallHealthLevel(
            accessibilityState = AccessibilityHealthState.ACTIVE,
            hasUsageAccess = true,
            hasOverlayPermission = true,
            hasNotificationPermission = true,
            canScheduleExactAlarms = true,
            isIgnoringBatteryOptimizations = true,
            backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
            focusRecoveryState = FocusRecoveryState.READY,
            durabilityRepairPending = true,
            recentOemKill = null,
            oemProfile = xiaomiProfile,
            confirmedOemStepIds = allXiaomiCriticalIds
        )
        assertEquals(OverallHealthLevel.ACTION_REQUIRED, repairPending)
    }

    @Test
    fun deviceAdminActiveWithExemptedActiveOrUnavailableBucket_reportsUnrestrictedAndHealthy() {
        val motorolaProfile = OemDetector.profileForFamily(OemFamily.MOTOROLA)
        val unrestrictedBuckets = listOf(5, 10, 0, null)

        for (bucket in unrestrictedBuckets) {
            val bgState = ServiceHealthDiagnostics.resolveBackgroundRestrictionState(
                isBackgroundRestricted = false,
                appStandbyBucket = bucket,
                isIgnoringBatteryOptimizations = false,
                isDeviceAdminActive = true,
                sdkInt = 34
            )
            assertEquals("bucket=$bucket", BackgroundRestrictionState.UNRESTRICTED, bgState)

            val level = ServiceHealthDiagnostics.computeOverallHealthLevel(
                accessibilityState = AccessibilityHealthState.ACTIVE,
                hasUsageAccess = true,
                hasOverlayPermission = true,
                hasNotificationPermission = true,
                canScheduleExactAlarms = true,
                isIgnoringBatteryOptimizations = false,
                backgroundRestrictionState = bgState,
                focusRecoveryState = FocusRecoveryState.READY,
                durabilityRepairPending = false,
                recentOemKill = null,
                oemProfile = motorolaProfile,
                confirmedOemStepIds = emptySet(),
                isDeviceAdminActive = true,
                appStandbyBucket = bucket
            )
            assertEquals("bucket=$bucket", OverallHealthLevel.HEALTHY, level)

            val snapshot = ServiceHealthSnapshot(
                accessibilityState = AccessibilityHealthState.ACTIVE,
                hasUsageAccess = true,
                hasOverlayPermission = true,
                hasNotificationPermission = true,
                canScheduleExactAlarms = true,
                isIgnoringBatteryOptimizations = false,
                backgroundRestrictionState = bgState,
                isDeviceAdminActive = true,
                isUninstallProtectionEnabled = false,
                focusRecoveryState = FocusRecoveryState.READY,
                durabilityRepairPending = false,
                recentOemKill = null,
                oemProfile = motorolaProfile,
                confirmedOemStepIds = emptySet(),
                overallLevel = level,
                needsRestrictedSettingsGuidance = false,
                appStandbyBucket = bucket
            )
            assertTrue("bucket=$bucket", snapshot.isBatteryUnrestrictedByDeviceAdmin)
        }
    }

    @Test
    fun notIgnoringBatteryWithoutAdminOrWithDemotedBucket_doesNotReportUnrestricted() {
        val motorolaProfile = OemDetector.profileForFamily(OemFamily.MOTOROLA)

        val cases = listOf(
            Triple(false, 5, BackgroundRestrictionState.OPTIMIZED),
            Triple(false, 10, BackgroundRestrictionState.OPTIMIZED),
            Triple(true, 20, BackgroundRestrictionState.OPTIMIZED),
            Triple(true, 30, BackgroundRestrictionState.OPTIMIZED),
            Triple(true, 40, BackgroundRestrictionState.OPTIMIZED),
            Triple(true, 45, BackgroundRestrictionState.RESTRICTED_BUCKET)
        )

        for ((adminActive, bucket, expectedBg) in cases) {
            val bgState = ServiceHealthDiagnostics.resolveBackgroundRestrictionState(
                isBackgroundRestricted = false,
                appStandbyBucket = bucket,
                isIgnoringBatteryOptimizations = false,
                isDeviceAdminActive = adminActive,
                sdkInt = 34
            )
            assertEquals("admin=$adminActive, bucket=$bucket", expectedBg, bgState)

            val level = ServiceHealthDiagnostics.computeOverallHealthLevel(
                accessibilityState = AccessibilityHealthState.ACTIVE,
                hasUsageAccess = true,
                hasOverlayPermission = true,
                hasNotificationPermission = true,
                canScheduleExactAlarms = true,
                isIgnoringBatteryOptimizations = false,
                backgroundRestrictionState = bgState,
                focusRecoveryState = FocusRecoveryState.READY,
                durabilityRepairPending = false,
                recentOemKill = null,
                oemProfile = motorolaProfile,
                confirmedOemStepIds = emptySet(),
                isDeviceAdminActive = adminActive,
                appStandbyBucket = bucket
            )
            assertEquals("admin=$adminActive, bucket=$bucket", OverallHealthLevel.NEEDS_ATTENTION, level)
        }
    }

    @Test
    fun processExitClassifier_flagsOemKills_andIgnoresNormalExitsAndUpdates() {
        assertNotNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertNotNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE))
        assertNotNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_FREEZER))
        assertNotNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_ANR))
        assertNotNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_OTHER))

        assertNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_EXIT_SELF))
        assertNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_USER_STOPPED))
        assertNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertNull(ServiceHealthDiagnostics.classifyProcessExitReason(ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE))
    }

    @Test
    fun restrictedSettingsGuidance_trueOnlyOnApi33PlusWhenAccessibilityDisabled() {
        assertTrue(ServiceHealthDiagnostics.resolveNeedsRestrictedSettingsGuidance(33, AccessibilityHealthState.DISABLED))
        assertTrue(ServiceHealthDiagnostics.resolveNeedsRestrictedSettingsGuidance(35, AccessibilityHealthState.DISABLED))
        assertFalse(ServiceHealthDiagnostics.resolveNeedsRestrictedSettingsGuidance(32, AccessibilityHealthState.DISABLED))
        assertFalse(ServiceHealthDiagnostics.resolveNeedsRestrictedSettingsGuidance(34, AccessibilityHealthState.ACTIVE))
        assertFalse(ServiceHealthDiagnostics.resolveNeedsRestrictedSettingsGuidance(34, AccessibilityHealthState.ZOMBIE_KILLED))
    }

    @Test
    fun userPreferences_confirmedOemHealthSteps_roundTripsInDataStore() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("oem_health_prefs", ".preferences_pb", context.cacheDir)
        try {
            val dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
            val repo = UserPreferencesRepository(dataStore)

            assertTrue(repo.confirmedOemHealthSteps.first().isEmpty())
            repo.setOemHealthStepConfirmed("xiaomi_autostart", true)
            repo.setOemHealthStepConfirmed("xiaomi_battery_no_restrictions", true)
            assertEquals(
                setOf("xiaomi_autostart", "xiaomi_battery_no_restrictions"),
                repo.confirmedOemHealthSteps.first()
            )

            repo.setOemHealthStepConfirmed("xiaomi_autostart", false)
            assertEquals(setOf("xiaomi_battery_no_restrictions"), repo.confirmedOemHealthSteps.first())

            repo.clearOemHealthConfirmations()
            assertTrue(repo.confirmedOemHealthSteps.first().isEmpty())
        } finally {
            file.delete()
        }
    }
}
