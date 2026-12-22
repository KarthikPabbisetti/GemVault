package com.example.gemvault

import android.content.Context
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.BlockerRulesSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.EffectiveLockProjection
import com.example.gemvault.data.local.EffectiveLockStateSource
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BlockerEngineReadOnlyProjectionTest {

    private lateinit var context: Context
    private lateinit var db: GemVaultDatabase
    private lateinit var fakeLockSource: MutableStateFlow<EffectiveLockProjection>
    private lateinit var coordinator: BlockerEngineCoordinator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DirectBootLockStore.clearForTest(context)
        db = Room.inMemoryDatabaseBuilder(context, GemVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fakeLockSource = MutableStateFlow(EffectiveLockProjection(generation = 1L, ready = true, locks = emptyList()))
        coordinator = BlockerEngineCoordinator.createForTest(
            context = context,
            database = db,
            effectiveLockSource = object : EffectiveLockStateSource {
                override val effectiveLocks: StateFlow<EffectiveLockProjection> = fakeLockSource
            }
        )
    }

    @After
    fun tearDown() {
        BlockerEngineCoordinator.closeForTest(coordinator)
        DirectBootLockStore.clearForTest(context)
        db.close()
    }

    @Test
    fun blockerEvaluation_readsEffectiveProjection_andNeverMutatesRoomOrDirectBootStore() = runBlocking {
        // Seed an expired lock in Room & DE to verify BlockerEngineCoordinator NEVER deletes/replaces it.
        val expiredEntity = StrictLockStateEntity(
            lockId = "stale_expired",
            sourceType = "FOCUS_SESSION",
            sourceId = "77",
            startWallMs = 1_000L,
            startElapsedRealtimeMs = 100L,
            durationMs = 1_000L,
            bootCountAtStart = 1,
            hideHomeScreen = true,
            uninstallProtected = true
        )
        db.strictLockStateDao().upsert(expiredEntity)
        DirectBootLockStore.upsertLock(context, expiredEntity, nowElapsedMs = 200L, nowWallMs = 1_100L)
        val rawBefore = DirectBootLockStore.prefs(context).getString(DirectBootLockStore.KEY_LOCKS_JSON, null)

        // Feed the expired lock in the snapshot and exercise read-only query methods.
        BlockerEngineCoordinator.setSnapshotForTest(
            coordinator,
            BlockerRulesSnapshot(
                isInitialized = true,
                strictLocks = listOf(expiredEntity)
            )
        )
        assertFalse(coordinator.isSplitScreenBlockedNow())
        assertFalse(coordinator.isFloatingWindowBlockedNow())
        assertFalse(coordinator.isHideHomeScreenActive())
        assertFalse(coordinator.isUninstallProtectedNow(ytDetoxStrict = false, igDetoxStrict = false))

        // Room row and DE JSON MUST remain untouched.
        assertNotNull(db.strictLockStateDao().getById("stale_expired"))
        assertEquals(rawBefore, DirectBootLockStore.prefs(context).getString(DirectBootLockStore.KEY_LOCKS_JSON, null))
    }

    @Test
    fun alwaysAllowedPackage_neverBlockedByScheduleDetoxOrAppLimit() {
        val now = LocalDateTime.of(2026, 12, 22, 10, 0)
        val alwaysAllowedPackages = listOf(
            "com.google.android.dialer",
            "com.android.systemui",
            "com.phonepe.app",
            "com.google.android.apps.nbu.paisa.user"
        )
        val blockedJson = alwaysAllowedPackages.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        val schedule = ScheduleEntity(
            id = 1L,
            title = "Strict Block",
            emoji = "🔒",
            type = ScheduleType.RECURRING,
            daysOfWeekBitmask = 127,
            startMinuteOfDay = 0,
            endMinuteOfDay = 1439,
            isEnabled = true,
            status = ScheduleStatus.ACTIVE,
            blockedPackagesJson = blockedJson
        )
        val limits = alwaysAllowedPackages.associateWith { pkg ->
            AppLimitEntity(
                packageName = pkg,
                dailyBudgetMs = 60_000L,
                isEnabled = true,
                strictLockedUntilMs = System.currentTimeMillis() + 3_600_000L,
                lastResetDayKey = LocalDate.now().toString()
            )
        }
        val categories = alwaysAllowedPackages.associateWith { pkg ->
            AppCategoryEntity(
                packageName = pkg,
                bucket = AppBucket.OTHERS,
                isUserOverridden = false,
                isAlwaysAllowed = true,
                updatedAtMs = 1_000L
            )
        }

        BlockerEngineCoordinator.setSnapshotForTest(
            coordinator,
            BlockerRulesSnapshot(
                isInitialized = true,
                schedules = listOf(schedule),
                scheduleBlockedPackagesById = mapOf(1L to alwaysAllowedPackages.toSet()),
                appLimitsByPackage = limits,
                categoriesByPackage = categories
            )
        )

        for (pkg in alwaysAllowedPackages) {
            assertFalse(
                "Always-allowed package $pkg must never be blocked",
                coordinator.isPackageBlockedByFocusOrLimitOrRules(pkg, now)
            )
        }
    }

    @Test
    fun packageInstaller_notAlwaysAllowed_remainsProtectable() {
        assertFalse(
            AppCategoryClassifier.isAlwaysAllowed("com.google.android.packageinstaller", null)
        )
        assertFalse(
            AppCategoryClassifier.isAlwaysAllowed("com.android.packageinstaller", null)
        )
    }

    @Test
    fun legacySchedulePolicyWithBlockHomeScreenTrue_neverBlocksHomeScreen() {
        val decoded = ScheduleExtraPolicy.decodeMap("1|Morning+Chime|5|4|true|true")
        assertFalse(decoded[1L]!!.blockHomeScreen)

        BlockerEngineCoordinator.setSnapshotForTest(
            coordinator,
            BlockerRulesSnapshot(
                isInitialized = true,
                prefs = UserPreferences(schedulePolicies = decoded),
                strictLocks = emptyList()
            )
        )
        assertFalse(coordinator.isHideHomeScreenActive())
    }
}
