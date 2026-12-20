package com.example.gemvault.ui.insights

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.BucketTotalsMs
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.data.usage.UsageAnalyticsCalculator
import com.example.gemvault.data.usage.UsageFilterCategory
import com.example.gemvault.data.usage.UsageRangeTab
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.blocks.SheetDragHandle
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.resolveAppDisplayName
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultSwitch
import com.example.gemvault.ui.theme.GemVaultTheme
import java.time.LocalDate
import java.util.Locale

private val ColorDistracting = Color(0xFFFF8A1E)
private val ColorProductive = Color(0xFF7ED957)
private val ColorOthers = Color(0xFF8E908E)

private data class AppUsageRowUi(
    val packageName: String,
    val appName: String,
    val displayMs: Long,
    val distractingDisplayMs: Long,
    val productiveDisplayMs: Long,
    val launchCount: Int,
    val bucket: AppBucket,
    val isDualStudyApp: Boolean,
    val isAlwaysAllowed: Boolean,
    val activeLimit: AppLimitEntity?
)

@Composable
fun UsageStatsView(
    uiState: GemVaultAppUiState,
    onRequestUsageAccess: () -> Unit,
    onRefreshUsage: () -> Unit,
    onUpdateAppCategory: (packageName: String, bucket: AppBucket, isAlwaysAllowed: Boolean) -> Unit,
    onSaveAppLimit: (packageName: String, dailyBudgetMinutes: Int, mindfulPauseEnabled: Boolean) -> Unit,
    showBackArrow: Boolean = false,
    onBack: () -> Unit = {},
    onOpenStreakTab: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors

    val today = remember(uiState.todayDayKey) {
        runCatching { LocalDate.parse(uiState.todayDayKey) }.getOrElse { LocalDate.now() }
    }
    val currentWeekStart = remember(today) { UsageAnalyticsCalculator.weekStartMonday(today) }
    val earliestDay = remember(today) { today.minusDays(34) }
    val earliestWeekStart = remember(earliestDay) { UsageAnalyticsCalculator.weekStartMonday(earliestDay) }

    var rangeTabOrdinal by rememberSaveable { mutableIntStateOf(UsageRangeTab.DAILY.ordinal) }
    var filterOrdinal by rememberSaveable { mutableIntStateOf(UsageFilterCategory.ALL.ordinal) }
    var selectedDateEpochDay by rememberSaveable(today) { mutableStateOf(today.toEpochDay()) }
    var selectedWeekStartEpochDay by rememberSaveable(currentWeekStart) {
        mutableStateOf(currentWeekStart.toEpochDay())
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showZeroUsageApps by rememberSaveable { mutableStateOf(false) }
    var showHelpSheet by rememberSaveable { mutableStateOf(false) }
    var selectedAppPackageForEdit by rememberSaveable { mutableStateOf<String?>(null) }

    val activeRangeTab = UsageRangeTab.entries[rangeTabOrdinal.coerceIn(0, UsageRangeTab.entries.lastIndex)]
    val activeFilter = UsageFilterCategory.entries[filterOrdinal.coerceIn(0, UsageFilterCategory.entries.lastIndex)]
    val selectedDate = LocalDate.ofEpochDay(selectedDateEpochDay).let {
        if (it.isAfter(today)) today else it
    }
    val displayedWeekStart = if (activeRangeTab == UsageRangeTab.DAILY) {
        UsageAnalyticsCalculator.weekStartMonday(selectedDate)
    } else {
        LocalDate.ofEpochDay(selectedWeekStartEpochDay).let {
            if (it.isAfter(currentWeekStart)) currentWeekStart else it
        }
    }
    val weekDays = remember(displayedWeekStart) {
        UsageAnalyticsCalculator.weekDays(displayedWeekStart)
    }

    // Build calendar-day map combining recentUsageSnapshots (multi-week) + todayUsageSnapshots
    val snapshotsByDay = remember(
        uiState.recentUsageSnapshots,
        uiState.weeklyUsageSnapshots,
        uiState.todayUsageSnapshots,
        today
    ) {
        val grouped = LinkedHashMap<String, List<DailyUsageSnapshotEntity>>()
        (uiState.recentUsageSnapshots + uiState.weeklyUsageSnapshots)
            .groupBy { it.dayKey }
            .forEach { (key, list) ->
                grouped[key] = list.distinctBy { it.packageName }
            }
        val todayKey = today.toString()
        if (uiState.todayUsageSnapshots.isNotEmpty() && grouped[todayKey].isNullOrEmpty()) {
            grouped[todayKey] = uiState.todayUsageSnapshots
        }
        grouped
    }

    val todayUsageByPkg = remember(snapshotsByDay, today) {
        snapshotsByDay[today.toString()].orEmpty()
            .associateBy({ it.packageName }, { it.foregroundMs })
    }

    val isLoadingInitial = uiState.isSyncingUsage &&
        uiState.hasUsagePermission &&
        snapshotsByDay.isEmpty()

    val dayBreakdown = remember(selectedDate, snapshotsByDay, uiState.appCategories) {
        UsageAnalyticsCalculator.computeDayBreakdown(
            snapshots = snapshotsByDay[selectedDate.toString()].orEmpty(),
            appCategories = uiState.appCategories
        )
    }

    val weekSummary = remember(displayedWeekStart, today, snapshotsByDay, uiState.appCategories, activeFilter) {
        UsageAnalyticsCalculator.computeWeekSummary(
            weekStart = displayedWeekStart,
            today = today,
            snapshotsByDay = snapshotsByDay,
            appCategories = uiState.appCategories,
            filter = activeFilter
        )
    }

    val heroDurationMs = if (activeRangeTab == UsageRangeTab.DAILY) {
        dayBreakdown.forFilter(activeFilter)
    } else {
        weekSummary.filteredDailyAvgMs
    }

    val heroSubtitle = if (activeRangeTab == UsageRangeTab.DAILY) {
        UsageAnalyticsCalculator.formatDailyDateSubtitle(selectedDate, today)
    } else {
        UsageAnalyticsCalculator.formatWeeklyRangeSubtitle(
            displayedWeekStart,
            weekSummary.displayedEndDate
        )
    }

    val breakdownTotalsForLegend: BucketTotalsMs = if (activeRangeTab == UsageRangeTab.DAILY) {
        dayBreakdown
    } else {
        weekSummary.dailyAvgTotals
    }

    val canStepPrev = if (activeRangeTab == UsageRangeTab.DAILY) {
        selectedDate.isAfter(earliestDay)
    } else {
        displayedWeekStart.isAfter(earliestWeekStart)
    }
    val canStepNext = if (activeRangeTab == UsageRangeTab.DAILY) {
        selectedDate.isBefore(today)
    } else {
        displayedWeekStart.isBefore(currentWeekStart)
    }

    val limitsByPkg = remember(uiState.appLimits) { uiState.appLimits.associateBy { it.packageName } }

    // Aggregate app rows for Daily or Weekly (avg over active days in week)
    val allCategorizedRows = remember(
        activeRangeTab,
        selectedDate,
        displayedWeekStart,
        weekSummary,
        snapshotsByDay,
        uiState.installedApps,
        uiState.appCategories,
        limitsByPkg,
        activeFilter,
        searchQuery
    ) {
        val rawUsageByPkg = LinkedHashMap<String, Pair<Long, Int>>() // pkg -> (totalMs, launchCount)
        if (activeRangeTab == UsageRangeTab.DAILY) {
            snapshotsByDay[selectedDate.toString()].orEmpty().forEach { snap ->
                rawUsageByPkg[snap.packageName] = snap.foregroundMs to snap.launchCount
            }
        } else {
            val divisor = weekSummary.activeDaysCount.coerceAtLeast(1).toLong()
            val sumMs = LinkedHashMap<String, Long>()
            val sumLaunches = LinkedHashMap<String, Int>()
            weekDays.forEach { day ->
                if (!day.isAfter(weekSummary.displayedEndDate)) {
                    snapshotsByDay[day.toString()].orEmpty().forEach { snap ->
                        sumMs[snap.packageName] = (sumMs[snap.packageName] ?: 0L) + snap.foregroundMs
                        sumLaunches[snap.packageName] = (sumLaunches[snap.packageName] ?: 0) + snap.launchCount
                    }
                }
            }
            sumMs.forEach { (pkg, total) ->
                rawUsageByPkg[pkg] = (total / divisor) to ((sumLaunches[pkg] ?: 0) / divisor.toInt()).coerceAtLeast(0)
            }
        }

        val installedLabelByPkg = uiState.installedApps.associate { it.packageName to it.label }
        val candidatePackages = LinkedHashSet<String>()
        rawUsageByPkg.keys.forEach { candidatePackages.add(it) }
        uiState.installedApps.forEach { candidatePackages.add(it.packageName) }

        val q = searchQuery.trim().lowercase(Locale.ROOT)
        candidatePackages.mapNotNull { pkg ->
            val usagePair = rawUsageByPkg[pkg]
            val displayMs = usagePair?.first ?: 0L
            val launches = usagePair?.second ?: 0

            val appName = installedLabelByPkg[pkg] ?: resolveAppDisplayName(context, pkg)
            val cat = uiState.appCategories[pkg]
            val bucket = cat?.bucket ?: AppCategoryClassifier.resolveBucket(pkg, uiState.appCategories, context)

            val matchesFilter = when (activeFilter) {
                UsageFilterCategory.ALL -> true
                UsageFilterCategory.DISTRACTING -> bucket == AppBucket.DISTRACTING
                UsageFilterCategory.PRODUCTIVE -> bucket == AppBucket.PRODUCTIVE
                UsageFilterCategory.OTHERS -> bucket == AppBucket.OTHERS
            }
            if (!matchesFilter) return@mapNotNull null

            if (q.isNotEmpty() &&
                !appName.lowercase(Locale.ROOT).contains(q) &&
                !pkg.lowercase(Locale.ROOT).contains(q)
            ) {
                return@mapNotNull null
            }

            val isDual = UsageAnalyticsCalculator.supportsDualStudyCategories(pkg) &&
                bucket != AppBucket.OTHERS
            val distMs = if (bucket == AppBucket.DISTRACTING) displayMs else 0L
            val prodMs = if (bucket == AppBucket.PRODUCTIVE) displayMs else 0L

            AppUsageRowUi(
                packageName = pkg,
                appName = appName,
                displayMs = displayMs,
                distractingDisplayMs = distMs,
                productiveDisplayMs = prodMs,
                launchCount = launches,
                bucket = bucket,
                isDualStudyApp = isDual,
                isAlwaysAllowed = AppCategoryClassifier.isAlwaysAllowed(pkg, cat),
                activeLimit = limitsByPkg[pkg]
            )
        }
    }

    val activeUsageRows = remember(allCategorizedRows) {
        allCategorizedRows
            .filter { it.displayMs >= 60_000L }
            .sortedWith(
                compareByDescending<AppUsageRowUi> { it.displayMs }
                    .thenBy { it.appName.lowercase(Locale.ROOT) }
            )
    }

    val zeroUsageRows = remember(allCategorizedRows) {
        allCategorizedRows
            .filter { it.displayMs < 60_000L }
            .sortedBy { it.appName.lowercase(Locale.ROOT) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        // Sticky #0A0B0A dark obsidian header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (showBackArrow) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                } else {
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = "Usage Stats",
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onOpenStreakTab != null) {
                    Surface(
                        onClick = onOpenStreakTab,
                        shape = RoundedCornerShape(100.dp),
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocalFireDepartment,
                                contentDescription = "Streak calendar",
                                tint = ColorDistracting,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${uiState.currentStreakCount}d",
                                style = GemVaultNumericStyles.BadgeCount,
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Surface(
                    onClick = { showHelpSheet = true },
                    shape = RoundedCornerShape(100.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ChatBubbleOutline,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Help",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Full-width 2-tab bar: Daily | Weekly with 2dp white active underline + hairline divider
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
        ) {
            UsageRangeTab.entries.forEachIndexed { idx, tab ->
                val selected = rangeTabOrdinal == idx
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            rangeTabOrdinal = idx
                            if (tab == UsageRangeTab.WEEKLY) {
                                selectedWeekStartEpochDay = UsageAnalyticsCalculator
                                    .weekStartMonday(selectedDate)
                                    .toEpochDay()
                            } else {
                                val weekStart = LocalDate.ofEpochDay(selectedWeekStartEpochDay)
                                val currentSelectedWeek = UsageAnalyticsCalculator.weekStartMonday(selectedDate)
                                if (currentSelectedWeek != weekStart) {
                                    val candidate = if (weekStart == currentWeekStart) today else weekStart
                                    selectedDateEpochDay = candidate.toEpochDay()
                                }
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (selected) colors.textPrimary else Color.Transparent)
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

        if (isLoadingInitial) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(colors.canvas),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = GemVaultPalette.LeafGreen,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(38.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                if (!uiState.hasUsagePermission) {
                    item(key = "usage_permission_banner") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(GemVaultPalette.SegmentedPillFill),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = null,
                                            tint = GemVaultPalette.LeafGreen
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Allow Usage Access",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "100% on-device analytics — GemVault never uploads usage data.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                Button(
                                    onClick = onRequestUsageAccess,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(100.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = GemVaultPalette.LeafGreen,
                                        contentColor = GemVaultPalette.ObsidianCanvas
                                    )
                                ) {
                                    Text(
                                        text = "Grant Usage Access",
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // 4 Category Filter Chips (ALWAYS visible in both Daily and Weekly)
                item(key = "filter_chips_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        UsageFilterCategory.entries.forEachIndexed { idx, chip ->
                            val selected = filterOrdinal == idx
                            Surface(
                                onClick = { filterOrdinal = idx },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.primaryAccent else colors.cardBorder
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = chip.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) colors.segmentedSelectedText else colors.textSecondary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (selected) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = colors.segmentedSelectedText,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Hero Metric + < / > Date Stepper + Subtitle + Weekly Delta Pill
                item(key = "hero_metric_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    if (activeRangeTab == UsageRangeTab.DAILY) {
                                        if (canStepPrev) {
                                            selectedDateEpochDay = selectedDate.minusDays(1).toEpochDay()
                                        }
                                    } else {
                                        if (canStepPrev) {
                                            selectedWeekStartEpochDay = displayedWeekStart.minusWeeks(1).toEpochDay()
                                        }
                                    }
                                },
                                enabled = canStepPrev
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                    contentDescription = "Previous",
                                    tint = if (canStepPrev) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Text(
                                text = formatCompactDurationMs(heroDurationMs),
                                style = MaterialTheme.typography.headlineLarge.copy(
                                    fontSize = 32.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )

                            IconButton(
                                onClick = {
                                    if (activeRangeTab == UsageRangeTab.DAILY) {
                                        if (canStepNext) {
                                            selectedDateEpochDay = selectedDate.plusDays(1).toEpochDay()
                                        }
                                    } else {
                                        if (canStepNext) {
                                            selectedWeekStartEpochDay = displayedWeekStart.plusWeeks(1).toEpochDay()
                                        }
                                    }
                                },
                                enabled = canStepNext
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "Next",
                                    tint = if (canStepNext) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Text(
                            text = heroSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )

                        if (activeRangeTab == UsageRangeTab.WEEKLY && weekSummary.deltaVsLastWeekPercent != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.elevatedSheet,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text(
                                    text = UsageAnalyticsCalculator.formatDeltaVsLastWeek(
                                        weekSummary.deltaVsLastWeekPercent
                                    ),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // 7-Day Interactive Bar Chart (M T W T F S S)
                item(key = "weekly_bar_chart") {
                    Spacer(modifier = Modifier.height(20.dp))
                    WeeklyUsageBarChart(
                        weekDays = weekDays,
                        today = today,
                        snapshotsByDay = snapshotsByDay,
                        appCategories = uiState.appCategories,
                        filter = activeFilter,
                        isWeeklyMode = activeRangeTab == UsageRangeTab.WEEKLY,
                        selectedDate = selectedDate,
                        onSelectDay = { tappedDate ->
                            if (!tappedDate.isAfter(today)) {
                                selectedDateEpochDay = tappedDate.toEpochDay()
                                if (activeRangeTab == UsageRangeTab.WEEKLY) {
                                    rangeTabOrdinal = UsageRangeTab.DAILY.ordinal
                                }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }

                // 3-Column Category Breakdown Legend (ONLY when "All apps" is active)
                if (activeFilter == UsageFilterCategory.ALL) {
                    item(key = "category_legend_trio") {
                        Spacer(modifier = Modifier.height(18.dp))
                        CategoryBreakdownLegendRow(
                            totals = breakdownTotalsForLegend,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }

                // Search bar
                item(key = "search_apps_field") {
                    Spacer(modifier = Modifier.height(20.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = "Search apps",
                                color = colors.textMuted
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.textMuted
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear search",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.elevatedSheet,
                            unfocusedContainerColor = colors.elevatedSheet,
                            focusedBorderColor = colors.primaryAccent,
                            unfocusedBorderColor = colors.cardBorder,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )
                }

                // Main Active Usage Apps Card (> 0m)
                item(key = "active_apps_card") {
                    Spacer(modifier = Modifier.height(16.dp))
                    if (activeUsageRows.isEmpty()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            shape = RoundedCornerShape(20.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = if (uiState.hasUsagePermission) {
                                    "No usage recorded for this selection yet."
                                } else {
                                    "Grant Usage Access above to populate app usage stats."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    } else {
                        AppUsageCardGroup(
                            rows = activeUsageRows,
                            activeFilter = activeFilter,
                            isWeeklyMode = activeRangeTab == UsageRangeTab.WEEKLY,
                            onRowClick = { selectedAppPackageForEdit = it.packageName },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }

                // Collapsible "Show apps with 0m of usage v" / "Hide apps with 0m of usage ^"
                if (zeroUsageRows.isNotEmpty()) {
                    item(key = "zero_usage_toggle") {
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showZeroUsageApps = !showZeroUsageApps }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (showZeroUsageApps) {
                                    "Hide apps with 0m of usage"
                                } else {
                                    "Show apps with 0m of usage"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = if (showZeroUsageApps) {
                                    Icons.Rounded.KeyboardArrowUp
                                } else {
                                    Icons.Rounded.KeyboardArrowDown
                                },
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (showZeroUsageApps) {
                        item(key = "zero_usage_apps_card") {
                            Spacer(modifier = Modifier.height(8.dp))
                            AppUsageCardGroup(
                                rows = zeroUsageRows,
                                activeFilter = activeFilter,
                                isWeeklyMode = activeRangeTab == UsageRangeTab.WEEKLY,
                                onRowClick = { selectedAppPackageForEdit = it.packageName },
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val selectedAppForEdit = remember(selectedAppPackageForEdit, allCategorizedRows) {
        val pkg = selectedAppPackageForEdit ?: return@remember null
        allCategorizedRows.firstOrNull { it.packageName == pkg }
    }

    selectedAppForEdit?.let { app ->
        AppCategoryAndLimitSheet(
            row = app,
            limitPolicy = uiState.userPreferences.appLimitPolicies[app.packageName],
            usedTodayMs = todayUsageByPkg[app.packageName] ?: 0L,
            isStrictModeActiveNow = uiState.isStrictModeActiveNow,
            isWeeklyMode = activeRangeTab == UsageRangeTab.WEEKLY,
            onUpdateCategory = { bucket, alwaysAllow ->
                onUpdateAppCategory(app.packageName, bucket, alwaysAllow)
            },
            onSaveLimit = { budgetMinutes, mindfulPause ->
                onSaveAppLimit(app.packageName, budgetMinutes, mindfulPause)
            },
            onDismiss = { selectedAppPackageForEdit = null }
        )
    }

    if (showHelpSheet) {
        UsageStatsHelpSheet(
            hasUsagePermission = uiState.hasUsagePermission,
            onSyncNow = {
                onRefreshUsage()
                showHelpSheet = false
            },
            onRequestUsageAccess = {
                showHelpSheet = false
                onRequestUsageAccess()
            },
            onDismiss = { showHelpSheet = false }
        )
    }
}

@Composable
private fun WeeklyUsageBarChart(
    weekDays: List<LocalDate>,
    today: LocalDate,
    snapshotsByDay: Map<String, List<DailyUsageSnapshotEntity>>,
    appCategories: Map<String, AppCategoryEntity>,
    filter: UsageFilterCategory,
    isWeeklyMode: Boolean,
    selectedDate: LocalDate,
    onSelectDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    data class DayBarData(
        val date: LocalDate,
        val distMs: Long,
        val prodMs: Long,
        val otherMs: Long,
        val filteredMs: Long
    )

    val dayBars = remember(weekDays, snapshotsByDay, appCategories, filter) {
        weekDays.map { date ->
            val breakdown = UsageAnalyticsCalculator.computeDayBreakdown(
                snapshots = snapshotsByDay[date.toString()].orEmpty(),
                appCategories = appCategories
            )
            DayBarData(
                date = date,
                distMs = breakdown.distractingMs,
                prodMs = breakdown.productiveMs,
                otherMs = breakdown.othersMs,
                filteredMs = breakdown.forFilter(filter)
            )
        }
    }

    val colors = GemVaultTheme.colors
    val maxHours = remember(dayBars) {
        val maxMs = dayBars.maxOfOrNull { it.filteredMs } ?: 0L
        UsageAnalyticsCalculator.computeChartMaxHours(maxMs)
    }
    val maxScaleMs = maxHours * 3_600_000f
    val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp)
        ) {
            // Subtle horizontal gridlines (0h, half, maxHours)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val leftPad = 28.dp.toPx()
                val chartW = size.width - leftPad
                val chartH = size.height
                listOf(0f, 0.5f, 1f).forEach { frac ->
                    val y = chartH * (1f - frac)
                    drawLine(
                        color = colors.cardBorder,
                        start = Offset(leftPad, y),
                        end = Offset(leftPad + chartW, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }

            // Y-axis labels
            Column(
                modifier = Modifier
                    .width(26.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${maxHours}h",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textMuted,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "${maxHours / 2}h",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textMuted,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "0h",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textMuted,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // 7 day bars
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 32.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                dayBars.forEach { bar ->
                    val isDaySelected = !isWeeklyMode && bar.date == selectedDate
                    val showVividColor = isWeeklyMode || isDaySelected
                    val canTap = !bar.date.isAfter(today)

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(enabled = canTap) { onSelectDay(bar.date) },
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Canvas(
                            modifier = Modifier
                                .width(22.dp)
                                .fillMaxHeight()
                        ) {
                            val h = size.height
                            val w = size.width
                            val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())

                            if (bar.filteredMs > 0L) {
                                if (!showVividColor) {
                                    // Unselected day in Daily mode: muted dark charcoal bar (#262826)
                                    val barH = ((bar.filteredMs / maxScaleMs) * h)
                                        .coerceIn(4.dp.toPx(), h)
                                    drawRoundRect(
                                        color = colors.ringTrack,
                                        topLeft = Offset(0f, h - barH),
                                        size = Size(w, barH),
                                        cornerRadius = corner
                                    )
                                } else if (filter == UsageFilterCategory.ALL) {
                                    // Stacked bottom-to-top: Distracting (Orange), Productive (LeafGreen), Others (Gray)
                                    val segments = listOf(
                                        bar.distMs to ColorDistracting,
                                        bar.prodMs to ColorProductive,
                                        bar.otherMs to ColorOthers
                                    ).filter { it.first > 0L }
                                    val minSegH = 3.dp.toPx()
                                    val rawHeights = segments.map { (segMs, _) ->
                                        ((segMs / maxScaleMs) * h).coerceAtLeast(minSegH)
                                    }
                                    val totalRawH = rawHeights.sum()
                                    val scaledHeights = if (totalRawH > h && segments.isNotEmpty()) {
                                        val floorBudget = minSegH * segments.size
                                        if (floorBudget >= h) {
                                            val evenH = h / segments.size.toFloat()
                                            List(segments.size) { evenH }
                                        } else {
                                            val availableExcess = h - floorBudget
                                            val actualExcessSum = rawHeights.sumOf { (it - minSegH).toDouble() }.toFloat()
                                            if (actualExcessSum > 0f) {
                                                rawHeights.map { rh ->
                                                    minSegH + ((rh - minSegH) / actualExcessSum) * availableExcess
                                                }
                                            } else {
                                                val evenH = h / segments.size.toFloat()
                                                List(segments.size) { evenH }
                                            }
                                        }
                                    } else {
                                        rawHeights
                                    }
                                    var cursorY = h
                                    segments.forEachIndexed { segIdx, (_, segColor) ->
                                        val segH = scaledHeights[segIdx]
                                        val topY = (cursorY - segH).coerceAtLeast(0f)
                                        if (segIdx == segments.lastIndex) {
                                            drawRoundRect(
                                                color = segColor,
                                                topLeft = Offset(0f, topY),
                                                size = Size(w, cursorY - topY),
                                                cornerRadius = corner
                                            )
                                        } else {
                                            drawRect(
                                                color = segColor,
                                                topLeft = Offset(0f, topY),
                                                size = Size(w, cursorY - topY)
                                            )
                                        }
                                        cursorY = topY
                                    }
                                } else {
                                    val barColor = when (filter) {
                                        UsageFilterCategory.DISTRACTING -> ColorDistracting
                                        UsageFilterCategory.PRODUCTIVE -> ColorProductive
                                        UsageFilterCategory.OTHERS -> ColorOthers
                                        UsageFilterCategory.ALL -> ColorDistracting
                                    }
                                    val barH = ((bar.filteredMs / maxScaleMs) * h)
                                        .coerceIn(4.dp.toPx(), h)
                                    drawRoundRect(
                                        color = barColor,
                                        topLeft = Offset(0f, h - barH),
                                        size = Size(w, barH),
                                        cornerRadius = corner
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 32.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            dayLetters.forEachIndexed { idx, letter ->
                val date = weekDays[idx]
                val isSelected = !isWeeklyMode && date == selectedDate
                val canTap = !date.isAfter(today)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = canTap) { onSelectDay(date) }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = letter,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.textPrimary else colors.textMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryBreakdownLegendRow(
    totals: BucketTotalsMs,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CategoryLegendItem(
            dotColor = ColorDistracting,
            durationMs = totals.distractingMs,
            label = "Distracting",
            modifier = Modifier.weight(1f)
        )
        CategoryLegendItem(
            dotColor = ColorProductive,
            durationMs = totals.productiveMs,
            label = "Productive",
            modifier = Modifier.weight(1f)
        )
        CategoryLegendItem(
            dotColor = ColorOthers,
            durationMs = totals.othersMs,
            label = "Others",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CategoryLegendItem(
    dotColor: Color,
    durationMs: Long,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = formatCompactDurationMs(durationMs),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun AppUsageCardGroup(
    rows: List<AppUsageRowUi>,
    activeFilter: UsageFilterCategory,
    isWeeklyMode: Boolean,
    onRowClick: (AppUsageRowUi) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            rows.forEachIndexed { index, row ->
                AppUsageItemRow(
                    row = row,
                    activeFilter = activeFilter,
                    isWeeklyMode = isWeeklyMode,
                    onClick = { onRowClick(row) }
                )
                if (index < rows.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 1.dp,
                        color = colors.cardBorder
                    )
                }
            }
        }
    }
}

@Composable
private fun AppUsageItemRow(
    row: AppUsageRowUi,
    activeFilter: UsageFilterCategory,
    isWeeklyMode: Boolean,
    onClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val showDualSubLines = activeFilter == UsageFilterCategory.ALL && row.isDualStudyApp
    val durationText = if (isWeeklyMode) {
        "${formatCompactDurationMs(row.displayMs)}(avg)"
    } else {
        formatCompactDurationMs(row.displayMs)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIconBadge(
            packageName = row.packageName,
            fallbackLabel = row.appName,
            size = 42.dp
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        ) {
            Text(
                text = row.appName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))

            if (showDualSubLines) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ColorDistracting)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Distracting  ${formatCompactDurationMs(row.distractingDisplayMs)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = ColorDistracting,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(ColorProductive)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Productive   ${formatCompactDurationMs(row.productiveDisplayMs)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = ColorProductive,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                val (dotColor, bucketLabel) = when (row.bucket) {
                    AppBucket.DISTRACTING -> ColorDistracting to "Distracting"
                    AppBucket.PRODUCTIVE -> ColorProductive to "Productive"
                    AppBucket.OTHERS -> ColorOthers to "Others"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = bucketLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = dotColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (row.activeLimit != null && row.activeLimit.isEnabled) {
                        val budgetMin = (row.activeLimit.dailyBudgetMs / 60_000L).toInt()
                        Text(
                            text = "· ${formatCompactMinutes(budgetMin)} Limit",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.primaryAccentBright,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = durationText,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppCategoryAndLimitSheet(
    row: AppUsageRowUi,
    limitPolicy: AppLimitPolicy?,
    usedTodayMs: Long,
    isStrictModeActiveNow: Boolean,
    isWeeklyMode: Boolean,
    onUpdateCategory: (AppBucket, Boolean) -> Unit,
    onSaveLimit: (Int, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedBucket by remember(row.packageName, row.bucket) { mutableStateOf(row.bucket) }
    var alwaysAllowed by remember(row.packageName, row.isAlwaysAllowed) { mutableStateOf(row.isAlwaysAllowed) }
    val initialBudget = row.activeLimit?.let { (it.dailyBudgetMs / 60_000L).toInt() } ?: 40
    var budgetMinutes by remember(row.packageName, row.activeLimit?.dailyBudgetMs) { mutableIntStateOf(initialBudget.coerceIn(5, 720)) }
    var mindfulPause by remember(row.packageName, row.activeLimit?.mindfulPauseEnabled) { mutableStateOf(row.activeLimit?.mindfulPauseEnabled ?: true) }
    val isStrictLocked = remember(row.activeLimit, limitPolicy, usedTodayMs) {
        val limit = row.activeLimit ?: return@remember false
        DailyLimitResetHelper.isLimitModificationLockedToday(
            limit = limit,
            policy = limitPolicy,
            usedTodayMs = usedTodayMs
        )
    }
    val isProtectedEssential = AppCategoryClassifier.isAlwaysAllowed(row.packageName, null)
    val isAlwaysAllowedLocked = isProtectedEssential || isStrictLocked || isStrictModeActiveNow

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIconBadge(packageName = row.packageName, fallbackLabel = row.appName)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.appName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isWeeklyMode) {
                            "${formatCompactDurationMs(row.displayMs)}(avg) daily"
                        } else {
                            "${formatCompactDurationMs(row.displayMs)} used"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Text(
                text = "CATEGORY",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    AppBucket.DISTRACTING to "Distracting",
                    AppBucket.PRODUCTIVE to "Productive",
                    AppBucket.OTHERS to "Others"
                ).forEach { (bucket, label) ->
                    val selected = selectedBucket == bucket
                    val accent = when (bucket) {
                        AppBucket.DISTRACTING -> ColorDistracting
                        AppBucket.PRODUCTIVE -> ColorProductive
                        AppBucket.OTHERS -> ColorOthers
                    }
                    Surface(
                        onClick = {
                            selectedBucket = bucket
                            onUpdateCategory(bucket, alwaysAllowed)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(1.dp, if (selected) accent else colors.cardBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) accent else colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = "Always Allowed",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = if (isProtectedEssential) {
                            "Safeguarded system/banking app — never blocked"
                        } else {
                            "Never blocked by focus timers or daily limits"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
                GemVaultSwitch(
                    checked = alwaysAllowed,
                    enabled = !isAlwaysAllowedLocked,
                    onCheckedChange = {
                        if (!isAlwaysAllowedLocked) {
                            alwaysAllowed = it
                            onUpdateCategory(selectedBucket, it)
                        }
                    }
                )
            }

            if (!alwaysAllowed && !isProtectedEssential) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Daily Limit",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                if (isStrictLocked) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Strict locked",
                                        tint = colors.strictCrimson,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Text(
                                text = formatCompactMinutes(budgetMinutes),
                                style = GemVaultNumericStyles.BadgeCount,
                                color = ColorProductive,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Slider(
                            value = budgetMinutes.toFloat(),
                            onValueChange = { budgetMinutes = ((it.toInt() / 5) * 5).coerceIn(5, 720) },
                            valueRange = 5f..720f,
                            enabled = !isStrictLocked,
                            colors = SliderDefaults.colors(
                                thumbColor = GemVaultPalette.LeafGreen,
                                activeTrackColor = GemVaultPalette.LeafGreen
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Show reminders before limit",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            )
                            GemVaultSwitch(
                                checked = mindfulPause,
                                onCheckedChange = { mindfulPause = it }
                            )
                        }
                    }
                }

                GemVaultPrimaryPillButton(
                    text = if (row.activeLimit != null) "Update Daily Limit" else "Set Daily Limit",
                    enabled = !isStrictLocked,
                    onClick = {
                        onSaveLimit(budgetMinutes.coerceIn(5, 720), mindfulPause)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageStatsHelpSheet(
    hasUsagePermission: Boolean,
    onSyncNow: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "About Usage Stats",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Midnight-exact on-device tracking",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "GemVault stitches Android UsageEvents strictly from 12:00 AM to 11:59 PM local time and archives daily totals on your device. Tap any app to re-categorize it or set a daily limit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            if (!hasUsagePermission) {
                Button(
                    onClick = onRequestUsageAccess,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(100.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GemVaultPalette.LeafGreen,
                        contentColor = GemVaultPalette.ObsidianCanvas
                    )
                ) {
                    Text("Grant Usage Access", fontWeight = FontWeight.Bold)
                }
            } else {
                OutlinedButton(
                    onClick = onSyncNow,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(100.dp),
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Text("Sync Usage Now", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
