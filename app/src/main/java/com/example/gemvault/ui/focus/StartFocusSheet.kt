package com.example.gemvault.ui.focus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.StartFocusLauncherState
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.common.SelectAppsToBlockSheet
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class DurationPickerTarget {
    TIMER_DURATION,
    BREAK_DURATION,
    POMODORO_FOCUS,
    POMODORO_SHORT_BREAK,
    POMODORO_LONG_BREAK
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartFocusSheet(
    initialBlockedPackages: Set<String>,
    studyHomeAllowedPackages: Set<String> = emptySet(),
    onStudyHomeAllowedPackagesChanged: (Set<String>) -> Unit = {},
    installedApps: List<InstalledAppItem>,
    appCategories: Map<String, AppCategoryEntity> = emptyMap(),
    launcherState: StartFocusLauncherState = StartFocusLauncherState(),
    onLauncherStateChange: (StartFocusLauncherState) -> Unit = {},
    ytShortsEnabled: Boolean = true,
    ytHomeFeedEnabled: Boolean = false,
    ytStudyModeEnabled: Boolean = false,
    adultFilterEnabled: Boolean = false,
    browserStudyModeEnabled: Boolean = false,
    uninstallProtectionEnabled: Boolean = false,
    blockSplitScreen: Boolean = false,
    blockFloatingWindow: Boolean = false,
    hasDndPermission: Boolean,
    hasDeviceAdmin: Boolean,
    hasAccessibility: Boolean,
    onRequestDndPermission: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onRequestAccessibility: () -> Unit = {},
    onOpenServiceHealth: () -> Unit,
    onBlockedPackagesChanged: (Set<String>) -> Unit,
    onToggleYtShorts: (Boolean) -> Unit = {},
    onToggleYtHomeFeed: (Boolean) -> Unit = {},
    onToggleYtStudyMode: (Boolean) -> Unit = {},
    onToggleAdultFilter: (Boolean) -> Unit = {},
    onToggleBrowserStudyMode: (Boolean) -> Unit = {},
    onToggleUninstallProtectionPref: (Boolean) -> Unit = {},
    onBlockSplitScreenChange: (Boolean) -> Unit = {},
    onBlockFloatingWindowChange: (Boolean) -> Unit = {},
    onStartFocus: (FocusSessionConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var localLauncherState by remember(launcherState) { mutableStateOf(launcherState) }
    var blockedPackages by remember(initialBlockedPackages) { mutableStateOf(initialBlockedPackages) }
    var allowedStudyPackages by remember(studyHomeAllowedPackages) { mutableStateOf(studyHomeAllowedPackages) }
    val isYoutubeCompletelyBlocked = ShortsDetectionRules.YOUTUBE_PACKAGE in blockedPackages
    val effectiveYtCompletelyBlocked = isYoutubeCompletelyBlocked && !localLauncherState.blockHomeScreen
    var youtubeStudyMode by remember(ytStudyModeEnabled, effectiveYtCompletelyBlocked) {
        mutableStateOf(ytStudyModeEnabled && !effectiveYtCompletelyBlocked)
    }
    val effectiveStrictMode = localLauncherState.strictMode &&
        localLauncherState.selectedMode != FocusMode.STOPWATCH
    var uninstallProtection by remember(uninstallProtectionEnabled, hasDeviceAdmin, effectiveStrictMode) {
        mutableStateOf(hasDeviceAdmin && (uninstallProtectionEnabled || effectiveStrictMode))
    }

    val updateLauncher: ((StartFocusLauncherState) -> StartFocusLauncherState) -> Unit = { transform ->
        val next = transform(localLauncherState)
        localLauncherState = next
        onLauncherStateChange(next)
    }

    var activeDurationTarget by remember { mutableStateOf<DurationPickerTarget?>(null) }
    var showBreakSheet by remember { mutableStateOf(false) }
    var showRoundsPicker by remember { mutableStateOf(false) }
    var showBlockedAppsPicker by remember { mutableStateOf(false) }
    var showUltraFocusSheet by remember { mutableStateOf(false) }

    val ultraFocus = UltraFocusConfig(
        strictMode = effectiveStrictMode,
        youtubeStudyMode = youtubeStudyMode && !effectiveYtCompletelyBlocked,
        uninstallProtection = uninstallProtection || effectiveStrictMode,
        blockNotifications = localLauncherState.blockNotifications,
        blockHomeScreen = localLauncherState.blockHomeScreen
    )

    val isConfigValid = localLauncherState.isConfigurationValid()

    val launchSession = {
        if (localLauncherState.isConfigurationValid()) {
            onStartFocus(
                localLauncherState.toSessionConfig(
                    blockedPackages = blockedPackages,
                    youtubeStudyMode = youtubeStudyMode && !effectiveYtCompletelyBlocked,
                    uninstallProtection = uninstallProtection || effectiveStrictMode,
                    allowedStudyPackages = allowedStudyPackages
                )
            )
        }
    }

    val modeOptions = listOf(
        FocusMode.TIMER to "Timer",
        FocusMode.STOPWATCH to "Stopwatch",
        FocusMode.POMODORO to "Pomodoro"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        scrimColor = GemVaultPalette.ObsidianCanvas.copy(alpha = 0.72f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Crisp 3-segment switcher: Timer | Stopwatch | Pomodoro
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.ringTrack)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                modeOptions.forEach { (mode, label) ->
                    val selected = mode == localLauncherState.selectedMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(100.dp))
                            .background(
                                if (selected) colors.segmentedSelectedFill else Color.Transparent
                            )
                            .clickable {
                                updateLauncher { current ->
                                    if (mode == FocusMode.STOPWATCH) {
                                        if (current.strictMode) {
                                            uninstallProtection = uninstallProtectionEnabled && hasDeviceAdmin
                                        }
                                        current.copy(selectedMode = mode, strictMode = false)
                                    } else {
                                        current.copy(selectedMode = mode)
                                    }
                                }
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                colors.segmentedSelectedText
                            } else {
                                colors.textSecondary
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 2. Mode-specific configuration card (#1B1D1B, 20dp radius)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column {
                    when (localLauncherState.selectedMode) {
                        FocusMode.TIMER -> {
                            ConfigRow(
                                label = "Focus time",
                                value = formatMinutesVerbose(localLauncherState.timerMinutes),
                                valueColor = colors.textSecondary,
                                showChevron = true,
                                onClick = { activeDurationTarget = DurationPickerTarget.TIMER_DURATION }
                            )
                            HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                            ConfigRow(
                                label = "Break",
                                value = formatBreakSummary(
                                    maxBreaks = localLauncherState.maxBreaksAllowed,
                                    breakDurationMinutes = localLauncherState.breakDurationMinutes
                                ),
                                valueColor = colors.textSecondary,
                                showChevron = true,
                                onClick = { showBreakSheet = true }
                            )
                        }
                        FocusMode.STOPWATCH -> {
                            ConfigRow(
                                label = "Total duration",
                                value = "0 → ∞",
                                valueColor = colors.textSecondary,
                                showChevron = false,
                                onClick = null
                            )
                            HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                            ConfigRow(
                                label = "Break",
                                value = formatBreakSummary(
                                    maxBreaks = localLauncherState.maxBreaksAllowed,
                                    breakDurationMinutes = localLauncherState.breakDurationMinutes
                                ),
                                valueColor = colors.textSecondary,
                                showChevron = true,
                                onClick = { showBreakSheet = true }
                            )
                        }
                        FocusMode.POMODORO -> {
                            ConfigRow(
                                label = "Focus duration",
                                value = formatMinutesVerbose(localLauncherState.pomodoroFocusMinutes),
                                valueColor = GemVaultPalette.AuroraGreen,
                                showChevron = true,
                                onClick = { activeDurationTarget = DurationPickerTarget.POMODORO_FOCUS }
                            )
                            HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                            ConfigRow(
                                label = "Short break",
                                value = formatMinutesVerbose(localLauncherState.pomodoroShortBreakMinutes),
                                valueColor = GemVaultPalette.AuroraGreen,
                                showChevron = true,
                                onClick = { activeDurationTarget = DurationPickerTarget.POMODORO_SHORT_BREAK }
                            )
                            HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                            ConfigRow(
                                label = "Long break",
                                value = formatMinutesVerbose(localLauncherState.pomodoroLongBreakMinutes),
                                valueColor = GemVaultPalette.AuroraGreen,
                                showChevron = true,
                                onClick = { activeDurationTarget = DurationPickerTarget.POMODORO_LONG_BREAK }
                            )
                            HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                            ConfigRow(
                                label = "Rounds",
                                value = formatRoundsLabel(localLauncherState.pomodoroTotalRounds),
                                valueColor = GemVaultPalette.AuroraGreen,
                                showChevron = true,
                                onClick = { showRoundsPicker = true }
                            )
                        }
                    }
                }
            }

            // 3. Side-by-side equal-height feature cards (Blocked apps + Ultra focus)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BlockedAppsFeatureCard(
                    blockedPackages = blockedPackages,
                    onClick = { showBlockedAppsPicker = true },
                    modifier = Modifier
                        .weight(1f)
                        .height(152.dp)
                )

                UltraFocusFeatureCard(
                    activeToggleCount = ultraFocus.activeToggleCount,
                    onClick = { showUltraFocusSheet = true },
                    modifier = Modifier
                        .weight(1f)
                        .height(152.dp)
                )
            }

            // 4. Primary full-width capsule CTA
            GemVaultPrimaryPillButton(
                text = "Start Focus Now",
                enabled = isConfigValid,
                onClick = launchSession,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // 5a. Focus time & duration wheel sub-sheet
    val target = activeDurationTarget
    if (target != null) {
        val spec = when (target) {
            DurationPickerTarget.TIMER_DURATION -> DurationSheetSpec(
                prompt = "Set duration for your focus session.",
                initialMinutes = localLauncherState.timerMinutes,
                dualHoursAndFiveMinSteps = true,
                minuteRange = 0..55,
                minuteStep = 5,
                maxCustomMinutes = 720,
                presets = listOf(15, 25, 45, 60, 90)
            )
            DurationPickerTarget.BREAK_DURATION -> DurationSheetSpec(
                prompt = "Set duration for each break.",
                initialMinutes = localLauncherState.breakDurationMinutes,
                dualHoursAndFiveMinSteps = false,
                minuteRange = 1..30,
                minuteStep = 1,
                maxCustomMinutes = 60,
                presets = listOf(3, 5, 10, 15)
            )
            DurationPickerTarget.POMODORO_FOCUS -> DurationSheetSpec(
                prompt = "Set focus duration for each Pomodoro round.",
                initialMinutes = localLauncherState.pomodoroFocusMinutes,
                dualHoursAndFiveMinSteps = false,
                minuteRange = 5..120,
                minuteStep = 5,
                maxCustomMinutes = 180,
                presets = listOf(15, 25, 45, 60)
            )
            DurationPickerTarget.POMODORO_SHORT_BREAK -> DurationSheetSpec(
                prompt = "Set short break duration between rounds.",
                initialMinutes = localLauncherState.pomodoroShortBreakMinutes,
                dualHoursAndFiveMinSteps = false,
                minuteRange = 1..30,
                minuteStep = 1,
                maxCustomMinutes = 45,
                presets = listOf(3, 5, 10, 15)
            )
            DurationPickerTarget.POMODORO_LONG_BREAK -> DurationSheetSpec(
                prompt = "Set long break duration after every 4 rounds.",
                initialMinutes = localLauncherState.pomodoroLongBreakMinutes,
                dualHoursAndFiveMinSteps = false,
                minuteRange = 5..60,
                minuteStep = 5,
                maxCustomMinutes = 90,
                presets = listOf(10, 15, 20, 30)
            )
        }

        FocusDurationWheelSheet(
            spec = spec,
            onConfirm = { newMinutes ->
                updateLauncher { current ->
                    when (target) {
                        DurationPickerTarget.TIMER_DURATION ->
                            current.copy(timerMinutes = newMinutes)
                        DurationPickerTarget.BREAK_DURATION ->
                            current.copy(breakDurationMinutes = newMinutes)
                        DurationPickerTarget.POMODORO_FOCUS ->
                            current.copy(pomodoroFocusMinutes = newMinutes)
                        DurationPickerTarget.POMODORO_SHORT_BREAK ->
                            current.copy(pomodoroShortBreakMinutes = newMinutes)
                        DurationPickerTarget.POMODORO_LONG_BREAK ->
                            current.copy(pomodoroLongBreakMinutes = newMinutes)
                    }
                }
                activeDurationTarget = null
            },
            onDismiss = { activeDurationTarget = null }
        )
    }

    // 5b. Break configuration sub-sheet ("Break" with No. of breaks stepper + Break duration row)
    if (showBreakSheet) {
        BreakConfigSheet(
            maxBreaks = localLauncherState.maxBreaksAllowed,
            breakDurationMinutes = localLauncherState.breakDurationMinutes,
            onBreaksChange = { newCount ->
                updateLauncher { it.copy(maxBreaksAllowed = newCount.coerceIn(0, 5)) }
            },
            onOpenBreakDuration = {
                activeDurationTarget = DurationPickerTarget.BREAK_DURATION
            },
            onDismiss = { showBreakSheet = false }
        )
    }

    if (showRoundsPicker) {
        RoundsStepperSheet(
            initialRounds = localLauncherState.pomodoroTotalRounds,
            onConfirm = { newRounds ->
                updateLauncher { it.copy(pomodoroTotalRounds = newRounds.coerceIn(1, 12)) }
                showRoundsPicker = false
            },
            onDismiss = { showRoundsPicker = false }
        )
    }

    if (showBlockedAppsPicker) {
        SelectAppsToBlockSheet(
            installedApps = installedApps,
            selectedPackages = blockedPackages,
            appCategories = appCategories,
            ytShortsEnabled = ytShortsEnabled,
            ytHomeFeedEnabled = ytHomeFeedEnabled,
            ytStudyModeEnabled = ytStudyModeEnabled,
            adultFilterEnabled = adultFilterEnabled,
            browserStudyModeEnabled = browserStudyModeEnabled,
            onToggleYtShorts = onToggleYtShorts,
            onToggleYtHomeFeed = onToggleYtHomeFeed,
            onToggleYtStudyMode = { enabled ->
                onToggleYtStudyMode(enabled)
                youtubeStudyMode = enabled
            },
            onToggleAdultFilter = onToggleAdultFilter,
            onToggleBrowserStudyMode = onToggleBrowserStudyMode,
            onSelectionChanged = { updated ->
                blockedPackages = updated
                onBlockedPackagesChanged(updated)
                if (ShortsDetectionRules.YOUTUBE_PACKAGE in updated &&
                    youtubeStudyMode &&
                    !localLauncherState.blockHomeScreen
                ) {
                    youtubeStudyMode = false
                    onToggleYtStudyMode(false)
                }
            },
            onDismiss = { showBlockedAppsPicker = false }
        )
    }

    if (showUltraFocusSheet) {
        UltraFocusSheet(
            config = ultraFocus,
            hasDndPermission = hasDndPermission,
            hasDeviceAdmin = hasDeviceAdmin,
            hasAccessibility = hasAccessibility,
            blockedPackages = blockedPackages,
            installedApps = installedApps,
            studyHomeAllowedPackages = allowedStudyPackages,
            onStudyHomeAllowedPackagesChanged = { updated ->
                allowedStudyPackages = updated
                onStudyHomeAllowedPackagesChanged(updated)
            },
            onUnblockYoutubeComplete = {
                if (ShortsDetectionRules.YOUTUBE_PACKAGE in blockedPackages) {
                    val next = blockedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
                    blockedPackages = next
                    onBlockedPackagesChanged(next)
                }
            },
            blockSplitScreen = blockSplitScreen,
            blockFloatingWindow = blockFloatingWindow,
            onBlockSplitScreenChange = onBlockSplitScreenChange,
            onBlockFloatingWindowChange = onBlockFloatingWindowChange,
            onToggleYtStudyMode = { enabled ->
                onToggleYtStudyMode(enabled)
                youtubeStudyMode = enabled
            },
            onToggleUninstallProtectionPref = { enabled ->
                val safeEnabled = enabled && hasDeviceAdmin
                onToggleUninstallProtectionPref(safeEnabled)
                uninstallProtection = safeEnabled
            },
            onRequestDndPermission = onRequestDndPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestAccessibility = onRequestAccessibility,
            onConfigChange = { updated ->
                youtubeStudyMode = updated.youtubeStudyMode
                uninstallProtection = updated.uninstallProtection
                updateLauncher { current ->
                    current.copy(
                        strictMode = updated.strictMode,
                        blockNotifications = updated.blockNotifications,
                        blockHomeScreen = updated.blockHomeScreen
                    )
                }
            },
            onOpenServiceHealth = {
                showUltraFocusSheet = false
                onDismiss()
                onOpenServiceHealth()
            },
            isStopwatchMode = localLauncherState.selectedMode == FocusMode.STOPWATCH,
            uninstallProtectionPrefEnabled = uninstallProtectionEnabled,
            onStartFocusNow = {
                showUltraFocusSheet = false
                launchSession()
            },
            onDismiss = { showUltraFocusSheet = false }
        )
    }
}

@Composable
private fun ConfigRow(
    label: String,
    value: String,
    valueColor: Color,
    showChevron: Boolean,
    onClick: (() -> Unit)?
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = GemVaultNumericStyles.BadgeCount,
                color = valueColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (showChevron) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun BlockedAppsFeatureCard(
    blockedPackages: Set<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(20.dp)
    val previewPackages = remember(blockedPackages) { blockedPackages.take(3) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF182615), Color(0xFF121512))
                )
            )
            .border(1.dp, Color(0xFF283A24), shape)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier.size(32.dp),
                    shape = CircleShape,
                    color = Color(0xFF2D4529),
                    border = BorderStroke(1.dp, GemVaultPalette.LeafGreen.copy(alpha = 0.55f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = GemVaultPalette.AuroraGreen,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Color(0xFFA7C2A2),
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))

                if (previewPackages.isEmpty()) {
                    Surface(
                        modifier = Modifier.size(28.dp),
                        shape = CircleShape,
                        color = Color(0xFF243421),
                        border = BorderStroke(1.dp, Color(0xFF3A5235))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = GemVaultPalette.AuroraGreen,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        previewPackages.forEachIndexed { idx, pkg ->
                            Box(
                                modifier = Modifier
                                    .offset(x = (idx * 16).dp)
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, Color(0xFF182615), CircleShape)
                            ) {
                                AppIconBadge(
                                    packageName = pkg,
                                    fallbackLabel = pkg,
                                    size = 26.dp
                                )
                            }
                        }
                    }
                }
            }

            Column {
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = GemVaultPalette.SegmentedPillFill
                ) {
                    Text(
                        text = if (blockedPackages.size == 1) "1 app" else "${blockedPackages.size} apps",
                        style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 11.sp),
                        color = GemVaultPalette.SegmentedPillText,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Blocked apps",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun UltraFocusFeatureCard(
    activeToggleCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(20.dp)
    val onCard = GemVaultPalette.ObsidianCanvas

    Box(
        modifier = modifier
            .clip(shape)
            .background(GemVaultPalette.UltraFocusGold)
            .clickable(onClick = onClick)
    ) {
        // Subtle vector lightning-bolt watermark on the right
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val bolt = Path().apply {
                moveTo(w * 0.86f, h * 0.04f)
                lineTo(w * 0.54f, h * 0.56f)
                lineTo(w * 0.74f, h * 0.56f)
                lineTo(w * 0.58f, h * 0.96f)
                lineTo(w * 0.96f, h * 0.42f)
                lineTo(w * 0.76f, h * 0.42f)
                close()
            }
            drawPath(
                path = bolt,
                color = onCard.copy(alpha = 0.09f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top area: zero PRO badge; show active toggle count pill only when protections are enabled
            Box(modifier = Modifier.fillMaxWidth()) {
                if (activeToggleCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = onCard.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "$activeToggleCount active",
                            style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = onCard,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Column {
                Text(
                    text = "Ultra focus",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = onCard,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Achieve non stop focus",
                    style = MaterialTheme.typography.bodySmall,
                    color = onCard.copy(alpha = 0.78f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class DurationSheetSpec(
    val prompt: String,
    val initialMinutes: Int,
    val dualHoursAndFiveMinSteps: Boolean,
    val minuteRange: IntRange,
    val minuteStep: Int,
    val maxCustomMinutes: Int,
    val presets: List<Int>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusDurationWheelSheet(
    spec: DurationSheetSpec,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()

    val hourValues = remember { (0..12).toList() }
    val minuteValues = remember(spec) {
        if (spec.dualHoursAndFiveMinSteps) {
            (0..55 step 5).toList()
        } else {
            (spec.minuteRange.first..spec.minuteRange.last step spec.minuteStep).toList()
        }
    }

    var selectedHours by rememberSaveable(spec.initialMinutes) {
        mutableIntStateOf(
            if (spec.dualHoursAndFiveMinSteps) {
                (spec.initialMinutes / 60).coerceIn(0, 12)
            } else {
                0
            }
        )
    }
    var selectedMins by rememberSaveable(spec.initialMinutes) {
        mutableIntStateOf(
            if (spec.dualHoursAndFiveMinSteps) {
                val rem = spec.initialMinutes % 60
                minuteValues.minByOrNull { abs(it - rem) } ?: 25
            } else {
                minuteValues.minByOrNull { abs(it - spec.initialMinutes) } ?: minuteValues.first()
            }
        )
    }
    var customMinutesOverride by rememberSaveable(spec.initialMinutes) {
        val alignedTotal = if (spec.dualHoursAndFiveMinSteps) {
            (spec.initialMinutes / 60).coerceIn(0, 12) * 60 +
                (minuteValues.minByOrNull { abs(it - (spec.initialMinutes % 60)) } ?: 0)
        } else {
            minuteValues.minByOrNull { abs(it - spec.initialMinutes) } ?: spec.initialMinutes
        }
        mutableStateOf(
            if (alignedTotal != spec.initialMinutes) spec.initialMinutes else null
        )
    }
    var showCustomDialog by remember { mutableStateOf(false) }

    val wheelTotalMinutes = if (spec.dualHoursAndFiveMinSteps) {
        selectedHours * 60 + selectedMins
    } else {
        selectedMins
    }
    val effectiveMinutes = customMinutesOverride ?: wheelTotalMinutes
    val isValid = effectiveMinutes >= 1

    var wheelSyncTrigger by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = spec.prompt,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Dual or single scrollable wheel picker with #34472E selection highlight bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(GemVaultPalette.SegmentedPillFill)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (spec.dualHoursAndFiveMinSteps) {
                        WheelPickerColumn(
                            values = hourValues,
                            selectedValue = selectedHours,
                            unitLabel = "hours",
                            syncTrigger = wheelSyncTrigger,
                            onValueSelected = { h ->
                                selectedHours = h
                                customMinutesOverride = null
                            },
                            modifier = Modifier.width(124.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    WheelPickerColumn(
                        values = minuteValues,
                        selectedValue = selectedMins,
                        unitLabel = "mins",
                        syncTrigger = wheelSyncTrigger,
                        onValueSelected = { m ->
                            selectedMins = m
                            customMinutesOverride = null
                        },
                        modifier = Modifier.width(124.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick presets + Custom exact-minutes chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                spec.presets.forEach { preset ->
                    val selected = effectiveMinutes == preset
                    Surface(
                        onClick = {
                            customMinutesOverride = null
                            if (spec.dualHoursAndFiveMinSteps) {
                                selectedHours = (preset / 60).coerceIn(0, 12)
                                val rem = preset % 60
                                selectedMins = minuteValues.minByOrNull { abs(it - rem) } ?: 0
                            } else {
                                selectedMins = minuteValues.minByOrNull { abs(it - preset) } ?: preset
                            }
                            wheelSyncTrigger++
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primaryAccent else colors.cardBorder
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatPresetChip(preset),
                                style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 12.sp),
                                color = if (selected) colors.segmentedSelectedText else colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val customSelected = customMinutesOverride != null
                Surface(
                    onClick = { showCustomDialog = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(100.dp),
                    color = if (customSelected) colors.segmentedSelectedFill else colors.cardSurface,
                    border = BorderStroke(
                        1.dp,
                        if (customSelected) colors.primaryAccent else colors.cardBorder
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (customSelected) "${customMinutesOverride}m" else "Custom",
                            style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 12.sp),
                            color = if (customSelected) colors.segmentedSelectedText else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!isValid) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Select at least 1 minute to start focusing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = GemVaultPalette.StrictCrimson
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            GemVaultPrimaryPillButton(
                text = "Confirm",
                enabled = isValid,
                onClick = { onConfirm(effectiveMinutes) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showCustomDialog) {
        var inputText by remember(effectiveMinutes) {
            mutableStateOf(effectiveMinutes.coerceAtLeast(1).toString())
        }
        val parsed = inputText.toIntOrNull()
        val parsedValid = parsed != null && parsed in 1..spec.maxCustomMinutes

        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            title = {
                Text(
                    text = "Custom minutes",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter any duration between 1 and ${spec.maxCustomMinutes} minutes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { raw ->
                            if (raw.length <= 3 && raw.all { it.isDigit() }) {
                                inputText = raw
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { Text("mins", color = colors.textSecondary) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GemVaultPalette.LeafGreen,
                            unfocusedBorderColor = colors.cardBorder,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsedValid,
                    onClick = {
                        val value = parsed ?: return@TextButton
                        if (spec.dualHoursAndFiveMinSteps) {
                            val h = (value / 60).coerceIn(0, 12)
                            val rem = value % 60
                            if (rem % 5 == 0 && h * 60 + rem == value) {
                                customMinutesOverride = null
                                selectedHours = h
                                selectedMins = rem
                                wheelSyncTrigger++
                            } else {
                                customMinutesOverride = value
                                coroutineScope.launch {
                                    selectedHours = h
                                    selectedMins = minuteValues.minByOrNull { abs(it - rem) } ?: 0
                                    wheelSyncTrigger++
                                }
                            }
                        } else if (value in minuteValues) {
                            customMinutesOverride = null
                            selectedMins = value
                            wheelSyncTrigger++
                        } else {
                            customMinutesOverride = value
                        }
                        showCustomDialog = false
                    }
                ) {
                    Text(
                        text = "Apply",
                        color = if (parsedValid) GemVaultPalette.AuroraGreen else colors.textMuted,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun WheelPickerColumn(
    values: List<Int>,
    selectedValue: Int,
    unitLabel: String,
    syncTrigger: Int,
    onValueSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    val itemHeight = 46.dp
    val initialIndex = remember(values) {
        values.indexOf(selectedValue).coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val coroutineScope = rememberCoroutineScope()

    val centeredIndex by remember(values) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) {
                initialIndex
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visible.minByOrNull { item ->
                    val itemCenter = item.offset + item.size / 2
                    abs(itemCenter - viewportCenter)
                }?.index ?: initialIndex
            }
        }
    }

    val latestSelected by rememberUpdatedState(selectedValue)
    val latestOnSelected by rememberUpdatedState(onValueSelected)
    var isProgrammaticSync by remember { mutableStateOf(false) }

    LaunchedEffect(syncTrigger) {
        val targetIdx = values.indexOf(latestSelected)
        if (targetIdx >= 0 && targetIdx != centeredIndex) {
            isProgrammaticSync = true
            try {
                listState.animateScrollToItem(targetIdx)
                snapshotFlow { listState.isScrollInProgress }.first { !it }
            } finally {
                isProgrammaticSync = false
            }
        }
    }

    LaunchedEffect(listState, values) {
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { idx ->
                if (!isProgrammaticSync && idx in values.indices) {
                    val value = values[idx]
                    if (value != latestSelected) {
                        latestOnSelected(value)
                    }
                }
            }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(vertical = itemHeight * 2),
        modifier = modifier.height(itemHeight * 5),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(values) { index, value ->
            val distance = abs(index - centeredIndex)
            val isCenter = distance == 0
            val textAlpha = when (distance) {
                0 -> 1f
                1 -> 0.55f
                else -> 0.28f
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
                    .clickable {
                        coroutineScope.launch {
                            isProgrammaticSync = true
                            try {
                                listState.animateScrollToItem(index)
                                snapshotFlow { listState.isScrollInProgress }.first { !it }
                            } finally {
                                isProgrammaticSync = false
                            }
                            latestOnSelected(value)
                        }
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = value.toString(),
                    style = GemVaultNumericStyles.CardStat.copy(
                        fontSize = if (isCenter) 20.sp else 18.sp,
                        fontWeight = if (isCenter) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isCenter) {
                        Color.White
                    } else {
                        colors.textSecondary.copy(alpha = textAlpha)
                    },
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(34.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier.width(52.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (isCenter) {
                        Text(
                            text = unitLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BreakConfigSheet(
    maxBreaks: Int,
    breakDurationMinutes: Int,
    onBreaksChange: (Int) -> Unit,
    onOpenBreakDuration: () -> Unit,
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
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Break",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
            )

            // Card 1: No. of breaks (- count +)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "No. of breaks",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        val canDecrease = maxBreaks > 0
                        Surface(
                            onClick = { if (canDecrease) onBreaksChange(maxBreaks - 1) },
                            enabled = canDecrease,
                            shape = CircleShape,
                            color = colors.ringTrack.copy(alpha = if (canDecrease) 1f else 0.45f),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Remove,
                                    contentDescription = "Decrease breaks",
                                    tint = if (canDecrease) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Text(
                            text = maxBreaks.toString(),
                            style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 16.sp),
                            color = colors.textPrimary,
                            modifier = Modifier.width(18.dp),
                            textAlign = TextAlign.Center
                        )

                        val canIncrease = maxBreaks < 5
                        Surface(
                            onClick = { if (canIncrease) onBreaksChange(maxBreaks + 1) },
                            enabled = canIncrease,
                            shape = CircleShape,
                            color = colors.ringTrack.copy(alpha = if (canIncrease) 1f else 0.45f),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Increase breaks",
                                    tint = if (canIncrease) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Card 2: Break duration (5 mins >)
            Surface(
                onClick = onOpenBreakDuration,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Break duration",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatMinutesVerbose(breakDurationMinutes),
                            style = GemVaultNumericStyles.BadgeCount,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoundsStepperSheet(
    initialRounds: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var count by rememberSaveable(initialRounds) { mutableIntStateOf(initialRounds) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Pomodoro rounds",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Long break triggers automatically after every 4 rounds.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(20.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Surface(
                    onClick = { count = (count - 1).coerceAtLeast(1) },
                    shape = CircleShape,
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease", tint = colors.textPrimary)
                    }
                }
                Text(
                    text = formatRoundsLabel(count),
                    style = GemVaultNumericStyles.CardStat,
                    color = GemVaultPalette.AuroraGreen
                )
                Surface(
                    onClick = { count = (count + 1).coerceAtMost(12) },
                    shape = CircleShape,
                    color = GemVaultPalette.SegmentedPillFill,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase", tint = GemVaultPalette.AuroraGreen)
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
            GemVaultPrimaryPillButton(
                text = "Confirm",
                onClick = { onConfirm(count) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun formatMinutesVerbose(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> if (m == 1) "1 min" else "$m mins"
        m == 0 -> if (h == 1) "1 hr" else "$h hrs"
        else -> "${h}h ${m}m"
    }
}

private fun formatPresetChip(minutes: Int): String {
    return if (minutes >= 60 && minutes % 60 == 0) {
        "${minutes / 60}h"
    } else {
        "${minutes}m"
    }
}

private fun formatBreakSummary(maxBreaks: Int, breakDurationMinutes: Int): String {
    return when {
        maxBreaks <= 0 -> "0 breaks"
        maxBreaks == 1 -> "$breakDurationMinutes min · 1 break"
        else -> "$breakDurationMinutes min · $maxBreaks breaks"
    }
}

private fun formatRoundsLabel(rounds: Int): String =
    if (rounds == 1) "1 round" else "$rounds rounds"
