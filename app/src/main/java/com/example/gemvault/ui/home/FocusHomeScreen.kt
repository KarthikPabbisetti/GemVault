package com.example.gemvault.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gemvault.data.local.ThemeAppearanceMode
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.StartFocusLauncherState
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.ScreenTimeSummary
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.focus.StartFocusSheet
import com.example.gemvault.ui.theme.GemVaultAccentPreset
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultModalBottomSheet
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultSegmentedPillRow
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.obsidianForestGlow

private data class HomeSuggestedSchedule(
    val title: String,
    val emoji: String,
    val timeRangeLabel: String,
    val daysLabel: String,
    val type: ScheduleType,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val daysBitmask: Int
)

private val HOME_SUGGESTED_SCHEDULES = listOf(
    HomeSuggestedSchedule(
        title = "Morning Study",
        emoji = "📚",
        timeRangeLabel = "6:00 am - 8:00 am",
        daysLabel = "Mon - Fri",
        type = ScheduleType.RECURRING,
        startMinuteOfDay = 6 * 60,
        endMinuteOfDay = 8 * 60,
        daysBitmask = ScheduleDayBits.WEEKDAYS
    ),
    HomeSuggestedSchedule(
        title = "Afternoon Study",
        emoji = "📖",
        timeRangeLabel = "2:00 pm - 4:00 pm",
        daysLabel = "Mon - Fri",
        type = ScheduleType.RECURRING,
        startMinuteOfDay = 14 * 60,
        endMinuteOfDay = 16 * 60,
        daysBitmask = ScheduleDayBits.WEEKDAYS
    ),
    HomeSuggestedSchedule(
        title = "Evening Study",
        emoji = "🧠",
        timeRangeLabel = "6:00 pm - 8:30 pm",
        daysLabel = "Daily",
        type = ScheduleType.RECURRING,
        startMinuteOfDay = 18 * 60,
        endMinuteOfDay = 20 * 60 + 30,
        daysBitmask = ScheduleDayBits.ALL_DAYS
    ),
    HomeSuggestedSchedule(
        title = "Night Study",
        emoji = "🌙",
        timeRangeLabel = "10:00 pm - 12:00 am",
        daysLabel = "Daily",
        type = ScheduleType.NIGHT_MODE,
        startMinuteOfDay = 22 * 60,
        endMinuteOfDay = 0,
        daysBitmask = ScheduleDayBits.ALL_DAYS
    )
)

@Composable
fun FocusHomeScreen(
    uiState: GemVaultAppUiState,
    onNavigateToInsights: () -> Unit,
    onOpenScreenTimeStats: () -> Unit = onNavigateToInsights,
    onNavigateToSchedule: () -> Unit,
    onNavigateToBlocks: () -> Unit,
    onUpdateDailyGoal: (Int) -> Unit,
    onSaveExamAndYear: (String, Int) -> Unit,
    onSelectThemeAccent: (String) -> Unit,
    onSelectAppearanceMode: (ThemeAppearanceMode) -> Unit,
    onSelectAudio: (String) -> Unit,
    onReopenOnboarding: () -> Unit,
    onRequestDndPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenServiceHealth: () -> Unit,
    onBlockedPackagesChanged: (Set<String>) -> Unit,
    onStudyHomeAllowedPackagesChanged: (Set<String>) -> Unit = {},
    onFocusLauncherStateChanged: (StartFocusLauncherState) -> Unit = {},
    onStartFocusSession: (FocusSessionConfig) -> Unit,
    onToggleYtShorts: (Boolean) -> Unit = {},
    onToggleYtHomeFeed: (Boolean) -> Unit = {},
    onToggleYtStudyMode: (Boolean) -> Unit = {},
    onToggleAdultFilter: (Boolean) -> Unit = {},
    onToggleBrowserStudyMode: (Boolean) -> Unit = {},
    onToggleUninstallProtection: (Boolean) -> Unit = {},
    onToggleSplitScreen: (Boolean) -> Unit = {},
    onToggleFloatingWindow: (Boolean) -> Unit = {},
    onAddSuggestedSchedule: (
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int
    ) -> Unit = { _, _, _, _, _, _ -> },
    openFocusLauncherTrigger: Int = 0,
    onFocusLauncherHandled: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    var showGoalEditor by rememberSaveable { mutableStateOf(false) }
    var showProfileSheet by rememberSaveable { mutableStateOf(false) }
    var showFocusLauncher by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(openFocusLauncherTrigger) {
        if (openFocusLauncherTrigger > 0) {
            showFocusLauncher = true
            onFocusLauncherHandled()
        }
    }

    val focusedMinutesToday = (uiState.totalFocusedTodayMs / 60_000L).toInt()
    val goalMinutes = uiState.userPreferences.dailyFocusGoalMinutes

    Box(
        modifier = modifier
            .fillMaxSize()
            .obsidianForestGlow()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar: User/Goal badge left | Streak/Status pill right
            FocusTopBar(
                examLabel = "${uiState.userPreferences.selectedExam} • ${uiState.userPreferences.targetYear}",
                streakCount = uiState.currentStreakCount,
                isShieldActive = uiState.detoxState.anyTimerActive ||
                    uiState.detoxState.isAccessibilityEnabled,
                onOpenProfile = { showProfileSheet = true },
                onClickStreak = onNavigateToInsights,
                onClickShield = onNavigateToBlocks,
                modifier = Modifier.padding(horizontal = 20.dp)
            )

            // Scrollable Dashboard Content
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(10.dp))

                // Center Hero Progress Ring
                FocusGoalHeroRing(
                    focusedMinutes = focusedMinutesToday,
                    goalMinutes = goalMinutes,
                    progress = uiState.dailyGoalProgress,
                    onClick = { showGoalEditor = true }
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Screen Time Summary Card (taps through to Usage Stats)
                ScreenTimeSummaryCard(
                    summary = uiState.screenTimeSummary,
                    onClick = onOpenScreenTimeStats,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Paged Suggested Schedule Section
                SuggestedSchedulePagerSection(
                    existingSchedules = uiState.schedules,
                    onAddSuggested = onAddSuggestedSchedule,
                    onOpenScheduleTab = onNavigateToSchedule
                )

                Spacer(modifier = Modifier.height(16.dp))
            }

            // Pinned High-Contrast Primary Capsule CTA
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 14.dp)
            ) {
                StartFocusCapsuleButton(
                    onClick = { showFocusLauncher = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showGoalEditor) {
        GoalEditorBottomSheet(
            currentGoalMinutes = goalMinutes,
            onDismiss = { showGoalEditor = false },
            onSave = { newGoal ->
                onUpdateDailyGoal(newGoal)
                showGoalEditor = false
            }
        )
    }

    if (showProfileSheet) {
        ProfileAndThemeSheet(
            uiState = uiState,
            onDismiss = { showProfileSheet = false },
            onSaveExamAndYear = onSaveExamAndYear,
            onSelectThemeAccent = onSelectThemeAccent,
            onSelectAppearanceMode = onSelectAppearanceMode,
            onSelectAudio = onSelectAudio,
            onRequestOverlayPermission = onRequestOverlayPermission,
            onOpenServiceHealth = {
                showProfileSheet = false
                onOpenServiceHealth()
            },
            onReopenOnboarding = {
                showProfileSheet = false
                onReopenOnboarding()
            }
        )
    }

    if (showFocusLauncher) {
        val ytShortsEnabled = uiState.shortFormRules
            .firstOrNull { it.platformKey == ShortFormPlatform.YT_SHORTS }?.isEnabled ?: true
        StartFocusSheet(
            initialBlockedPackages = uiState.userPreferences.focusBlockedPackages,
            studyHomeAllowedPackages = uiState.userPreferences.studyHomeAllowedPackages,
            onStudyHomeAllowedPackagesChanged = onStudyHomeAllowedPackagesChanged,
            installedApps = uiState.installedApps,
            appCategories = uiState.appCategories,
            launcherState = uiState.focusLauncherState,
            onLauncherStateChange = onFocusLauncherStateChanged,
            ytShortsEnabled = ytShortsEnabled,
            ytHomeFeedEnabled = uiState.userPreferences.youtubeBlockHomeFeed,
            ytStudyModeEnabled = uiState.userPreferences.youtubeStudyModeEnabled,
            adultFilterEnabled = uiState.userPreferences.adultContentFilterEnabled,
            browserStudyModeEnabled = uiState.userPreferences.browserStudyModeEnabled,
            uninstallProtectionEnabled = uiState.userPreferences.strictBlockUninstall,
            blockSplitScreen = uiState.userPreferences.strictBlockSplitScreen,
            blockFloatingWindow = uiState.userPreferences.strictBlockFloatingWindow,
            hasDndPermission = uiState.hasDndPermission,
            hasDeviceAdmin = uiState.detoxState.isDeviceAdminActive,
            hasAccessibility = uiState.detoxState.isAccessibilityEnabled,
            onRequestDndPermission = onRequestDndPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestAccessibility = onRequestAccessibility,
            onOpenServiceHealth = onOpenServiceHealth,
            onBlockedPackagesChanged = onBlockedPackagesChanged,
            onToggleYtShorts = onToggleYtShorts,
            onToggleYtHomeFeed = onToggleYtHomeFeed,
            onToggleYtStudyMode = onToggleYtStudyMode,
            onToggleAdultFilter = onToggleAdultFilter,
            onToggleBrowserStudyMode = onToggleBrowserStudyMode,
            onToggleUninstallProtectionPref = onToggleUninstallProtection,
            onBlockSplitScreenChange = onToggleSplitScreen,
            onBlockFloatingWindowChange = onToggleFloatingWindow,
            onStartFocus = { config ->
                showFocusLauncher = false
                onStartFocusSession(config)
            },
            onDismiss = { showFocusLauncher = false }
        )
    }
}

@Composable
private fun FocusTopBar(
    examLabel: String,
    streakCount: Int,
    isShieldActive: Boolean,
    onOpenProfile: () -> Unit,
    onClickStreak: () -> Unit,
    onClickShield: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left: User / Goal badge
        Surface(
            onClick = onOpenProfile,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 10.dp),
            shape = RoundedCornerShape(100.dp),
            color = colors.cardSurface,
            border = BorderStroke(1.dp, colors.cardBorder)
        ) {
            Row(
                modifier = Modifier.padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.actionCircleFill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = "Profile and goal settings",
                        tint = colors.actionCircleIcon,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = examLabel,
                    style = GemVaultNumericStyles.BadgeCount,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Right: Streak & Status pills
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onClickStreak,
                shape = RoundedCornerShape(100.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = "Streak",
                        tint = GemVaultPalette.DistractingOrange,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = streakCount.toString(),
                        style = GemVaultNumericStyles.BadgeCount,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                onClick = onClickShield,
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = if (isShieldActive) {
                    colors.segmentedSelectedFill
                } else {
                    colors.warningAmber.copy(alpha = 0.14f)
                },
                border = BorderStroke(
                    1.dp,
                    if (isShieldActive) colors.primaryAccent else colors.warningAmber.copy(alpha = 0.45f)
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isShieldActive) {
                            Icons.Rounded.Shield
                        } else {
                            Icons.Rounded.HourglassTop
                        },
                        contentDescription = "GemVault protection status",
                        tint = if (isShieldActive) colors.segmentedSelectedText else colors.warningAmber,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FocusGoalHeroRing(
    focusedMinutes: Int,
    goalMinutes: Int,
    progress: Float,
    onClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 650),
        label = "goal_ring_progress"
    )

    Box(
        modifier = Modifier
            .size(236.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 22.dp.toPx()
            val inset = strokePx / 2f + 4.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)

            // Muted dark circular track
            drawArc(
                color = colors.ringTrack,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Emerald progress arc
            if (animatedProgress > 0.002f) {
                val sweep = (animatedProgress * 360f).coerceAtLeast(4f)
                drawArc(
                    brush = Brush.sweepGradient(
                        0.0f to colors.primaryAccent,
                        0.5f to colors.primaryAccentBright,
                        1.0f to colors.primaryAccent
                    ),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        // Green circular arrow indicator badge centered on the 12 o'clock track
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 2.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(colors.primaryAccentBright),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Focus progress direction",
                tint = colors.canvas,
                modifier = Modifier.size(16.dp)
            )
        }

        Column(
            modifier = Modifier.padding(horizontal = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatCompactMinutes(focusedMinutes),
                style = GemVaultNumericStyles.HeroTimer,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Focus goal ${formatCompactMinutes(goalMinutes)}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ScreenTimeSummaryCard(
    summary: ScreenTimeSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = formatCompactDurationMs(summary.totalMs),
                    style = GemVaultNumericStyles.CardStat,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Screen Time",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open Insights",
                tint = colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Horizontal multi-segment bar
        val total = summary.totalMs.coerceAtLeast(1L)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (summary.totalMs > 0L) {
                if (summary.productiveMs > 0L) {
                    Box(
                        modifier = Modifier
                            .weight(summary.productiveMs.toFloat() / total.toFloat())
                            .height(8.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(colors.productiveGreen)
                    )
                }
                if (summary.distractingMs > 0L) {
                    Box(
                        modifier = Modifier
                            .weight(summary.distractingMs.toFloat() / total.toFloat())
                            .height(8.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(colors.distractingOrange)
                    )
                }
                if (summary.othersMs > 0L) {
                    Box(
                        modifier = Modifier
                            .weight(summary.othersMs.toFloat() / total.toFloat())
                            .height(8.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(colors.neutralSlate)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(colors.ringTrack)
                )
            }
        }
    }
}

@Composable
private fun SuggestedSchedulePagerSection(
    existingSchedules: List<ScheduleEntity>,
    onAddSuggested: (
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int
    ) -> Unit,
    onOpenScheduleTab: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val pagerState = rememberPagerState(pageCount = { HOME_SUGGESTED_SCHEDULES.size })

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Suggested schedule",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            val preset = HOME_SUGGESTED_SCHEDULES[page]
            val isAlreadyAdded = existingSchedules.any {
                it.title.equals(preset.title, ignoreCase = true)
            }
            SuggestedSchedulePagerCard(
                preset = preset,
                isAlreadyAdded = isAlreadyAdded,
                onCardClick = onOpenScheduleTab,
                onQuickAdd = {
                    if (isAlreadyAdded) {
                        onOpenScheduleTab()
                    } else {
                        onAddSuggested(
                            preset.title,
                            preset.emoji,
                            preset.type,
                            preset.startMinuteOfDay,
                            preset.endMinuteOfDay,
                            preset.daysBitmask
                        )
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Page indicator dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(HOME_SUGGESTED_SCHEDULES.size) { idx ->
                val isSelected = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(width = if (isSelected) 12.dp else 6.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) colors.textSecondary else colors.textMuted.copy(alpha = 0.35f)
                        )
                )
            }
        }
    }
}

@Composable
private fun SuggestedSchedulePagerCard(
    preset: HomeSuggestedSchedule,
    isAlreadyAdded: Boolean,
    onCardClick: () -> Unit,
    onQuickAdd: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        onClick = onCardClick,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = preset.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${preset.timeRangeLabel}  |  ${preset.daysLabel}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                onClick = onQuickAdd,
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = if (isAlreadyAdded) colors.segmentedSelectedFill else colors.elevatedSheet,
                border = BorderStroke(
                    1.dp,
                    if (isAlreadyAdded) colors.primaryAccent else colors.cardBorder
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isAlreadyAdded) Icons.Rounded.Check else Icons.Rounded.Add,
                        contentDescription = if (isAlreadyAdded) {
                            "${preset.title} added"
                        } else {
                            "Add ${preset.title}"
                        },
                        tint = if (isAlreadyAdded) colors.segmentedSelectedText else colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StartFocusCapsuleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.height(58.dp),
        shape = RoundedCornerShape(100.dp),
        color = colors.primaryCtaFill,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 24.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Start focus timer",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryCtaText,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            )
            Box(
                modifier = Modifier
                    .width(64.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                colors.primaryAccentBright,
                                colors.primaryAccent
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalEditorBottomSheet(
    currentGoalMinutes: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    val colors = GemVaultTheme.colors
    var draftMinutes by rememberSaveable(currentGoalMinutes) { mutableIntStateOf(currentGoalMinutes) }
    val presets = listOf(240, 360, 480, 600, 720)

    GemVaultModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Daily Focus Goal",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Adjust how many hours you aim to lock in today.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(22.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { draftMinutes = (draftMinutes - 15).coerceAtLeast(30) },
                    shape = CircleShape,
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease 15m", tint = colors.textPrimary)
                    }
                }

                Text(
                    text = formatCompactMinutes(draftMinutes),
                    style = GemVaultNumericStyles.HeroTimer,
                    color = colors.primaryAccentBright,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Surface(
                    onClick = { draftMinutes = (draftMinutes + 15).coerceAtMost(960) },
                    shape = CircleShape,
                    color = colors.actionCircleFill,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase 15m", tint = colors.actionCircleIcon)
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    val selected = draftMinutes == preset
                    Surface(
                        onClick = { draftMinutes = preset },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(1.dp, if (selected) colors.primaryAccent else colors.cardBorder)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatCompactMinutes(preset),
                                style = GemVaultNumericStyles.BadgeCount,
                                color = if (selected) colors.segmentedSelectedText else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            GemVaultPrimaryPillButton(
                text = "Save daily goal",
                onClick = { onSave(draftMinutes) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ProfileAndThemeSheet(
    uiState: GemVaultAppUiState,
    onDismiss: () -> Unit,
    onSaveExamAndYear: (String, Int) -> Unit,
    onSelectThemeAccent: (String) -> Unit,
    onSelectAppearanceMode: (ThemeAppearanceMode) -> Unit,
    onSelectAudio: (String) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenServiceHealth: () -> Unit,
    onReopenOnboarding: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val prefs = uiState.userPreferences
    val appearanceModes = listOf(
        ThemeAppearanceMode.DARK to "Dark",
        ThemeAppearanceMode.LIGHT to "Light",
        ThemeAppearanceMode.SYSTEM to "System"
    )
    val selectedAppearanceIdx = appearanceModes.indexOfFirst { it.first == prefs.appearanceMode }.coerceAtLeast(0)

    GemVaultModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Focus Profile & Theme",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary
            )

            // Exam selector
            Text(
                text = "EXAM TRACK",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UserPreferencesRepository.EXAM_OPTIONS.forEach { exam ->
                    val selected = prefs.selectedExam == exam
                    Surface(
                        onClick = { onSaveExamAndYear(exam, prefs.targetYear) },
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(1.dp, if (selected) colors.primaryAccent else colors.cardBorder)
                    ) {
                        Text(
                            text = exam,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.segmentedSelectedText else colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Appearance mode
            Text(
                text = "APPEARANCE",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            GemVaultSegmentedPillRow(
                options = appearanceModes.map { it.second },
                selectedIndex = selectedAppearanceIdx,
                onSelected = { idx -> onSelectAppearanceMode(appearanceModes[idx].first) },
                modifier = Modifier.fillMaxWidth()
            )

            // Accent theme presets
            Text(
                text = "ACCENT THEME",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GemVaultAccentPreset.entries.forEach { preset ->
                    val selected = prefs.selectedThemeId == preset.id
                    Surface(
                        onClick = { onSelectThemeAccent(preset.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = colors.cardSurface,
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) preset.primaryDark else colors.cardBorder
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(preset.primaryDark)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = preset.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Audio preset
            Text(
                text = "FOCUS SOUNDSCAPE",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AmbientTrack.entries.forEach { track ->
                    val selected = prefs.selectedAudioId == track.id
                    Surface(
                        onClick = { onSelectAudio(track.id) },
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(1.dp, if (selected) colors.primaryAccent else colors.cardBorder)
                    ) {
                        Text(
                            text = track.displayName,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.segmentedSelectedText else colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Surface(
                onClick = onOpenServiceHealth,
                shape = RoundedCornerShape(16.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.primaryAccent.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Text(
                            text = "Service Health & Anti-Kill Guard",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.primaryAccentBright,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Inspect 7 live permissions, OEM battery steps & Device Admin status",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.primaryAccentBright
                    )
                }
            }

            if (!uiState.hasOverlayPermission) {
                Surface(
                    onClick = onRequestOverlayPermission,
                    shape = RoundedCornerShape(16.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, GemVaultPalette.WarningAmber.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "Enable Floating Mini-Timer Pill",
                            style = MaterialTheme.typography.titleSmall,
                            color = GemVaultPalette.WarningAmber
                        )
                        Text(
                            text = "Allow Display Over Other Apps to dock a compact collapsible countdown pill when leaving GemVault.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
            }

            TextButton(
                onClick = onReopenOnboarding,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(
                    text = "Revisit Exam Onboarding",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primaryAccentBright,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
