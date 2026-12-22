package com.example.gemvault

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.BrowserBlockDecision
import com.example.gemvault.blocker.BrowserBlockReason
import com.example.gemvault.blocker.BrowserBlockerEngine
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.data.local.model.FocusSessionStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.MonotonicClockState
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.receiver.reconcileStrictLockStores
import com.example.gemvault.scheduler.ScheduleTriggerCalculator
import com.example.gemvault.ui.common.ScheduleDayBits
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HighSeverityAuditRegressionTest {

    @Before
    fun setUp() {
        resetSingletons()
    }

    @After
    fun tearDown() {
        resetSingletons()
    }

    private fun resetSingletons() {
        BlockerEngineCoordinator.resetForTest()
        FocusEngineCoordinator.resetForTest()
        GemVaultDatabase.resetForTest()
        val context = ApplicationProvider.getApplicationContext<Context>()
        DirectBootLockStore.replaceAllFromEntities(
            context,
            emptyList(),
            nowElapsedMs = 1L,
            nowWallMs = 1L
        )
    }

    @Test
    fun browserBlocker_percentEncodedUnreservedCharacters_cannotBypassRules() {
        val encodedShort = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://www.youtube.com/%73horts/abc",
            blockWebShortForm = true,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList()
        )
        assertTrue(encodedShort is BrowserBlockDecision.Blocked)
        assertEquals(
            BrowserBlockReason.WEB_SHORT_FORM,
            (encodedShort as BrowserBlockDecision.Blocked).reason
        )

        val encodedHost = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://www.%79outube.com/shorts/abc",
            blockWebShortForm = true,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = emptyList()
        )
        assertTrue(encodedHost is BrowserBlockDecision.Blocked)
        assertEquals(
            BrowserBlockReason.WEB_SHORT_FORM,
            (encodedHost as BrowserBlockDecision.Blocked).reason
        )

        val encodedAdult = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://example.com/%70orn",
            blockWebShortForm = false,
            blockWebsitesEnabled = false,
            browserStudyModeEnabled = false,
            adultFilterEnabled = true,
            rules = emptyList()
        )
        assertTrue(encodedAdult is BrowserBlockDecision.Blocked)
        assertEquals(
            BrowserBlockReason.ADULT_CONTENT,
            (encodedAdult as BrowserBlockDecision.Blocked).reason
        )

        val encodedKeyword = BrowserBlockerEngine.evaluateUrl(
            rawUrl = "https://example.com/search?q=%67ambling",
            blockWebShortForm = false,
            blockWebsitesEnabled = true,
            browserStudyModeEnabled = false,
            adultFilterEnabled = false,
            rules = listOf(
                WebsiteRuleEntity(pattern = "gambling", ruleType = WebsiteRuleType.BLOCK)
            )
        )
        assertTrue(encodedKeyword is BrowserBlockDecision.Blocked)
        assertEquals(
            BrowserBlockReason.CUSTOM_BLOCKED_SITE,
            (encodedKeyword as BrowserBlockDecision.Blocked).reason
        )

        // Decode exactly once: double-encoded input must not become a new blocking signature.
        assertEquals(
            "/%2573horts",
            BrowserBlockerEngine.normalizeUrlOrDomain("https://example.com/%2573horts")?.path
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun externalDetectionRules_discoversSystemOemSettings_butExcludesNonSystemAndPackageInstaller() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowPackageManager = Shadows.shadowOf(context.packageManager)

        fun registerHandler(intent: Intent, pkg: String, isSystem: Boolean) {
            val appInfo = ApplicationInfo().apply {
                packageName = pkg
                flags = if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0
            }
            val activity = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.SettingsActivity"
                applicationInfo = appInfo
            }
            shadowPackageManager.addResolveInfoForIntent(
                intent,
                ResolveInfo().apply { activityInfo = activity }
            )
        }

        val oemPackage = "com.vivo.settings"
        val nonSystemPackage = "com.example.fake.settings"
        val installerPackage = "com.android.packageinstaller"
        registerHandler(Intent(Settings.ACTION_SETTINGS), oemPackage, isSystem = true)
        registerHandler(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            nonSystemPackage,
            isSystem = false
        )
        registerHandler(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ),
            installerPackage,
            isSystem = true
        )

        val rules = ExternalDetectionRules.loadFromAssets(context)
        assertTrue(oemPackage in rules.settingsPackages)
        assertFalse(nonSystemPackage in rules.settingsPackages)
        assertFalse(installerPackage in rules.settingsPackages)
    }

    @Test
    fun studyHomeAllowlist_usesResolvedOemSettings_butNeverAllowsPackageInstaller() {
        val runtime = FocusRuntimeState(
            sessionId = 41L,
            config = FocusSessionConfig(
                allowedStudyPackages = emptySet(),
                ultraFocus = UltraFocusConfig(blockHomeScreen = true)
            ),
            phaseTargetMs = 60_000L,
            phaseElapsedMs = 0L,
            totalFocusElapsedMs = 0L,
            startWallMs = 1_000L,
            clockState = MonotonicClockState(
                phaseStartElapsedMs = 1_000L,
                accumulatedPhaseElapsedMs = 0L,
                bootCountAtStart = 1,
                lastCheckpointElapsedMs = 1_000L,
                isPaused = false
            )
        )
        val rules = ExternalDetectionRules(
            settingsPackages = setOf("com.vivo.settings", "com.android.packageinstaller")
        )

        assertFalse(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = runtime,
                packageName = "com.vivo.settings",
                isAlwaysAllowed = false,
                rules = rules
            )
        )
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = runtime,
                packageName = "com.android.packageinstaller",
                isAlwaysAllowed = false,
                rules = rules
            )
        )
        assertTrue(
            FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = runtime,
                packageName = "com.instagram.android",
                isAlwaysAllowed = false,
                rules = rules
            )
        )
    }

    @Test
    fun ensureUnlockedRulesStarted_restartsCollectorWhenInitializedSnapshotOutlivesFailure() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = BlockerEngineCoordinator.getInstance(context)
        coordinator.ensureUnlockedRulesStarted()

        var attempts = 0
        while (!coordinator.snapshot.isInitialized && attempts < 100) {
            delay(20L)
            attempts++
        }
        assertTrue(coordinator.snapshot.isInitialized)

        // Reproduce the exact state left by the collector's onFailure branch.
        val field = BlockerEngineCoordinator::class.java.getDeclaredField("isCollectingStarted")
        field.isAccessible = true
        val collectorRunning = field.get(coordinator) as AtomicBoolean
        assertTrue(collectorRunning.get())
        collectorRunning.set(false)

        coordinator.ensureUnlockedRulesStarted()
        assertTrue(
            "An initialized snapshot must not prevent collector restart after a failure",
            collectorRunning.get()
        )
    }

    @Test
    fun reconcileStrictLockStores_preservesActiveDbOnlyLockAndRestoresMirror() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        db.focusSessionDao().insertNew(
            FocusSessionEntity(
                id = 41L,
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-20",
                startWallMs = 10_000L
            )
        )
        val lock = StrictLockStateEntity(
            lockId = "db_only_active",
            sourceType = "FOCUS_SESSION",
            sourceId = "41",
            startWallMs = 10_000L,
            startElapsedRealtimeMs = 1_000L,
            durationMs = 60_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(lock)

        reconcileStrictLockStores(
            context = context,
            currentElapsedMs = 5_000L,
            nowWallMs = 15_000L,
            currentBootCount = 1
        )

        assertNotNull(db.strictLockStateDao().getById(lock.lockId))
        val mirrored = DirectBootLockStore.loadAll(context).single { it.lockId == lock.lockId }
        assertEquals(5_000L, mirrored.lastKnownElapsedRealtimeMs)
        assertEquals(15_000L, mirrored.lastKnownWallMs)
        assertTrue(mirrored.uninstallProtected)
    }

    @Test
    fun reconcileStrictLockStores_rebasesDbOnlyLockAcrossReboot_withoutResettingDuration() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        db.focusSessionDao().insertNew(
            FocusSessionEntity(
                id = 43L,
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 30 * 60_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-20",
                startWallMs = 100_000L
            )
        )
        val lock = StrictLockStateEntity(
            lockId = "db_only_reboot",
            sourceType = "FOCUS_SESSION",
            sourceId = "43",
            startWallMs = 100_000L,
            startElapsedRealtimeMs = 50_000L,
            durationMs = 30 * 60_000L,
            bootCountAtStart = 7,
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(lock)

        reconcileStrictLockStores(
            context = context,
            currentElapsedMs = 5_000L,
            nowWallMs = 220_000L,
            currentBootCount = 8
        )

        val restoredDb = requireNotNull(db.strictLockStateDao().getById(lock.lockId)) {
            "Active DB-only lock was deleted during reboot reconciliation"
        }
        assertEquals(5_000L, restoredDb.startElapsedRealtimeMs)
        assertEquals(8, restoredDb.bootCountAtStart)
        assertEquals(120_000L, restoredDb.accumulatedPreRebootMs)
        assertEquals(lock.durationMs, restoredDb.durationMs)

        val mirrored = DirectBootLockStore.loadAll(context).single { it.lockId == lock.lockId }
        assertEquals(5_000L, mirrored.startElapsedRealtimeMs)
        assertEquals(8, mirrored.bootCountAtStart)
        assertEquals(120_000L, mirrored.accumulatedPreRebootMs)
        assertEquals(lock.durationMs, mirrored.durationMs)
    }

    @Test
    fun reconcileStrictLockStores_deletesOnlyDbOnlyLockProvenExpired() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = GemVaultDatabase.getInstance(context)
        db.focusSessionDao().insertNew(
            FocusSessionEntity(
                id = 42L,
                mode = FocusMode.TIMER,
                tagId = 1L,
                targetDurationMs = 5_000L,
                actualDurationMs = 0L,
                status = FocusSessionStatus.RUNNING,
                dayKey = "2026-12-20",
                startWallMs = 10_000L
            )
        )
        val lock = StrictLockStateEntity(
            lockId = "db_only_expired",
            sourceType = "FOCUS_SESSION",
            sourceId = "42",
            startWallMs = 10_000L,
            startElapsedRealtimeMs = 1_000L,
            durationMs = 5_000L,
            bootCountAtStart = 1,
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(lock)

        reconcileStrictLockStores(
            context = context,
            currentElapsedMs = 10_000L,
            nowWallMs = 20_000L,
            currentBootCount = 1
        )

        assertNull(db.strictLockStateDao().getById(lock.lockId))
        assertTrue(DirectBootLockStore.loadAll(context).none { it.lockId == lock.lockId })
    }

    @Test
    fun scheduleTimeRangeValidation_rejectsEqualTimes_andPreservesOvernightWindows() {
        val now = LocalDateTime.of(2026, 12, 20, 23, 30)
        val zone = ZoneId.of("UTC")
        val equalTime = ScheduleEntity(
            title = "Invalid equal-time schedule",
            emoji = "📚",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = ScheduleDayBits.ALL_DAYS,
            startMinuteOfDay = 23 * 60,
            endMinuteOfDay = 23 * 60,
            isEnabled = true
        )

        assertFalse(ScheduleTriggerCalculator.isValidTimeRange(23 * 60, 23 * 60))
        assertNull(ScheduleTriggerCalculator.computeUpcomingWindow(equalTime, now, zone))

        val overnight = equalTime.copy(endMinuteOfDay = 7 * 60)
        assertTrue(ScheduleTriggerCalculator.isValidTimeRange(23 * 60, 7 * 60))
        assertNotNull(ScheduleTriggerCalculator.computeUpcomingWindow(overnight, now, zone))
    }
}
