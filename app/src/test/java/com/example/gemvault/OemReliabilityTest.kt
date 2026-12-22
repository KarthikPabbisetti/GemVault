package com.example.gemvault

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.health.OemDeepLinkTarget
import com.example.gemvault.health.OemDetector
import com.example.gemvault.health.OemFamily
import com.example.gemvault.health.OemLaunchResult
import com.example.gemvault.health.OemSettingsIntentResolver
import com.example.gemvault.health.OemStepPriority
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
class OemReliabilityTest {

    @Test
    fun detectFamily_identifiesAllSupportedOemsAndHyperOsFallback() {
        assertEquals(OemFamily.XIAOMI_HYPEROS_MIUI, OemDetector.detectFamily("Xiaomi", "xiaomi"))
        assertEquals(OemFamily.XIAOMI_HYPEROS_MIUI, OemDetector.detectFamily("Xiaomi", "Redmi"))
        assertEquals(OemFamily.XIAOMI_HYPEROS_MIUI, OemDetector.detectFamily("unknown", "POCO"))
        assertEquals(
            OemFamily.XIAOMI_HYPEROS_MIUI,
            OemDetector.detectFamily("Generic", "Generic", hyperOsVersionName = "OS1.0.3.0")
        )
        assertEquals(
            OemFamily.XIAOMI_HYPEROS_MIUI,
            OemDetector.detectFamily("Generic", "Generic", miuiVersionName = "V14")
        )
        assertEquals(OemFamily.SAMSUNG_ONEUI, OemDetector.detectFamily("samsung", "samsung"))
        assertEquals(OemFamily.OPPO_REALME_ONEPLUS, OemDetector.detectFamily("OPPO", "OPPO"))
        assertEquals(OemFamily.OPPO_REALME_ONEPLUS, OemDetector.detectFamily("realme", "realme"))
        assertEquals(OemFamily.OPPO_REALME_ONEPLUS, OemDetector.detectFamily("OnePlus", "OnePlus"))
        assertEquals(OemFamily.VIVO_IQOO, OemDetector.detectFamily("vivo", "vivo"))
        assertEquals(OemFamily.VIVO_IQOO, OemDetector.detectFamily("vivo", "iQOO"))
        assertEquals(OemFamily.MOTOROLA, OemDetector.detectFamily("motorola", "motorola"))
        assertEquals(OemFamily.MOTOROLA, OemDetector.detectFamily("Moto", "edge"))
        assertEquals(OemFamily.GENERIC_ANDROID, OemDetector.detectFamily("Google", "google"))
        assertEquals(OemFamily.GENERIC_ANDROID, OemDetector.detectFamily("Nothing", "Nothing"))
        assertEquals(OemFamily.GENERIC_ANDROID, OemDetector.detectFamily(null, null))
    }

    @Test
    fun detectProfile_everyFamilyHasUniqueStepIdsAndAtLeastOneCriticalStep() {
        for (family in OemFamily.entries) {
            val profile = OemDetector.profileForFamily(family)
            assertEquals(family, profile.family)
            assertTrue("Profile $family must have steps", profile.steps.isNotEmpty())
            assertEquals(
                "Profile $family must have unique step IDs",
                profile.steps.size,
                profile.steps.map { it.id }.toSet().size
            )
            assertTrue(
                "Profile $family must have at least one CRITICAL step",
                profile.steps.any { it.priority == OemStepPriority.CRITICAL }
            )
        }
    }

    @Test
    fun buildCandidateIntents_everyDeepLinkableTargetEndsWithSafeFallback() {
        for (target in OemDeepLinkTarget.entries) {
            val candidates = OemSettingsIntentResolver.buildCandidateIntents(
                target = target,
                packageName = "com.example.gemvault",
                sdkInt = 34
            )
            if (target == OemDeepLinkTarget.MANUAL_RECENTS_LOCK) {
                assertTrue(candidates.isEmpty())
            } else {
                assertTrue("Target $target must have at least one candidate", candidates.isNotEmpty())
                assertTrue(
                    "Target $target must end with a safe fallback candidate",
                    candidates.last().isFallback
                )
            }
        }

        // Exact alarm omits ACTION_REQUEST_SCHEDULE_EXACT_ALARM below API 31 but keeps fallback.
        val api30ExactAlarm = OemSettingsIntentResolver.buildCandidateIntents(
            target = OemDeepLinkTarget.ANDROID_EXACT_ALARM_SETTINGS,
            packageName = "com.example.gemvault",
            sdkInt = 30
        )
        assertEquals(1, api30ExactAlarm.size)
        assertTrue(api30ExactAlarm.single().isFallback)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, api30ExactAlarm.single().intent.action)
    }

    @Test
    fun launchTarget_catchesSecurityExceptionOnPrimaryOemActivity_andCascadesToFallback() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val shadowPm = Shadows.shadowOf(baseContext.packageManager)

        val primaryCandidate = OemSettingsIntentResolver.buildCandidateIntents(
            target = OemDeepLinkTarget.XIAOMI_AUTOSTART,
            packageName = baseContext.packageName
        ).first()
        val fallbackCandidate = OemSettingsIntentResolver.buildCandidateIntents(
            target = OemDeepLinkTarget.XIAOMI_AUTOSTART,
            packageName = baseContext.packageName
        ).last()

        // Register both primary OEM component and App Info fallback in Robolectric PackageManager.
        shadowPm.addResolveInfoForIntent(
            primaryCandidate.intent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = primaryCandidate.intent.component!!.packageName
                    name = primaryCandidate.intent.component!!.className
                }
            }
        )
        shadowPm.addResolveInfoForIntent(
            fallbackCandidate.intent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "com.android.settings.applications.InstalledAppDetails"
                }
            }
        )

        val launchedIntents = mutableListOf<Intent>()
        val throwingContext = object : ContextWrapper(baseContext) {
            override fun startActivity(intent: Intent) {
                launchedIntents.add(intent)
                if (intent.component?.packageName == "com.miui.securitycenter") {
                    throw SecurityException("Unexported OEM activity on Android 15")
                }
            }
        }

        val result = OemSettingsIntentResolver.launchTarget(throwingContext, OemDeepLinkTarget.XIAOMI_AUTOSTART)
        assertTrue("Expected fallback launch result, got $result", result is OemLaunchResult.LaunchedFallback)
        assertFalse(launchedIntents.isEmpty())
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launchedIntents.last().action)

        // Manual target returns ManualInstructionOnly without calling startActivity.
        val manualResult = OemSettingsIntentResolver.launchTarget(throwingContext, OemDeepLinkTarget.MANUAL_RECENTS_LOCK)
        assertTrue(manualResult is OemLaunchResult.ManualInstructionOnly)
    }
}
