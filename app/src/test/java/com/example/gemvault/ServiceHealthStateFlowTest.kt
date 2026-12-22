package com.example.gemvault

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceHealthStateFlowTest {

    private val xiaomiProfile = OemDetector.profileForFamily(OemFamily.XIAOMI_HYPEROS_MIUI)
    private val criticalManualIds = xiaomiProfile.steps
        .filter { it.priority == OemStepPriority.CRITICAL && it.requiresManualConfirmation }
        .map { it.id }
        .toSet()
    private val recommendedIds = xiaomiProfile.steps
        .filter { it.priority == OemStepPriority.RECOMMENDED }
        .map { it.id }
        .toSet()

    private fun evaluate(
        confirmedIds: Set<String>,
        focusRecoveryState: FocusRecoveryState = FocusRecoveryState.READY,
        durabilityRepairPending: Boolean = false
    ): OverallHealthLevel = ServiceHealthDiagnostics.computeOverallHealthLevel(
        accessibilityState = AccessibilityHealthState.ACTIVE,
        hasUsageAccess = true,
        hasOverlayPermission = true,
        hasNotificationPermission = true,
        canScheduleExactAlarms = true,
        isIgnoringBatteryOptimizations = true,
        backgroundRestrictionState = BackgroundRestrictionState.UNRESTRICTED,
        focusRecoveryState = focusRecoveryState,
        durabilityRepairPending = durabilityRepairPending,
        recentOemKill = null,
        oemProfile = xiaomiProfile,
        confirmedOemStepIds = confirmedIds
    )

    @Test
    fun confirmingAllCriticalSteps_transitionsToHealthy_andUnconfirmingDropsToNeedsAttention() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("health_state_flow", ".preferences_pb", context.cacheDir)
        try {
            val prefs = UserPreferencesRepository(PreferenceDataStoreFactory.create(produceFile = { file }))

            assertEquals(OverallHealthLevel.NEEDS_ATTENTION, evaluate(prefs.confirmedOemHealthSteps.first()))

            criticalManualIds.forEach { prefs.setOemHealthStepConfirmed(it, true) }
            assertEquals(OverallHealthLevel.HEALTHY, evaluate(prefs.confirmedOemHealthSteps.first()))

            // Unconfirming a single CRITICAL step drops overallLevel back to NEEDS_ATTENTION.
            prefs.setOemHealthStepConfirmed(criticalManualIds.first(), false)
            assertEquals(OverallHealthLevel.NEEDS_ATTENTION, evaluate(prefs.confirmedOemHealthSteps.first()))
        } finally {
            file.delete()
        }
    }

    @Test
    fun recommendedStepToggle_doesNotForceNeedsAttention() {
        assertEquals(OverallHealthLevel.HEALTHY, evaluate(criticalManualIds))
        assertEquals(OverallHealthLevel.HEALTHY, evaluate(criticalManualIds + recommendedIds))
    }

    @Test
    fun durabilityRepairPending_orCorruptFocusRecovery_keepsActionRequiredUntilCleared() {
        assertEquals(
            OverallHealthLevel.ACTION_REQUIRED,
            evaluate(criticalManualIds, durabilityRepairPending = true)
        )
        assertEquals(
            OverallHealthLevel.ACTION_REQUIRED,
            evaluate(criticalManualIds, focusRecoveryState = FocusRecoveryState.CORRUPT)
        )
        assertEquals(
            OverallHealthLevel.HEALTHY,
            evaluate(
                criticalManualIds,
                focusRecoveryState = FocusRecoveryState.READY,
                durabilityRepairPending = false
            )
        )
    }
}
