package com.example.gemvault.ui.schedule

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.SelectAppsToBlockSheet
import com.example.gemvault.ui.common.computeStartsInLabel
import com.example.gemvault.ui.common.formatMinuteOfDayAmPm
import com.example.gemvault.ui.common.formatScheduleTimeRange
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import com.example.gemvault.ui.focus.UltraFocusSheet
import com.example.gemvault.ui.theme.GemVaultActionCircleButton
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultModalBottomSheet
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultSwitch
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.obsidianForestGlow
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LeafDayGreen = Color(0xFF7ED957)

private data class SuggestedSchedulePreset(
    val title: String,
    val emoji: String,
    val subtitleTimeAndDays: String,
    val type: ScheduleType,
    val startMin: Int,
    val endMin: Int,
    val daysBitmask: Int
)

private val SUGGESTED_PRESETS = listOf(
    SuggestedSchedulePreset(
        title = "Morning Study",
        emoji = "📚",
        subtitleTimeAndDays = "06:00 AM - 08:00 AM | Mon - Fri",
        type = ScheduleType.RECURRING,
        startMin = 6 * 60,
        endMin = 8 * 60,
        daysBitmask = ScheduleDayBits.WEEKDAYS
    ),
    SuggestedSchedulePreset(
        title = "Afternoon Study",
        emoji = "📖",
        subtitleTimeAndDays = "02:00 PM - 04:00 PM | Mon - Fri",
        type = ScheduleType.RECURRING,
        startMin = 14 * 60,
        endMin = 16 * 60,
        daysBitmask = ScheduleDayBits.WEEKDAYS
    ),
    SuggestedSchedulePreset(
        title = "Evening Study",
        emoji = "🧠",
        subtitleTimeAndDays = "06:00 PM - 08:30 PM | Daily",
        type = ScheduleType.RECURRING,
        startMin = 18 * 60,
        endMin = 20 * 60 + 30,
        daysBitmask = ScheduleDayBits.ALL_DAYS
    ),
    SuggestedSchedulePreset(
        title = "Night Detox",
        emoji = "🌙",
        subtitleTimeAndDays = "11:00 PM - 07:00 AM | Daily",
        type = ScheduleType.NIGHT_MODE,
        startMin = 23 * 60,
        endMin = 7 * 60,
        daysBitmask = ScheduleDayBits.ALL_DAYS
    )
)

private sealed interface StreakWarningPendingAction {
    data class PauseSchedule(val schedule: ScheduleEntity) : StreakWarningPendingAction
    data class SnoozeSchedule(val schedule: ScheduleEntity) : StreakWarningPendingAction
}

private sealed interface EditorTarget {
    data object New : EditorTarget
    data class Existing(val schedule: ScheduleEntity) : EditorTarget
}

@Composable
fun ScheduleScreen(
    uiState: GemVaultAppUiState,
    onOpenProgressCalendar: () -> Unit,
    onRequestExactAlarmPermission: () -> Unit,
    onRequestDndPermission: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onRequestAccessibility: () -> Unit = {},
    onOpenServiceHealth: () -> Unit = {},
    onEditorOpenChanged: (Boolean) -> Unit = {},
    onToggleSchedule: (Long, Boolean) -> Unit,
    onSnoozeSchedule15m: (Long) -> Unit,
    onSaveSchedule: (
        scheduleId: Long,
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int,
        isStrict: Boolean,
        ringStartAlarm: Boolean,
        blockedPackages: Set<String>,
        alarmToneLabel: String,
        breakMinutes: Int,
        breakCount: Int,
        blockNotifications: Boolean,
        blockHomeScreen: Boolean,
        oneTimeDateKey: String?
    ) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
    onToggleYtShorts: (Boolean) -> Unit = {},
    onToggleYtHomeFeed: (Boolean) -> Unit = {},
    onToggleYtStudyMode: (Boolean) -> Unit = {},
    onToggleAdultFilter: (Boolean) -> Unit = {},
    onToggleBrowserStudyMode: (Boolean) -> Unit = {},
    onToggleUninstallProtection: (Boolean) -> Unit = {},
    onToggleSplitScreen: (Boolean) -> Unit = {},
    onToggleFloatingWindow: (Boolean) -> Unit = {},
    onStudyHomeAllowedPackagesChanged: (Set<String>) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    var editorTarget by remember { mutableStateOf<EditorTarget?>(null) }
    var pendingStreakWarning by remember { mutableStateOf<StreakWarningPendingAction?>(null) }
    var lockedStrictScheduleNotice by remember { mutableStateOf<ScheduleEntity?>(null) }
    var currentNow by remember { mutableStateOf(LocalDateTime.now()) }

    LaunchedEffect(editorTarget) {
        onEditorOpenChanged(editorTarget != null)
    }

    DisposableEffect(Unit) {
        onDispose {
            onEditorOpenChanged(false)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            currentNow = LocalDateTime.now()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .obsidianForestGlow()
        ) {
        if (uiState.schedules.isEmpty()) {
            // Empty / Suggested Study Schedule state matching reference screenshot 1
            EmptyScheduleLanding(
                hasExactAlarmPermission = uiState.hasExactAlarmPermission,
                onRequestExactAlarmPermission = onRequestExactAlarmPermission,
                onOpenProgressCalendar = onOpenProgressCalendar,
                onAddPreset = { preset ->
                    onSaveSchedule(
                        0L,
                        preset.title,
                        preset.emoji,
                        preset.type,
                        preset.startMin,
                        preset.endMin,
                        preset.daysBitmask,
                        false,
                        true,
                        uiState.userPreferences.focusBlockedPackages,
                        ScheduleExtraPolicy.DEFAULT_ALARM_TONE,
                        ScheduleExtraPolicy.DEFAULT_BREAK_MINUTES,
                        ScheduleExtraPolicy.DEFAULT_BREAK_COUNT,
                        false,
                        false,
                        null
                    )
                },
                onCreateScheduleClick = { editorTarget = EditorTarget.New },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Top bar: bold "Focus Schedules" left (weight 1f) + single-line "Progress" pill right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = "Focus Schedules",
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${uiState.schedules.count { it.isEnabled }} active routine(s)",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                ProgressHeaderPill(onClick = onOpenProgressCalendar)
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !uiState.hasExactAlarmPermission) {
                    item {
                        ExactAlarmWarningBanner(
                            onClick = onRequestExactAlarmPermission,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }

                items(uiState.schedules, key = { it.id }) { schedule ->
                    val startsInLabel = computeStartsInLabel(schedule, now = currentNow, ignoreStatus = true)
                    val isCurrentlyActive = isScheduleWindowActiveNow(schedule, now = currentNow)

                    ScheduleRowCard(
                        schedule = schedule,
                        startsInLabel = startsInLabel,
                        isCurrentlyActive = isCurrentlyActive,
                        onEditClick = {
                            if (isCurrentlyActive && schedule.isStrict) {
                                lockedStrictScheduleNotice = schedule
                            } else {
                                editorTarget = EditorTarget.Existing(schedule)
                            }
                        },
                        onToggle = { enable ->
                            if (!enable && isCurrentlyActive) {
                                if (!schedule.isStrict) {
                                    pendingStreakWarning = StreakWarningPendingAction.PauseSchedule(schedule)
                                }
                            } else {
                                onToggleSchedule(schedule.id, enable)
                            }
                        },
                        onSnooze15m = {
                            if (!schedule.isStrict && isCurrentlyActive) {
                                pendingStreakWarning = StreakWarningPendingAction.SnoozeSchedule(schedule)
                            }
                        },
                        onDelete = {
                            if (!isCurrentlyActive || !schedule.isStrict) {
                                onDeleteSchedule(schedule.id)
                            }
                        },
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "SUGGESTED SCHEDULE",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }

                item {
                    SuggestedSchedulesPager(
                        onAddPreset = { preset ->
                            onSaveSchedule(
                                0L,
                                preset.title,
                                preset.emoji,
                                preset.type,
                                preset.startMin,
                                preset.endMin,
                                preset.daysBitmask,
                                false,
                                true,
                                uiState.userPreferences.focusBlockedPackages,
                                ScheduleExtraPolicy.DEFAULT_ALARM_TONE,
                                ScheduleExtraPolicy.DEFAULT_BREAK_MINUTES,
                                ScheduleExtraPolicy.DEFAULT_BREAK_COUNT,
                                false,
                                false,
                                null
                            )
                        }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 6.dp, bottom = 14.dp)
            ) {
                GemVaultPrimaryPillButton(
                    text = "Create Schedule",
                    leadingIcon = Icons.Rounded.Add,
                    onClick = { editorTarget = EditorTarget.New },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    val activeTarget = editorTarget
    if (activeTarget != null) {
        val existingSchedule = (activeTarget as? EditorTarget.Existing)?.schedule
        val existingExtraPolicy = existingSchedule?.let {
            uiState.userPreferences.schedulePolicies[it.id]
        }
        val initialBlocked = remember(activeTarget, uiState.userPreferences.focusBlockedPackages) {
            if (existingSchedule != null) {
                BlockerEngineCoordinator.parseBlockedPackagesJson(
                    existingSchedule.blockedPackagesJson
                )
            } else {
                uiState.userPreferences.focusBlockedPackages
            }
        }
        val canDeleteExisting = existingSchedule != null && !(
            existingSchedule.isEnabled &&
                existingSchedule.isStrict &&
                isScheduleWindowActiveNow(existingSchedule, now = currentNow)
            )

        val ytShortsEnabled = uiState.shortFormRules
            .firstOrNull { it.platformKey == ShortFormPlatform.YT_SHORTS }?.isEnabled ?: true

        ScheduleEditorDialog(
            existingSchedule = existingSchedule,
            existingExtraPolicy = existingExtraPolicy,
            initialBlockedPackages = initialBlocked,
            studyHomeAllowedPackages = uiState.userPreferences.studyHomeAllowedPackages,
            installedApps = uiState.installedApps,
            appCategories = uiState.appCategories,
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
            canDelete = canDeleteExisting,
            onDismiss = { editorTarget = null },
            onToggleYtShorts = onToggleYtShorts,
            onToggleYtHomeFeed = onToggleYtHomeFeed,
            onToggleYtStudyMode = onToggleYtStudyMode,
            onToggleAdultFilter = onToggleAdultFilter,
            onToggleBrowserStudyMode = onToggleBrowserStudyMode,
            onToggleUninstallProtection = onToggleUninstallProtection,
            onToggleSplitScreen = onToggleSplitScreen,
            onToggleFloatingWindow = onToggleFloatingWindow,
            onStudyHomeAllowedPackagesChanged = onStudyHomeAllowedPackagesChanged,
            onRequestDndPermission = onRequestDndPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestAccessibility = onRequestAccessibility,
            onOpenServiceHealth = onOpenServiceHealth,
            onDelete = {
                if (existingSchedule != null && canDeleteExisting) {
                    onDeleteSchedule(existingSchedule.id)
                    editorTarget = null
                }
            },
            onSave = { title, emoji, type, startMin, endMin, daysMask, isStrict, ringAlarm, blockedPkgs, tone, breakMins, breakCnt, blockNotifs, blockHome, oneTimeDateKey ->
                onSaveSchedule(
                    existingSchedule?.id ?: 0L,
                    title,
                    emoji,
                    type,
                    startMin,
                    endMin,
                    daysMask,
                    isStrict,
                    ringAlarm,
                    blockedPkgs,
                    tone,
                    breakMins,
                    breakCnt,
                    blockNotifs,
                    blockHome,
                    oneTimeDateKey
                )
                editorTarget = null
            }
        )
    }
    } // end root Box

    val strictNotice = lockedStrictScheduleNotice
    if (strictNotice != null) {
        AlertDialog(
            onDismissRequest = { lockedStrictScheduleNotice = null },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = "Strict schedule is active",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "\"${strictNotice.title}\" is locked in Strict Mode and cannot be edited, paused, or deleted until it finishes at ${formatMinuteOfDayAmPm(strictNotice.endMinuteOfDay)}."
                )
            },
            confirmButton = {
                TextButton(onClick = { lockedStrictScheduleNotice = null }) {
                    Text(
                        text = "OK",
                        color = colors.primaryAccentBright,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    val warning = pendingStreakWarning
    if (warning != null) {
        val targetSchedule = when (warning) {
            is StreakWarningPendingAction.PauseSchedule -> warning.schedule
            is StreakWarningPendingAction.SnoozeSchedule -> warning.schedule
        }
        AlertDialog(
            onDismissRequest = { pendingStreakWarning = null },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = "Pause active routine?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "\"${targetSchedule.title}\" is active right now. Pausing or snoozing an active schedule breaks today's schedule streak consistency."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (warning) {
                            is StreakWarningPendingAction.PauseSchedule ->
                                onToggleSchedule(warning.schedule.id, false)
                            is StreakWarningPendingAction.SnoozeSchedule ->
                                onSnoozeSchedule15m(warning.schedule.id)
                        }
                        pendingStreakWarning = null
                    }
                ) {
                    Text(
                        text = if (warning is StreakWarningPendingAction.SnoozeSchedule) {
                            "Snooze 15m anyway"
                        } else {
                            "Pause anyway"
                        },
                        color = colors.strictCrimson,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingStreakWarning = null }) {
                    Text(
                        text = "Keep Active",
                        color = colors.primaryAccentBright,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        )
    }
}

@Composable
private fun EmptyScheduleLanding(
    hasExactAlarmPermission: Boolean,
    onRequestExactAlarmPermission: () -> Unit,
    onOpenProgressCalendar: () -> Unit,
    onAddPreset: (SuggestedSchedulePreset) -> Unit,
    onCreateScheduleClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProgressHeaderPill(onClick = onOpenProgressCalendar)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasExactAlarmPermission) {
            Spacer(modifier = Modifier.height(10.dp))
            ExactAlarmWarningBanner(
                onClick = onRequestExactAlarmPermission,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        Spacer(modifier = Modifier.weight(0.9f))

        Text(
            text = "Create your\nstudy schedule",
            style = MaterialTheme.typography.headlineLarge.copy(
                fontSize = 27.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.Bold
            ),
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))

        SuggestedSchedulesPager(onAddPreset = onAddPreset)

        Spacer(modifier = Modifier.weight(1.1f))

        Surface(
            onClick = onCreateScheduleClick,
            modifier = Modifier
                .padding(bottom = 26.dp)
                .height(54.dp),
            shape = RoundedCornerShape(100.dp),
            color = colors.primaryCtaFill,
            shadowElevation = 6.dp
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Create Schedule",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryCtaText,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SuggestedSchedulesPager(
    onAddPreset: (SuggestedSchedulePreset) -> Unit
) {
    val colors = GemVaultTheme.colors
    val pagerState = rememberPagerState(pageCount = { SUGGESTED_PRESETS.size })

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            SuggestedScheduleCard(
                preset = SUGGESTED_PRESETS[page],
                onAddClick = { onAddPreset(SUGGESTED_PRESETS[page]) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(SUGGESTED_PRESETS.size) { idx ->
                val selected = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(width = if (selected) 14.dp else 6.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) colors.textPrimary else colors.textMuted.copy(alpha = 0.38f)
                        )
                )
            }
        }
    }
}

@Composable
private fun ProgressHeaderPill(onClick: () -> Unit) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(100.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.LocalFireDepartment,
                contentDescription = null,
                tint = GemVaultPalette.DistractingOrange,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Progress",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ExactAlarmWarningBanner(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.warningAmber.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.warningAmber,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Schedules may start ±5m",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Tap to allow Exact Alarms for zero-delay triggers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun ScheduleRowCard(
    schedule: ScheduleEntity,
    startsInLabel: String,
    isCurrentlyActive: Boolean,
    onEditClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onSnooze15m: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    val statusBadgeText = when {
        !schedule.isEnabled && schedule.status == ScheduleStatus.ENDED -> "Ended"
        !schedule.isEnabled -> "Paused"
        isCurrentlyActive -> "Active"
        else -> "Scheduled"
    }
    val statusFill = when (statusBadgeText) {
        "Active" -> colors.segmentedSelectedFill
        "Scheduled" -> colors.elevatedSheet
        "Paused" -> colors.warningAmber.copy(alpha = 0.14f)
        else -> colors.elevatedSheet
    }
    val statusTextColor = when (statusBadgeText) {
        "Active" -> colors.segmentedSelectedText
        "Scheduled" -> colors.primaryAccentBright
        "Paused" -> colors.warningAmber
        else -> colors.textMuted
    }

    GemVaultCard(
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight(),
        cornerRadius = 22.dp,
        onClick = onEditClick,
        contentPadding = PaddingValues(16.dp)
    ) {
        // Top Row: Emoji + bold Title (weight 1f) + compact delete icon + leaf-green Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.elevatedSheet)
                    .border(1.dp, colors.cardBorder, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(text = schedule.emoji, style = MaterialTheme.typography.titleMedium)
            }

            Spacer(modifier = Modifier.width(12.dp))

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = schedule.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (schedule.isStrict) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Strict schedule",
                        tint = colors.primaryAccent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (!isCurrentlyActive || !schedule.isStrict) {
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete schedule",
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            GemVaultSwitch(
                checked = schedule.isEnabled,
                enabled = !(isCurrentlyActive && schedule.isStrict),
                onCheckedChange = onToggle
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Bottom Row: dark rounded countdown pill + muted single-line time range
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(100.dp),
                color = colors.elevatedSheet,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Text(
                    text = startsInLabel,
                    style = GemVaultNumericStyles.BadgeCount,
                    color = if (isCurrentlyActive) colors.primaryAccentBright else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = formatScheduleTimeRange(schedule),
                style = GemVaultNumericStyles.BadgeCount,
                color = colors.textMuted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Compact single-line days subtitle + non-wrapping status pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (schedule.type == ScheduleType.ONE_TIME) {
                    "One-time · ${schedule.oneTimeDateKey ?: "Today"}"
                } else {
                    ScheduleDayBits.formatDaysSummary(schedule.daysOfWeekBitmask)
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(100.dp),
                color = statusFill
            ) {
                Text(
                    text = statusBadgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusTextColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }

        if (isCurrentlyActive && !schedule.isStrict) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onSnooze15m,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(100.dp),
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Snooze,
                    contentDescription = null,
                    tint = colors.warningAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Snooze 15m",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SuggestedScheduleCard(
    preset: SuggestedSchedulePreset,
    onAddClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight(),
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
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
                    text = preset.subtitleTimeAndDays,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            GemVaultActionCircleButton(
                onClick = onAddClick,
                contentDescription = "Add ${preset.title}",
                size = 42.dp
            )
        }
    }
}

private enum class TimePickerTarget {
    FROM,
    TO
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEditorDialog(
    existingSchedule: ScheduleEntity?,
    existingExtraPolicy: ScheduleExtraPolicy?,
    initialBlockedPackages: Set<String>,
    studyHomeAllowedPackages: Set<String>,
    installedApps: List<InstalledAppItem>,
    appCategories: Map<String, AppCategoryEntity>,
    ytShortsEnabled: Boolean,
    ytHomeFeedEnabled: Boolean,
    ytStudyModeEnabled: Boolean,
    adultFilterEnabled: Boolean,
    browserStudyModeEnabled: Boolean,
    uninstallProtectionEnabled: Boolean,
    blockSplitScreen: Boolean,
    blockFloatingWindow: Boolean,
    hasDndPermission: Boolean,
    hasDeviceAdmin: Boolean,
    hasAccessibility: Boolean,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onToggleYtShorts: (Boolean) -> Unit,
    onToggleYtHomeFeed: (Boolean) -> Unit,
    onToggleYtStudyMode: (Boolean) -> Unit,
    onToggleAdultFilter: (Boolean) -> Unit,
    onToggleBrowserStudyMode: (Boolean) -> Unit,
    onToggleUninstallProtection: (Boolean) -> Unit,
    onToggleSplitScreen: (Boolean) -> Unit,
    onToggleFloatingWindow: (Boolean) -> Unit,
    onStudyHomeAllowedPackagesChanged: (Set<String>) -> Unit,
    onRequestDndPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenServiceHealth: () -> Unit,
    onDelete: () -> Unit,
    onSave: (
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int,
        isStrict: Boolean,
        ringStartAlarm: Boolean,
        blockedPackages: Set<String>,
        alarmToneLabel: String,
        breakMinutes: Int,
        breakCount: Int,
        blockNotifications: Boolean,
        blockHomeScreen: Boolean,
        oneTimeDateKey: String?
    ) -> Unit
) {
    val colors = GemVaultTheme.colors
    val dayChips = listOf(
        ScheduleDayBits.MON to "M",
        ScheduleDayBits.TUE to "T",
        ScheduleDayBits.WED to "W",
        ScheduleDayBits.THU to "T",
        ScheduleDayBits.FRI to "F",
        ScheduleDayBits.SAT to "S",
        ScheduleDayBits.SUN to "S"
    )

    var title by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingSchedule?.title ?: "Study Schedule")
    }
    var selectedEmoji by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingSchedule?.emoji ?: "📚")
    }
    var scheduleType by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingSchedule?.type ?: ScheduleType.RECURRING)
    }
    var startMinute by rememberSaveable(existingSchedule?.id) {
        mutableIntStateOf(existingSchedule?.startMinuteOfDay ?: (18 * 60))
    }
    var endMinute by rememberSaveable(existingSchedule?.id) {
        mutableIntStateOf(existingSchedule?.endMinuteOfDay ?: (20 * 60))
    }
    var daysBitmask by rememberSaveable(existingSchedule?.id) {
        mutableIntStateOf(existingSchedule?.daysOfWeekBitmask ?: ScheduleDayBits.WEEKDAYS)
    }
    var oneTimeDateKey by rememberSaveable(existingSchedule?.id) {
        val existingKey = existingSchedule?.oneTimeDateKey
        val initial = if (!existingKey.isNullOrBlank()) {
            existingKey
        } else {
            defaultOneTimeDateKeyForStart(startMinute)
        }
        mutableStateOf(initial)
    }
    var userPickedOneTimeDate by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(
            existingSchedule?.type == ScheduleType.ONE_TIME &&
                !existingSchedule.oneTimeDateKey.isNullOrBlank()
        )
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var ringStartAlarm by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingSchedule?.ringStartAlarm ?: false)
    }
    var alarmToneLabel by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingExtraPolicy?.alarmToneLabel ?: ScheduleExtraPolicy.DEFAULT_ALARM_TONE)
    }
    var isStrict by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingSchedule?.isStrict ?: false)
    }
    var breakMinutes by rememberSaveable(existingSchedule?.id) {
        mutableIntStateOf(existingExtraPolicy?.breakMinutes ?: ScheduleExtraPolicy.DEFAULT_BREAK_MINUTES)
    }
    var breakCount by rememberSaveable(existingSchedule?.id) {
        mutableIntStateOf(existingExtraPolicy?.breakCount ?: ScheduleExtraPolicy.DEFAULT_BREAK_COUNT)
    }
    var blockNotifications by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(existingExtraPolicy?.blockNotifications ?: false)
    }
    var blockHomeScreen by rememberSaveable(existingSchedule?.id) {
        mutableStateOf(false)
    }
    var blockedPackages by remember(existingSchedule?.id, initialBlockedPackages) {
        mutableStateOf(initialBlockedPackages)
    }

    var showTitleDialog by remember { mutableStateOf(false) }
    var activeTimePicker by remember { mutableStateOf<TimePickerTarget?>(null) }
    var showAlarmPicker by remember { mutableStateOf(false) }
    var showBreaksSheet by remember { mutableStateOf(false) }
    var showBlockedAppsSheet by remember { mutableStateOf(false) }
    var showUltraFocusSheet by remember { mutableStateOf(false) }

    BackHandler(enabled = true) { onDismiss() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
            .navigationBarsPadding()
            .imePadding()
    ) {
            // Top bar: < Back + editable title + pencil icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Back",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showTitleDialog = true }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit schedule title",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (canDelete) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete schedule",
                            tint = colors.textSecondary
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Card 1: From / To + Active days
                GemVaultCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    // From row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(colors.textMuted)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "From",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TimeSelectorPill(
                            minuteOfDay = startMinute,
                            onClick = { activeTimePicker = TimePickerTarget.FROM }
                        )
                    }

                    // Dashed vertical timeline connector between From dot and To circle
                    Canvas(
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .width(2.dp)
                            .height(16.dp)
                    ) {
                        drawLine(
                            color = colors.textMuted.copy(alpha = 0.7f),
                            start = Offset(size.width / 2f, 0f),
                            end = Offset(size.width / 2f, size.height),
                            strokeWidth = 1.4.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        )
                    }

                    // To row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, colors.textMuted, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "To",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TimeSelectorPill(
                            minuteOfDay = endMinute,
                            onClick = { activeTimePicker = TimePickerTarget.TO }
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 16.dp),
                        color = colors.cardBorder
                    )

                    if (scheduleType == ScheduleType.ONE_TIME) {
                        val parsedOneTimeDate = remember(oneTimeDateKey) {
                            runCatching { LocalDate.parse(oneTimeDateKey) }.getOrElse { LocalDate.now() }
                        }
                        val todayDate = remember { LocalDate.now() }
                        val dateLabel = remember(parsedOneTimeDate, todayDate) {
                            val formatted = parsedOneTimeDate.format(
                                DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
                            )
                            when (parsedOneTimeDate) {
                                todayDate -> "Today · $formatted"
                                todayDate.plusDays(1) -> "Tomorrow · $formatted"
                                else -> formatted
                            }
                        }
                        Text(
                            text = "Date",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            onClick = { showDatePicker = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = colors.elevatedSheet,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CalendarMonth,
                                        contentDescription = null,
                                        tint = colors.primaryAccentBright,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = dateLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "Change",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.primaryAccentBright,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Active days",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            dayChips.forEach { (bit, letter) ->
                                val active = (daysBitmask and bit) != 0
                                Surface(
                                    onClick = {
                                        val next = daysBitmask xor bit
                                        if (next != 0) daysBitmask = next
                                    },
                                    modifier = Modifier.size(38.dp),
                                    shape = CircleShape,
                                    color = if (active) {
                                        LeafDayGreen.copy(alpha = 0.20f)
                                    } else {
                                        colors.elevatedSheet
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) LeafDayGreen.copy(alpha = 0.55f) else colors.cardBorder
                                    )
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = letter,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) LeafDayGreen else colors.textMuted,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Card 2: Alarm Reminder
                GemVaultCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Styled reminder thumbnail badge
                        Box(
                            modifier = Modifier
                                .size(width = 42.dp, height = 50.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color(0xFF8A3F20), Color(0xFF3E2614))
                                    )
                                )
                                .border(
                                    1.dp,
                                    Color(0xFFB35D34).copy(alpha = 0.55f),
                                    RoundedCornerShape(10.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Alarm,
                                contentDescription = null,
                                tint = Color(0xFFFFD8BE),
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        ) {
                            Text(
                                text = "Alarm Reminder",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Change",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    textDecoration = TextDecoration.Underline
                                ),
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { showAlarmPicker = true }
                                    .padding(vertical = 2.dp)
                            )
                        }

                        GemVaultSwitch(
                            checked = ringStartAlarm,
                            onCheckedChange = { ringStartAlarm = it }
                        )
                    }
                }

                // Row 4: Side-by-side Blocked apps + Ultra focus cards (no PRO badge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ScheduleBlockedAppsCard(
                        blockedPackages = blockedPackages,
                        onClick = { showBlockedAppsSheet = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(144.dp)
                    )

                    ScheduleUltraFocusCard(
                        isStrict = isStrict,
                        onClick = { showUltraFocusSheet = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(144.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
            }

            // Bottom full-width Save capsule button
            val hasValidTimeRange = startMinute != endMinute
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 10.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!hasValidTimeRange) {
                    Text(
                        text = "Start and end time must be different",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warningAmber,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
                GemVaultPrimaryPillButton(
                    text = "Save",
                    enabled = startMinute != endMinute,
                    onClick = {
                        onSave(
                            title.trim().ifBlank { "Study Schedule" },
                            selectedEmoji,
                            scheduleType,
                            startMinute,
                            endMinute,
                            daysBitmask,
                            isStrict,
                            ringStartAlarm,
                            blockedPackages,
                            alarmToneLabel,
                            breakMinutes,
                            breakCount,
                            blockNotifications,
                            false,
                            if (scheduleType == ScheduleType.ONE_TIME) oneTimeDateKey else null
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
    }

    if (showTitleDialog) {
        val emojiOptions = listOf("📚", "🧠", "📝", "🌙", "⚡", "💻")
        var draftTitle by remember(title) { mutableStateOf(title) }
        var draftEmoji by remember(selectedEmoji) { mutableStateOf(selectedEmoji) }
        AlertDialog(
            onDismissRequest = { showTitleDialog = false },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            title = {
                Text(
                    text = "Schedule Name",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it },
                        placeholder = { Text("Study Schedule") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.primaryAccent,
                            unfocusedBorderColor = colors.cardBorder,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary
                        )
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        emojiOptions.forEach { emoji ->
                            val selected = draftEmoji == emoji
                            Surface(
                                onClick = { draftEmoji = emoji },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.primaryAccent else colors.cardBorder
                                )
                            ) {
                                Text(
                                    text = emoji,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        title = draftTitle.trim().ifBlank { "Study Schedule" }
                        selectedEmoji = draftEmoji
                        showTitleDialog = false
                    }
                ) {
                    Text(
                        text = "Done",
                        color = colors.primaryAccentBright,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showTitleDialog = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        )
    }

    val pickerTarget = activeTimePicker
    if (pickerTarget != null) {
        val currentMin = if (pickerTarget == TimePickerTarget.FROM) startMinute else endMinute
        val timeState = rememberTimePickerState(
            initialHour = (currentMin / 60).coerceIn(0, 23),
            initialMinute = (currentMin % 60).coerceIn(0, 59),
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { activeTimePicker = null },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            title = {
                Text(
                    text = if (pickerTarget == TimePickerTarget.FROM) "Start time" else "End time",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(
                        state = timeState,
                        colors = TimePickerDefaults.colors(
                            clockDialColor = colors.cardSurface,
                            selectorColor = LeafDayGreen,
                            containerColor = colors.elevatedSheet,
                            periodSelectorBorderColor = colors.cardBorder,
                            periodSelectorSelectedContainerColor = colors.segmentedSelectedFill,
                            periodSelectorUnselectedContainerColor = colors.cardSurface,
                            periodSelectorSelectedContentColor = colors.segmentedSelectedText,
                            periodSelectorUnselectedContentColor = colors.textSecondary,
                            timeSelectorSelectedContainerColor = colors.segmentedSelectedFill,
                            timeSelectorUnselectedContainerColor = colors.cardSurface,
                            timeSelectorSelectedContentColor = colors.segmentedSelectedText,
                            timeSelectorUnselectedContentColor = colors.textPrimary
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val picked = timeState.hour * 60 + timeState.minute
                        if (pickerTarget == TimePickerTarget.FROM) {
                            startMinute = picked
                            if (scheduleType == ScheduleType.ONE_TIME && !userPickedOneTimeDate) {
                                oneTimeDateKey = defaultOneTimeDateKeyForStart(picked)
                            }
                        } else {
                            endMinute = picked
                        }
                        activeTimePicker = null
                    }
                ) {
                    Text(
                        text = "Set Time",
                        color = colors.primaryAccentBright,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { activeTimePicker = null }) {
                    Text(
                        text = "Cancel",
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        )
    }

    if (showAlarmPicker) {
        val alarmTones = listOf(
            "Morning Chime" to "High-priority schedule notification",
            "Gentle Bell" to "Soft chime when focus block begins",
            "Silent Banner" to "Notification only without sound"
        )
        GemVaultModalBottomSheet(onDismissRequest = { showAlarmPicker = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Alarm Reminder",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                alarmTones.forEach { (tone, desc) ->
                    val selected = alarmToneLabel == tone && ringStartAlarm
                    Surface(
                        onClick = {
                            alarmToneLabel = tone
                            ringStartAlarm = true
                            showAlarmPicker = false
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primaryAccent else colors.cardBorder
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = if (selected) colors.segmentedSelectedText else colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tone,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) colors.segmentedSelectedText else colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.segmentedSelectedText
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBreaksSheet) {
        BreaksSelectorSheet(
            initialBreakMinutes = breakMinutes,
            initialBreakCount = breakCount,
            onConfirm = { mins, count ->
                breakMinutes = mins
                breakCount = count
                showBreaksSheet = false
            },
            onDismiss = { showBreaksSheet = false }
        )
    }

    if (showBlockedAppsSheet) {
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
            onToggleYtStudyMode = onToggleYtStudyMode,
            onToggleAdultFilter = onToggleAdultFilter,
            onToggleBrowserStudyMode = onToggleBrowserStudyMode,
            onSelectionChanged = { updated -> blockedPackages = updated },
            onDismiss = { showBlockedAppsSheet = false }
        )
    }

    if (showUltraFocusSheet) {
        val ytBlockedInSchedule = com.example.gemvault.ShortsDetectionRules.YOUTUBE_PACKAGE in blockedPackages
        var ultraConfig by remember(
            isStrict,
            ytStudyModeEnabled,
            uninstallProtectionEnabled,
            blockNotifications,
            blockHomeScreen,
            hasDeviceAdmin,
            ytBlockedInSchedule
        ) {
            mutableStateOf(
                UltraFocusConfig(
                    strictMode = isStrict,
                    youtubeStudyMode = ytStudyModeEnabled && !ytBlockedInSchedule,
                    uninstallProtection = (uninstallProtectionEnabled && hasDeviceAdmin) || isStrict,
                    blockNotifications = blockNotifications,
                    blockHomeScreen = blockHomeScreen
                )
            )
        }
        UltraFocusSheet(
            config = ultraConfig,
            hasDndPermission = hasDndPermission,
            hasDeviceAdmin = hasDeviceAdmin,
            hasAccessibility = hasAccessibility,
            blockedPackages = blockedPackages,
            installedApps = installedApps,
            studyHomeAllowedPackages = studyHomeAllowedPackages,
            onStudyHomeAllowedPackagesChanged = onStudyHomeAllowedPackagesChanged,
            onUnblockYoutubeComplete = {
                val ytPkg = com.example.gemvault.ShortsDetectionRules.YOUTUBE_PACKAGE
                if (ytPkg in blockedPackages) {
                    blockedPackages = blockedPackages - ytPkg
                }
            },
            blockSplitScreen = blockSplitScreen,
            blockFloatingWindow = blockFloatingWindow,
            scheduleType = scheduleType,
            onScheduleTypeChange = { nextType ->
                scheduleType = nextType
                if (nextType == ScheduleType.ONE_TIME && !userPickedOneTimeDate) {
                    oneTimeDateKey = defaultOneTimeDateKeyForStart(startMinute)
                }
            },
            onBlockSplitScreenChange = onToggleSplitScreen,
            onBlockFloatingWindowChange = onToggleFloatingWindow,
            onToggleYtStudyMode = onToggleYtStudyMode,
            onToggleUninstallProtectionPref = onToggleUninstallProtection,
            onRequestDndPermission = onRequestDndPermission,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestAccessibility = onRequestAccessibility,
            onConfigChange = { next ->
                ultraConfig = next.copy(blockHomeScreen = false)
                isStrict = next.strictMode
                blockNotifications = next.blockNotifications
                blockHomeScreen = false
            },
            onOpenServiceHealth = {
                showUltraFocusSheet = false
                onDismiss()
                onOpenServiceHealth()
            },
            uninstallProtectionPrefEnabled = uninstallProtectionEnabled,
            primaryButtonLabel = "Apply",
            onStartFocusNow = { showUltraFocusSheet = false },
            onDismiss = { showUltraFocusSheet = false }
        )
    }

    if (showDatePicker) {
        val today = remember { LocalDate.now() }
        val todayUtcMillis = remember(today) {
            today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val initialDate = remember(oneTimeDateKey) {
            runCatching { LocalDate.parse(oneTimeDateKey) }.getOrElse { today }
        }
        val initialMillis = remember(initialDate) {
            initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialMillis,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    return utcTimeMillis >= todayUtcMillis
                }
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            colors = DatePickerDefaults.colors(containerColor = colors.elevatedSheet),
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            oneTimeDateKey = picked.toString()
                            userPickedOneTimeDate = true
                        }
                        showDatePicker = false
                    }
                ) {
                    Text(
                        text = "OK",
                        color = colors.primaryAccentBright,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.textSecondary
                    )
                }
            }
        ) {
            DatePicker(
                state = datePickerState,
                colors = DatePickerDefaults.colors(
                    containerColor = colors.elevatedSheet,
                    titleContentColor = colors.textPrimary,
                    headlineContentColor = colors.textPrimary,
                    weekdayContentColor = colors.textSecondary,
                    subheadContentColor = colors.textSecondary,
                    yearContentColor = colors.textPrimary,
                    currentYearContentColor = colors.primaryAccentBright,
                    selectedYearContentColor = colors.segmentedSelectedText,
                    selectedYearContainerColor = colors.segmentedSelectedFill,
                    dayContentColor = colors.textPrimary,
                    disabledDayContentColor = colors.textMuted,
                    selectedDayContentColor = colors.segmentedSelectedText,
                    selectedDayContainerColor = colors.segmentedSelectedFill,
                    todayContentColor = colors.primaryAccentBright,
                    todayDateBorderColor = colors.primaryAccent
                )
            )
        }
    }
}

private fun defaultOneTimeDateKeyForStart(startMinuteOfDay: Int): String {
    val nowDt = LocalDateTime.now()
    val nowMin = nowDt.hour * 60 + nowDt.minute
    val targetDate = if (startMinuteOfDay <= nowMin) {
        nowDt.toLocalDate().plusDays(1)
    } else {
        nowDt.toLocalDate()
    }
    return targetDate.toString()
}

@Composable
private fun TimeSelectorPill(
    minuteOfDay: Int,
    onClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(100.dp),
        color = colors.elevatedSheet,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatMinuteOfDayAmPm(minuteOfDay),
                style = GemVaultNumericStyles.BadgeCount,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Select time",
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ScheduleBlockedAppsCard(
    blockedPackages: Set<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    val shape = RoundedCornerShape(18.dp)
    val previewPackages = remember(blockedPackages) {
        blockedPackages.sorted().take(3)
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.elevatedSheet, colors.cardSurface)
                )
            )
            .border(1.dp, colors.cardBorder, shape)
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
                    color = colors.segmentedSelectedFill,
                    border = BorderStroke(1.dp, colors.primaryAccent.copy(alpha = 0.55f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = colors.primaryAccentBright,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))

                if (previewPackages.isEmpty()) {
                    Surface(
                        modifier = Modifier.size(28.dp),
                        shape = CircleShape,
                        color = colors.segmentedSelectedFill.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = colors.primaryAccentBright,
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
                                    .border(1.dp, colors.cardSurface, CircleShape)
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
                    color = colors.segmentedSelectedFill
                ) {
                    Text(
                        text = if (blockedPackages.size == 1) "1 app" else "${blockedPackages.size} apps",
                        style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 11.sp),
                        color = colors.segmentedSelectedText,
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
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ScheduleUltraFocusCard(
    isStrict: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.elevatedSheet, colors.cardSurface)
                )
            )
            .border(1.dp, colors.cardBorder, shape)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(modifier = Modifier.width(68.dp).height(34.dp)) {
                    Surface(
                        modifier = Modifier
                            .offset(x = 22.dp, y = 3.dp)
                            .size(28.dp),
                        shape = CircleShape,
                        color = colors.segmentedSelectedFill.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = colors.primaryAccentBright,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.size(32.dp),
                        shape = CircleShape,
                        color = colors.segmentedSelectedFill,
                        border = BorderStroke(1.dp, colors.primaryAccent.copy(alpha = 0.55f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = colors.primaryAccentBright,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column {
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = colors.segmentedSelectedFill
                ) {
                    Text(
                        text = if (isStrict) "Strict ON" else "Ready",
                        style = GemVaultNumericStyles.BadgeCount.copy(fontSize = 11.sp),
                        color = colors.segmentedSelectedText,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Ultra focus",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Achieve non stop focus",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BreaksSelectorSheet(
    initialBreakMinutes: Int,
    initialBreakCount: Int,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    var mins by rememberSaveable(initialBreakMinutes) { mutableIntStateOf(initialBreakMinutes) }
    var count by rememberSaveable(initialBreakCount) { mutableIntStateOf(initialBreakCount) }
    val minuteChoices = listOf(3, 5, 10, 15)

    GemVaultModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Schedule Breaks",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = "BREAK DURATION",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                minuteChoices.forEach { preset ->
                    val selected = mins == preset
                    Surface(
                        onClick = { mins = preset },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(100.dp),
                        color = if (selected) colors.segmentedSelectedFill else colors.cardSurface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primaryAccent else colors.cardBorder
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$preset min",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Breaks allowed",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        onClick = { count = (count - 1).coerceAtLeast(0) },
                        shape = CircleShape,
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease breaks", tint = colors.textPrimary)
                        }
                    }
                    Text(
                        text = "$count",
                        style = GemVaultNumericStyles.CardStat,
                        color = colors.primaryAccentBright,
                        maxLines = 1,
                        softWrap = false
                    )
                    Surface(
                        onClick = { count = (count + 1).coerceAtMost(8) },
                        shape = CircleShape,
                        color = colors.actionCircleFill,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Add, contentDescription = "Increase breaks", tint = colors.actionCircleIcon)
                        }
                    }
                }
            }

            GemVaultPrimaryPillButton(
                text = "Apply",
                onClick = { onConfirm(mins, count) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
