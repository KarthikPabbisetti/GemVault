package com.example.gemvault.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.GemVaultViewModel
import com.example.gemvault.ui.blocks.BlocksScreen
import com.example.gemvault.ui.focus.ActiveFocusScreen
import com.example.gemvault.ui.home.FocusHomeScreen
import com.example.gemvault.ui.insights.InsightsScreen
import com.example.gemvault.ui.onboarding.OnboardingScreen
import com.example.gemvault.ui.schedule.ScheduleScreen
import com.example.gemvault.ui.settings.ServiceHealthScreen
import com.example.gemvault.ui.theme.GemVaultTheme

private const val ROUTE_SERVICE_HEALTH = "service_health"
private const val ROUTE_USAGE_STATS = "usage_stats"

enum class GemVaultTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    Focus("focus", "Focus", Icons.Rounded.TrackChanges),
    Schedule("schedule", "Schedule", Icons.Rounded.CalendarMonth),
    Insights("insights", "Insights", Icons.Rounded.Insights),
    Blocks("blocks", "Blocks", Icons.Rounded.Shield)
}

@Composable
fun GemVaultRootShell(
    uiState: GemVaultAppUiState,
    viewModel: GemVaultViewModel,
    requestedOpenTabRoute: String? = null,
    onOpenTabHandled: () -> Unit = {},
    startFocusLauncherTrigger: Int = 0,
    onFocusLauncherHandled: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestDndPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onEnableUninstallProtectionWithAdmin: () -> Unit = onRequestDeviceAdmin,
    onRequestOverlayPermission: () -> Unit,
    onRequestExactAlarmPermission: () -> Unit,
    onRequestBatteryOptimizationSettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onRequestStartFocusWithPermissions: (FocusSessionConfig) -> Unit,
    onLaunchAllowedApp: (String) -> Unit,
    onRequestStartDetoxTimer: (Platform, Long) -> Unit
) {
    val colors = GemVaultTheme.colors

    if (!uiState.isLoaded) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
        )
        return
    }

    if (!uiState.userPreferences.onboardingCompleted) {
        OnboardingScreen(
            prefs = uiState.userPreferences,
            onSetStep = viewModel::setOnboardingStep,
            onSaveExamAndYear = viewModel::saveExamAndTargetYear,
            onSaveGoalAndSchedule = viewModel::saveGoalAndFirstSchedule,
            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
            onRequestUsageAccess = onRequestUsageAccess,
            onRequestOverlayPermission = onRequestOverlayPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onCompleteOnboarding = viewModel::completeOnboarding
        )
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    var openProgressTrigger by remember { mutableIntStateOf(0) }
    var isScheduleEditorOpen by remember { mutableStateOf(false) }

    val navigateToTab: (GemVaultTab) -> Unit = { tab ->
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(requestedOpenTabRoute) {
        if (requestedOpenTabRoute == ROUTE_SERVICE_HEALTH) {
            navController.navigate(ROUTE_SERVICE_HEALTH) {
                launchSingleTop = true
            }
            onOpenTabHandled()
        } else {
            val target = GemVaultTab.entries.firstOrNull { it.route == requestedOpenTabRoute }
            if (target != null) {
                navigateToTab(target)
                onOpenTabHandled()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = colors.canvas,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AnimatedVisibility(
                    visible = !uiState.isFocusModeActive &&
                        !isScheduleEditorOpen &&
                        currentDestination?.route != ROUTE_SERVICE_HEALTH &&
                        currentDestination?.route != ROUTE_USAGE_STATS,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()
                ) {
                    GemVaultBottomNavBar(
                        currentRoute = currentDestination?.route,
                        isDestinationSelected = { tab ->
                            currentDestination?.hierarchy?.any { it.route == tab.route } == true
                        },
                        onSelectTab = navigateToTab
                    )
                }
            }
        ) { innerPadding ->
            GemVaultNavHost(
                navController = navController,
                uiState = uiState,
                viewModel = viewModel,
                onNavigateToTab = navigateToTab,
                onOpenServiceHealth = {
                    navController.navigate(ROUTE_SERVICE_HEALTH) { launchSingleTop = true }
                },
                onOpenUsageStats = {
                    navController.navigate(ROUTE_USAGE_STATS) { launchSingleTop = true }
                },
                onOpenProgressCalendar = {
                    openProgressTrigger++
                    navigateToTab(GemVaultTab.Insights)
                },
                openProgressTrigger = openProgressTrigger,
                startFocusLauncherTrigger = startFocusLauncherTrigger,
                onFocusLauncherHandled = onFocusLauncherHandled,
                onEditorOpenChanged = { isScheduleEditorOpen = it },
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onRequestUsageAccess = onRequestUsageAccess,
                onRequestDndPermission = onRequestDndPermission,
                onRequestDeviceAdmin = onRequestDeviceAdmin,
                onEnableUninstallProtectionWithAdmin = onEnableUninstallProtectionWithAdmin,
                onRequestOverlayPermission = onRequestOverlayPermission,
                onRequestExactAlarmPermission = onRequestExactAlarmPermission,
                onRequestBatteryOptimizationSettings = onRequestBatteryOptimizationSettings,
                onOpenAppInfoSettings = onOpenAppInfoSettings,
                onRequestStartFocusWithPermissions = onRequestStartFocusWithPermissions,
                onRequestStartDetoxTimer = onRequestStartDetoxTimer,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        )
                    )
            )
        }

        // Full-screen Active Focus Mode overlay; bottom bar is hidden while active
        val activeRuntime = uiState.activeFocusRuntime
        AnimatedVisibility(
            visible = activeRuntime != null && currentDestination?.route != ROUTE_SERVICE_HEALTH,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            if (activeRuntime != null) {
                ActiveFocusScreen(
                    runtimeState = activeRuntime,
                    tags = uiState.tags,
                    installedApps = uiState.installedApps,
                    selectedFocusThemeId = uiState.userPreferences.selectedFocusWallpaperId,
                    selectedAudioId = uiState.userPreferences.selectedAudioId,
                    audioVolume = uiState.userPreferences.ambientAudioVolume,
                    hasDndPermission = uiState.hasDndPermission,
                    hasDeviceAdmin = uiState.detoxState.isDeviceAdminActive,
                    hasAccessibility = uiState.detoxState.isAccessibilityEnabled,
                    blockSplitScreen = uiState.userPreferences.strictBlockSplitScreen,
                    blockFloatingWindow = uiState.userPreferences.strictBlockFloatingWindow,
                    studyHomeAllowedPackages = uiState.userPreferences.studyHomeAllowedPackages,
                    onSelectTag = viewModel::selectFocusTag,
                    onCreateTag = viewModel::createAndSelectFocusTag,
                    onSelectFocusTheme = viewModel::setFocusWallpaperTheme,
                    onSelectAudioTrack = viewModel::selectAmbientTrack,
                    onAudioVolumeChange = viewModel::setAmbientAudioVolume,
                    onTogglePause = viewModel::togglePauseFocusSession,
                    onTakeBreak = viewModel::takeBreakFocusSession,
                    onEndBreak = viewModel::endBreakFocusSession,
                    onStopEarlyOrComplete = viewModel::stopFocusSession,
                    onUpdateLiveUltraFocus = viewModel::updateActiveUltraFocus,
                    onUpdateLiveStudyHomePackages = viewModel::updateLiveStudyHomePackages,
                    onUnblockYoutubeComplete = {
                        if (!activeRuntime.config.ultraFocus.strictMode) {
                            viewModel.saveBlockedPackages(
                                activeRuntime.config.blockedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
                            )
                        }
                    },
                    onToggleBlockSplitScreen = viewModel::setStrictBlockSplitScreen,
                    onToggleBlockFloatingWindow = viewModel::setStrictBlockFloatingWindow,
                    onToggleYtStudyMode = viewModel::setYoutubeStudyModeEnabled,
                    onToggleUninstallProtectionPref = { enabled ->
                        if (enabled && !uiState.detoxState.isDeviceAdminActive) {
                            onEnableUninstallProtectionWithAdmin()
                        } else {
                            viewModel.setStrictBlockUninstall(enabled)
                        }
                    },
                    onRequestDndPermission = onRequestDndPermission,
                    onRequestDeviceAdmin = onRequestDeviceAdmin,
                    onRequestAccessibility = onOpenAccessibilitySettings,
                    onOpenServiceHealth = {
                        navController.navigate(ROUTE_SERVICE_HEALTH) { launchSingleTop = true }
                    },
                    onLaunchAllowedApp = onLaunchAllowedApp
                )
            }
        }
    }
}

@Composable
private fun GemVaultNavHost(
    navController: NavHostController,
    uiState: GemVaultAppUiState,
    viewModel: GemVaultViewModel,
    onNavigateToTab: (GemVaultTab) -> Unit,
    onOpenServiceHealth: () -> Unit,
    onOpenUsageStats: () -> Unit,
    onOpenProgressCalendar: () -> Unit,
    openProgressTrigger: Int,
    startFocusLauncherTrigger: Int,
    onFocusLauncherHandled: () -> Unit = {},
    onEditorOpenChanged: (Boolean) -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestDndPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onEnableUninstallProtectionWithAdmin: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestExactAlarmPermission: () -> Unit,
    onRequestBatteryOptimizationSettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onRequestStartFocusWithPermissions: (FocusSessionConfig) -> Unit,
    onRequestStartDetoxTimer: (Platform, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val toggleUninstallProtectionWithAdmin: (Boolean) -> Unit = { enabled ->
        if (enabled && !uiState.detoxState.isDeviceAdminActive) {
            onEnableUninstallProtectionWithAdmin()
        } else {
            viewModel.setStrictBlockUninstall(enabled)
        }
    }

    NavHost(
        navController = navController,
        startDestination = GemVaultTab.Focus.route,
        modifier = modifier
    ) {
        composable(GemVaultTab.Focus.route) {
            FocusHomeScreen(
                uiState = uiState,
                onNavigateToInsights = { onNavigateToTab(GemVaultTab.Insights) },
                onOpenScreenTimeStats = onOpenUsageStats,
                onNavigateToSchedule = { onNavigateToTab(GemVaultTab.Schedule) },
                onNavigateToBlocks = { onNavigateToTab(GemVaultTab.Blocks) },
                onUpdateDailyGoal = viewModel::updateDailyGoalMinutes,
                onSaveExamAndYear = viewModel::saveExamAndTargetYear,
                onSelectThemeAccent = viewModel::setThemeAccent,
                onSelectAppearanceMode = viewModel::setAppearanceMode,
                onSelectAudio = viewModel::setSelectedAudio,
                onReopenOnboarding = viewModel::reopenOnboarding,
                onRequestDndPermission = onRequestDndPermission,
                onRequestDeviceAdmin = onRequestDeviceAdmin,
                onRequestAccessibility = onOpenAccessibilitySettings,
                onRequestOverlayPermission = onRequestOverlayPermission,
                onOpenServiceHealth = onOpenServiceHealth,
                onBlockedPackagesChanged = viewModel::saveBlockedPackages,
                onStudyHomeAllowedPackagesChanged = viewModel::setStudyHomeAllowedPackages,
                onFocusLauncherStateChanged = viewModel::updateFocusLauncherState,
                onStartFocusSession = onRequestStartFocusWithPermissions,
                onToggleYtShorts = { enabled ->
                    viewModel.toggleShortFormRule(ShortFormPlatform.YT_SHORTS, enabled)
                },
                onToggleYtHomeFeed = viewModel::setYoutubeBlockHomeFeed,
                onToggleYtStudyMode = viewModel::setYoutubeStudyModeEnabled,
                onToggleAdultFilter = viewModel::setAdultContentFilterEnabled,
                onToggleBrowserStudyMode = viewModel::setBrowserStudyModeEnabled,
                onToggleUninstallProtection = toggleUninstallProtectionWithAdmin,
                onToggleSplitScreen = viewModel::setStrictBlockSplitScreen,
                onToggleFloatingWindow = viewModel::setStrictBlockFloatingWindow,
                onAddSuggestedSchedule = { title, emoji, type, startMin, endMin, daysMask ->
                    viewModel.addSchedule(
                        title = title,
                        emoji = emoji,
                        type = type,
                        startMinuteOfDay = startMin,
                        endMinuteOfDay = endMin,
                        daysBitmask = daysMask,
                        isStrict = false,
                        ringStartAlarm = true
                    )
                },
                openFocusLauncherTrigger = startFocusLauncherTrigger,
                onFocusLauncherHandled = onFocusLauncherHandled
            )
        }

        composable(GemVaultTab.Schedule.route) {
            ScheduleScreen(
                uiState = uiState,
                onEditorOpenChanged = onEditorOpenChanged,
                onOpenProgressCalendar = onOpenProgressCalendar,
                onRequestExactAlarmPermission = onRequestExactAlarmPermission,
                onRequestDndPermission = onRequestDndPermission,
                onRequestDeviceAdmin = onRequestDeviceAdmin,
                onRequestAccessibility = onOpenAccessibilitySettings,
                onOpenServiceHealth = onOpenServiceHealth,
                onToggleSchedule = viewModel::toggleScheduleEnabled,
                onSnoozeSchedule15m = viewModel::snoozeSchedule15m,
                onSaveSchedule = { id, title, emoji, type, startMin, endMin, daysMask, isStrict, ringAlarm, blockedPkgs, tone, breakMins, breakCnt, blockNotifs, blockHome, oneTimeDateKey ->
                    viewModel.saveSchedule(
                        scheduleId = id,
                        title = title,
                        emoji = emoji,
                        type = type,
                        startMinuteOfDay = startMin,
                        endMinuteOfDay = endMin,
                        daysBitmask = daysMask,
                        isStrict = isStrict,
                        ringStartAlarm = ringAlarm,
                        blockedPackages = blockedPkgs,
                        alarmToneLabel = tone,
                        breakMinutes = breakMins,
                        breakCount = breakCnt,
                        blockNotifications = blockNotifs,
                        blockHomeScreen = blockHome,
                        oneTimeDateKey = oneTimeDateKey
                    )
                },
                onDeleteSchedule = viewModel::deleteSchedule,
                onToggleYtShorts = { enabled ->
                    viewModel.toggleShortFormRule(ShortFormPlatform.YT_SHORTS, enabled)
                },
                onToggleYtHomeFeed = viewModel::setYoutubeBlockHomeFeed,
                onToggleYtStudyMode = viewModel::setYoutubeStudyModeEnabled,
                onToggleAdultFilter = viewModel::setAdultContentFilterEnabled,
                onToggleBrowserStudyMode = viewModel::setBrowserStudyModeEnabled,
                onToggleUninstallProtection = toggleUninstallProtectionWithAdmin,
                onToggleSplitScreen = viewModel::setStrictBlockSplitScreen,
                onToggleFloatingWindow = viewModel::setStrictBlockFloatingWindow,
                onStudyHomeAllowedPackagesChanged = viewModel::setStudyHomeAllowedPackages
            )
        }

        composable(GemVaultTab.Insights.route) {
            InsightsScreen(
                uiState = uiState,
                onRequestUsageAccess = onRequestUsageAccess,
                onRefreshUsage = viewModel::syncUsageStatsNow,
                onUpdateAppCategory = viewModel::updateAppCategory,
                onSaveAppLimit = viewModel::upsertAppLimit,
                openProgressTrigger = openProgressTrigger,
                showBackArrow = false
            )
        }

        composable(ROUTE_USAGE_STATS) {
            InsightsScreen(
                uiState = uiState,
                onRequestUsageAccess = onRequestUsageAccess,
                onRefreshUsage = viewModel::syncUsageStatsNow,
                onUpdateAppCategory = viewModel::updateAppCategory,
                onSaveAppLimit = viewModel::upsertAppLimit,
                showBackArrow = true,
                onBack = { navController.popBackStack() }
            )
        }

        composable(GemVaultTab.Blocks.route) {
            BlocksScreen(
                uiState = uiState,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onSetDetoxStrictMode = viewModel::setDetoxStrictMode,
                onStartDetoxTimer = onRequestStartDetoxTimer,
                onCancelDetoxTimer = viewModel::cancelDetoxTimer,
                onToggleShortFormRule = viewModel::toggleShortFormRule,
                onSetShortFormBlockMode = viewModel::setShortFormBlockMode,
                onSaveAppLimitConfig = viewModel::saveAppLimitConfig,
                onDeleteAppLimit = viewModel::deleteAppLimit,
                onToggleYoutubeStudyMode = viewModel::setYoutubeStudyModeEnabled,
                onToggleYoutubeBlockHomeFeed = viewModel::setYoutubeBlockHomeFeed,
                onAddWhitelistedChannel = viewModel::addWhitelistedYouTubeChannel,
                onRemoveWhitelistedChannel = viewModel::removeWhitelistedYouTubeChannel,
                onToggleBlockWebsites = viewModel::setBlockWebsitesEnabled,
                onToggleBrowserStudyMode = viewModel::setBrowserStudyModeEnabled,
                onToggleAdultFilter = viewModel::setAdultContentFilterEnabled,
                onAddWebsiteRule = viewModel::addWebsiteRule,
                onRemoveWebsiteRule = viewModel::removeWebsiteRule,
                onToggleStrictUninstall = toggleUninstallProtectionWithAdmin,
                onToggleStrictSplitScreen = viewModel::setStrictBlockSplitScreen,
                onToggleStrictFloatingWindow = viewModel::setStrictBlockFloatingWindow,
                onToggleGuidedOverlay = viewModel::setGuidedOverlayEnabled,
                onTurnOffServiceForBanking = viewModel::turnOffAccessibilityServiceForBanking,
                onOpenServiceHealth = onOpenServiceHealth
            )
        }

        composable(ROUTE_SERVICE_HEALTH) {
            val healthContext = LocalContext.current
            ServiceHealthScreen(
                uiState = uiState,
                onBack = { navController.popBackStack() },
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onRequestUsageAccess = onRequestUsageAccess,
                onRequestOverlayPermission = onRequestOverlayPermission,
                onRequestExactAlarmPermission = onRequestExactAlarmPermission,
                onRequestDndPermission = onRequestDndPermission,
                onRequestBatteryOptimizationSettings = onRequestBatteryOptimizationSettings,
                onOpenAppInfoSettings = onOpenAppInfoSettings,
                onRequestDeviceAdmin = onRequestDeviceAdmin,
                onReleaseDeviceAdmin = { viewModel.releaseDeviceAdmin() },
                onRefreshHealth = viewModel::refreshServiceHealth,
                onToggleOemStepConfirmed = viewModel::setOemHealthStepConfirmed,
                onLaunchOemTarget = { step ->
                    viewModel.launchOemHealthTarget(healthContext, step.target, step)
                },
                onRetryPersistenceRepair = viewModel::retryPersistenceRepair,
                onClearCorruptFocusRecovery = viewModel::clearCorruptFocusRecovery
            )
        }
    }
}

@Composable
private fun GemVaultBottomNavBar(
    currentRoute: String?,
    isDestinationSelected: (GemVaultTab) -> Boolean,
    onSelectTab: (GemVaultTab) -> Unit
) {
    val colors = GemVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bottomNavSurface)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GemVaultTab.entries.forEach { tab ->
                val selected = isDestinationSelected(tab) || currentRoute == tab.route
                val interactionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(
                                if (selected) colors.segmentedSelectedFill else Color.Transparent
                            )
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (selected) colors.segmentedSelectedText else colors.textMuted,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.segmentedSelectedText else colors.textMuted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
