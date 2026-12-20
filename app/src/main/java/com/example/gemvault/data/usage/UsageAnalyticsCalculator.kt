package com.example.gemvault.data.usage

import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class UsageRangeTab(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly")
}

enum class UsageFilterCategory(val label: String) {
    ALL("All apps"),
    DISTRACTING("Distracting"),
    PRODUCTIVE("Productive"),
    OTHERS("Others")
}

data class BucketTotalsMs(
    val distractingMs: Long = 0L,
    val productiveMs: Long = 0L,
    val othersMs: Long = 0L
) {
    val totalMs: Long get() = distractingMs + productiveMs + othersMs

    fun forFilter(filter: UsageFilterCategory): Long = when (filter) {
        UsageFilterCategory.ALL -> totalMs
        UsageFilterCategory.DISTRACTING -> distractingMs
        UsageFilterCategory.PRODUCTIVE -> productiveMs
        UsageFilterCategory.OTHERS -> othersMs
    }
}

data class WeeklySummaryMetrics(
    val weekStart: LocalDate,
    val displayedEndDate: LocalDate,
    val activeDaysCount: Int,
    val hasData: Boolean,
    val dailyAvgTotals: BucketTotalsMs,
    val filteredDailyAvgMs: Long,
    val deltaVsLastWeekPercent: Int?
)

/**
 * Pure calendar-day usage aggregation, dynamic Y-axis scaling, and week-over-week delta math.
 * All date windows align strictly to local calendar [LocalDate] dayKeys.
 */
object UsageAnalyticsCalculator {

    private val BROWSER_PACKAGES: Set<String> = ExternalDetectionRules.DEFAULT_BROWSER_URL_BAR_IDS.keys

    fun weekStartMonday(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun weekDays(weekStart: LocalDate): List<LocalDate> =
        (0..6).map { weekStart.plusDays(it.toLong()) }

    fun resolveEffectiveBucket(
        packageName: String,
        snapshot: DailyUsageSnapshotEntity?,
        appCategories: Map<String, AppCategoryEntity>
    ): AppBucket = appCategories[packageName]?.bucket
        ?: snapshot?.bucketSnapshot
        ?: AppCategoryClassifier.resolveBucket(packageName, appCategories)

    fun computeDayBreakdown(
        snapshots: List<DailyUsageSnapshotEntity>,
        appCategories: Map<String, AppCategoryEntity>
    ): BucketTotalsMs {
        var distracting = 0L
        var productive = 0L
        var others = 0L
        for (item in snapshots) {
            when (resolveEffectiveBucket(item.packageName, item, appCategories)) {
                AppBucket.DISTRACTING -> distracting += item.foregroundMs
                AppBucket.PRODUCTIVE -> productive += item.foregroundMs
                AppBucket.OTHERS -> others += item.foregroundMs
            }
        }
        return BucketTotalsMs(
            distractingMs = distracting,
            productiveMs = productive,
            othersMs = others
        )
    }

    fun computeWeekSummary(
        weekStart: LocalDate,
        today: LocalDate,
        snapshotsByDay: Map<String, List<DailyUsageSnapshotEntity>>,
        appCategories: Map<String, AppCategoryEntity>,
        filter: UsageFilterCategory,
        includeDeltaVsLastWeek: Boolean = true
    ): WeeklySummaryMetrics {
        val weekEnd = weekStart.plusDays(6)
        val displayedEnd = minOf(weekEnd, today).let { if (it.isBefore(weekStart)) weekStart else it }
        val daysInWeek = weekDays(weekStart)

        var totalDist = 0L
        var totalProd = 0L
        var totalOther = 0L
        var daysWithUsage = 0

        for (day in daysInWeek) {
            if (day.isAfter(displayedEnd)) continue
            val daySnapshots = snapshotsByDay[day.toString()].orEmpty()
            val breakdown = computeDayBreakdown(daySnapshots, appCategories)
            if (breakdown.totalMs > 0L) {
                daysWithUsage += 1
            }
            totalDist += breakdown.distractingMs
            totalProd += breakdown.productiveMs
            totalOther += breakdown.othersMs
        }

        val hasData = (totalDist + totalProd + totalOther) > 0L
        val divisor = daysWithUsage.coerceAtLeast(1).toLong()
        val avgTotals = BucketTotalsMs(
            distractingMs = totalDist / divisor,
            productiveMs = totalProd / divisor,
            othersMs = totalOther / divisor
        )
        val filteredAvgMs = avgTotals.forFilter(filter)

        val deltaPercent = if (includeDeltaVsLastWeek && hasData) {
            val prevSummary = computeWeekSummary(
                weekStart = weekStart.minusWeeks(1),
                today = today,
                snapshotsByDay = snapshotsByDay,
                appCategories = appCategories,
                filter = filter,
                includeDeltaVsLastWeek = false
            )
            if (prevSummary.hasData && prevSummary.filteredDailyAvgMs > 0L) {
                val ratio = (filteredAvgMs - prevSummary.filteredDailyAvgMs).toDouble() /
                    prevSummary.filteredDailyAvgMs.toDouble()
                (ratio * 100.0).roundToInt()
            } else {
                null
            }
        } else {
            null
        }

        return WeeklySummaryMetrics(
            weekStart = weekStart,
            displayedEndDate = displayedEnd,
            activeDaysCount = daysWithUsage.coerceAtLeast(1),
            hasData = hasData,
            dailyAvgTotals = avgTotals,
            filteredDailyAvgMs = filteredAvgMs,
            deltaVsLastWeekPercent = deltaPercent
        )
    }

    /**
     * Dynamically scales the Y-axis maximum in hours to an even integer >= 2h
     * so `0h`, `max/2`, and `max` always display crisp integer labels (e.g. `0h / 1h / 2h`, `0h / 4h / 8h`).
     */
    fun computeChartMaxHours(maxDayFilteredMs: Long): Int {
        val rawHours = maxDayFilteredMs.coerceAtLeast(0L) / 3_600_000.0
        if (rawHours <= 2.0) return 2
        val ceiled = ceil(rawHours).toInt()
        return if (ceiled % 2 == 0) ceiled else ceiled + 1
    }

    fun supportsDualStudyCategories(packageName: String): Boolean =
        packageName == ShortsDetectionRules.YOUTUBE_PACKAGE || packageName in BROWSER_PACKAGES

    fun formatDailyDateSubtitle(selectedDate: LocalDate, today: LocalDate): String {
        val fmt = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.ENGLISH)
        return if (selectedDate == today) {
            "Today - ${selectedDate.format(fmt)}"
        } else {
            selectedDate.format(fmt)
        }
    }

    fun formatWeeklyRangeSubtitle(weekStart: LocalDate, displayedEndDate: LocalDate): String {
        val fmt = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH)
        return "${weekStart.format(fmt)} - ${displayedEndDate.format(fmt)}"
    }

    fun formatDeltaVsLastWeek(deltaPercent: Int): String = when {
        deltaPercent < 0 -> "- ${-deltaPercent}% vs last week"
        deltaPercent > 0 -> "+ $deltaPercent% vs last week"
        else -> "0% vs last week"
    }
}
