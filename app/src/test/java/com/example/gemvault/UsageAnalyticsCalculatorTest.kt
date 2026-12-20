package com.example.gemvault

import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.usage.UsageAnalyticsCalculator
import com.example.gemvault.data.usage.UsageFilterCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class UsageAnalyticsCalculatorTest {

    private fun snap(
        day: LocalDate,
        pkg: String,
        mins: Long,
        bucket: AppBucket
    ) = DailyUsageSnapshotEntity(
        dayKey = day.toString(),
        packageName = pkg,
        foregroundMs = mins * 60_000L,
        launchCount = 3,
        blockedAttemptCount = 0,
        bucketSnapshot = bucket,
        lastSyncedMs = 1_000L
    )

    @Test
    fun weeklySummary_calculatesDailyAverageAndCategorySpecificDeltaVsLastWeek() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val thisMonday = UsageAnalyticsCalculator.weekStartMonday(today) // 2026-12-07
        val lastMonday = thisMonday.minusWeeks(1) // 2026-11-30

        val categories = mapOf(
            "com.google.android.youtube" to AppCategoryEntity("com.google.android.youtube", AppBucket.DISTRACTING, false, false, 1L),
            "com.google.android.googlequicksearchbox" to AppCategoryEntity("com.google.android.googlequicksearchbox", AppBucket.PRODUCTIVE, false, false, 1L),
            "com.whatsapp" to AppCategoryEntity("com.whatsapp", AppBucket.OTHERS, false, false, 1L)
        )

        val snapshotsByDay = mutableMapOf<String, List<DailyUsageSnapshotEntity>>()
        // Last week: 2 days with 120m distracting, 30m productive, 10m others each -> avg 160m total, 120m dist, 30m prod
        listOf(lastMonday, lastMonday.plusDays(1)).forEach { d ->
            snapshotsByDay[d.toString()] = listOf(
                snap(d, "com.google.android.youtube", 120, AppBucket.DISTRACTING),
                snap(d, "com.google.android.googlequicksearchbox", 30, AppBucket.PRODUCTIVE),
                snap(d, "com.whatsapp", 10, AppBucket.OTHERS)
            )
        }

        // This week (Mon, Tue, Wed = 3 days):
        // Mon: 240m dist, 60m prod, 20m others
        // Tue: 180m dist, 60m prod, 20m others
        // Wed: 46m dist, 19m prod, 2m others -> totals: 466m dist, 139m prod, 42m others (647m all)
        snapshotsByDay[thisMonday.toString()] = listOf(
            snap(thisMonday, "com.google.android.youtube", 240, AppBucket.DISTRACTING),
            snap(thisMonday, "com.google.android.googlequicksearchbox", 60, AppBucket.PRODUCTIVE),
            snap(thisMonday, "com.whatsapp", 20, AppBucket.OTHERS)
        )
        snapshotsByDay[thisMonday.plusDays(1).toString()] = listOf(
            snap(thisMonday.plusDays(1), "com.google.android.youtube", 180, AppBucket.DISTRACTING),
            snap(thisMonday.plusDays(1), "com.google.android.googlequicksearchbox", 60, AppBucket.PRODUCTIVE),
            snap(thisMonday.plusDays(1), "com.whatsapp", 20, AppBucket.OTHERS)
        )
        snapshotsByDay[today.toString()] = listOf(
            snap(today, "com.google.android.youtube", 46, AppBucket.DISTRACTING),
            snap(today, "com.google.android.googlequicksearchbox", 19, AppBucket.PRODUCTIVE),
            snap(today, "com.whatsapp", 2, AppBucket.OTHERS)
        )

        val allSummary = UsageAnalyticsCalculator.computeWeekSummary(
            weekStart = thisMonday,
            today = today,
            snapshotsByDay = snapshotsByDay,
            appCategories = categories,
            filter = UsageFilterCategory.ALL
        )
        assertEquals(3, allSummary.activeDaysCount)
        assertEquals(today, allSummary.displayedEndDate)
        // 647m / 3 = 215m 40s avg vs 160m last week -> +35%
        assertEquals((647L * 60_000L) / 3L, allSummary.filteredDailyAvgMs)
        assertEquals(35, allSummary.deltaVsLastWeekPercent)

        // Productive filter recalculates hero avg and delta vs last week independently:
        // This week prod avg = 139m / 3 = 46m 20s vs last week 30m -> +54%
        val prodSummary = UsageAnalyticsCalculator.computeWeekSummary(
            weekStart = thisMonday,
            today = today,
            snapshotsByDay = snapshotsByDay,
            appCategories = categories,
            filter = UsageFilterCategory.PRODUCTIVE
        )
        assertEquals((139L * 60_000L) / 3L, prodSummary.filteredDailyAvgMs)
        assertEquals(54, prodSummary.deltaVsLastWeekPercent)

        // Empty previous week yields null delta instead of crashing or showing infinity
        val noPrevSummary = UsageAnalyticsCalculator.computeWeekSummary(
            weekStart = lastMonday,
            today = today,
            snapshotsByDay = snapshotsByDay,
            appCategories = categories,
            filter = UsageFilterCategory.ALL
        )
        assertNull(noPrevSummary.deltaVsLastWeekPercent)
    }

    @Test
    fun dynamicYAxisScaling_dualStudySupport_andFormattingMatchSpec() {
        assertEquals(2, UsageAnalyticsCalculator.computeChartMaxHours(19 * 60_000L))
        assertEquals(2, UsageAnalyticsCalculator.computeChartMaxHours(95 * 60_000L))
        assertEquals(4, UsageAnalyticsCalculator.computeChartMaxHours(190 * 60_000L))
        assertEquals(8, UsageAnalyticsCalculator.computeChartMaxHours((7 * 60 + 30) * 60_000L))

        assertTrue(UsageAnalyticsCalculator.supportsDualStudyCategories("com.google.android.youtube"))
        assertTrue(UsageAnalyticsCalculator.supportsDualStudyCategories("com.android.chrome"))
        assertFalse(UsageAnalyticsCalculator.supportsDualStudyCategories("com.instagram.android"))

        val today = LocalDate.of(2026, 12, 9)
        assertEquals("Today - Wed, 09 Dec", UsageAnalyticsCalculator.formatDailyDateSubtitle(today, today))
        assertEquals("Tue, 08 Dec", UsageAnalyticsCalculator.formatDailyDateSubtitle(today.minusDays(1), today))
        assertEquals("07 Dec - 09 Dec", UsageAnalyticsCalculator.formatWeeklyRangeSubtitle(LocalDate.of(2026, 12, 7), today))
        assertEquals("- 31% vs last week", UsageAnalyticsCalculator.formatDeltaVsLastWeek(-31))
        assertEquals("+ 12% vs last week", UsageAnalyticsCalculator.formatDeltaVsLastWeek(12))
    }
}
