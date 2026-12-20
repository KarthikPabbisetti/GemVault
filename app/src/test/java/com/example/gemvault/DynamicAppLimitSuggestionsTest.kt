package com.example.gemvault

import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.ui.blocks.buildDynamicAppLimitSuggestions
import com.example.gemvault.ui.blocks.computeSuggestedInitialMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicAppLimitSuggestionsTest {

    private fun snapshot(
        dayKey: String,
        pkg: String,
        foregroundMs: Long,
        bucket: AppBucket = AppBucket.OTHERS
    ) = DailyUsageSnapshotEntity(
        dayKey = dayKey,
        packageName = pkg,
        foregroundMs = foregroundMs,
        launchCount = 1,
        blockedAttemptCount = 0,
        bucketSnapshot = bucket,
        lastSyncedMs = 1_000L
    )

    @Test
    fun ranksByTodayUsage_excludesUninstalledAndAlwaysAllowed_capsAtThree() {
        val installed = listOf(
            InstalledAppItem("com.google.android.dialer", "Phone", false),
            InstalledAppItem("com.custom.always", "Custom Safe", false),
            InstalledAppItem("com.instagram.android", "Instagram", true),
            InstalledAppItem("com.google.android.youtube", "YouTube", true),
            InstalledAppItem("com.reddit.frontpage", "Reddit", true),
            InstalledAppItem("com.discord", "Discord", true)
        )
        val categories = mapOf(
            "com.custom.always" to AppCategoryEntity(
                packageName = "com.custom.always",
                bucket = AppBucket.OTHERS,
                isUserOverridden = true,
                isAlwaysAllowed = true,
                updatedAtMs = 1_000L
            )
        )
        val today = listOf(
            snapshot("2026-12-18", "com.uninstalled.app", 180 * 60_000L),
            snapshot("2026-12-18", "com.google.android.dialer", 120 * 60_000L),
            snapshot("2026-12-18", "com.custom.always", 110 * 60_000L),
            snapshot("2026-12-18", "com.instagram.android", 80 * 60_000L),
            snapshot("2026-12-18", "com.google.android.youtube", 40 * 60_000L),
            snapshot("2026-12-18", "com.reddit.frontpage", 20 * 60_000L),
            snapshot("2026-12-18", "com.discord", 10 * 60_000L)
        )

        val result = buildDynamicAppLimitSuggestions(
            todayUsageSnapshots = today,
            recentUsageSnapshots = today,
            installedApps = installed,
            appCategories = categories
        )

        assertEquals(
            listOf("com.instagram.android", "com.google.android.youtube", "com.reddit.frontpage"),
            result.map { it.packageName }
        )
        assertEquals("Used 1h 20m today", result[0].subtitle)
        assertEquals(60, result[0].initialMinutes)
        assertEquals("Used 40m today", result[1].subtitle)
        assertEquals(30, result[1].initialMinutes)
        assertEquals("Used 20m today", result[2].subtitle)
        assertEquals(15, result[2].initialMinutes)
    }

    @Test
    fun fallsBackToTotalRecentUsage_whenTodayUsageIsEmptyOrZero() {
        val installed = listOf(
            InstalledAppItem("com.instagram.android", "Instagram", true),
            InstalledAppItem("com.reddit.frontpage", "Reddit", true),
            InstalledAppItem("com.discord", "Discord", true),
            InstalledAppItem("com.chess", "Chess", false)
        )
        val recent = listOf(
            snapshot("2026-12-16", "com.reddit.frontpage", 50 * 60_000L),
            snapshot("2026-12-17", "com.reddit.frontpage", 50 * 60_000L), // 100m total
            snapshot("2026-12-17", "com.instagram.android", 90 * 60_000L),
            snapshot("2026-12-17", "com.discord", 30 * 60_000L),
            snapshot("2026-12-17", "com.chess", 10 * 60_000L)
        )

        val result = buildDynamicAppLimitSuggestions(
            todayUsageSnapshots = listOf(snapshot("2026-12-18", "com.chess", 0L)),
            recentUsageSnapshots = recent,
            installedApps = installed,
            appCategories = emptyMap()
        )

        assertEquals(
            listOf("com.reddit.frontpage", "com.instagram.android", "com.discord"),
            result.map { it.packageName }
        )
        result.forEach { suggestion ->
            assertEquals("Most used recently", suggestion.subtitle)
            assertEquals(30, suggestion.initialMinutes)
        }
    }

    @Test
    fun fallsBackToUpToTwoDistractingInstalledApps_whenNoUsageAvailable() {
        val installed = listOf(
            InstalledAppItem("com.ichi2.anki", "Anki", false),
            InstalledAppItem("com.instagram.android", "Instagram", true),
            InstalledAppItem("com.example.game", "Cool Game", false),
            InstalledAppItem("com.discord", "Discord", true)
        )
        val categories = mapOf(
            "com.example.game" to AppCategoryEntity(
                packageName = "com.example.game",
                bucket = AppBucket.DISTRACTING,
                isUserOverridden = false,
                isAlwaysAllowed = false,
                updatedAtMs = 1_000L
            )
        )

        val result = buildDynamicAppLimitSuggestions(
            todayUsageSnapshots = emptyList(),
            recentUsageSnapshots = emptyList(),
            installedApps = installed,
            appCategories = categories
        )

        assertEquals(2, result.size)
        assertEquals(listOf("com.discord", "com.instagram.android"), result.map { it.packageName })
        result.forEach { suggestion ->
            assertEquals("Tap + Add to set a daily limit", suggestion.subtitle)
            assertEquals(30, suggestion.initialMinutes)
        }
    }

    @Test
    fun returnsEmpty_whenInstalledAppsHasNoEligibleSuggestions() {
        val installedOnlyProductive = listOf(
            InstalledAppItem("com.ichi2.anki", "Anki", false),
            InstalledAppItem("com.google.android.dialer", "Phone", false)
        )

        assertTrue(
            buildDynamicAppLimitSuggestions(
                todayUsageSnapshots = emptyList(),
                recentUsageSnapshots = emptyList(),
                installedApps = emptyList(),
                appCategories = emptyMap()
            ).isEmpty()
        )
        assertTrue(
            buildDynamicAppLimitSuggestions(
                todayUsageSnapshots = emptyList(),
                recentUsageSnapshots = emptyList(),
                installedApps = installedOnlyProductive,
                appCategories = emptyMap()
            ).isEmpty()
        )
    }

    @Test
    fun computeSuggestedInitialMinutes_roundsToNearest5AndClamps() {
        assertEquals(30, computeSuggestedInitialMinutes(0L))
        assertEquals(30, computeSuggestedInitialMinutes(14 * 60_000L))
        assertEquals(15, computeSuggestedInitialMinutes(15 * 60_000L))
        assertEquals(30, computeSuggestedInitialMinutes(40 * 60_000L))
        assertEquals(45, computeSuggestedInitialMinutes(60 * 60_000L))
        assertEquals(90, computeSuggestedInitialMinutes(120 * 60_000L))
        assertEquals(240, computeSuggestedInitialMinutes(400 * 60_000L))
    }
}
