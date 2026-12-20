package com.example.gemvault.ui.focus

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.theme.GemVaultPrimaryPillButton
import com.example.gemvault.ui.theme.GemVaultSegmentedPillRow
import com.example.gemvault.ui.theme.GemVaultTheme
import kotlinx.coroutines.delay
import java.util.Locale

private val LeafGreenTrack = Color(0xFF7ED957)
private val LeafGreenThumb = Color(0xFF0E2609)
private val PinkBadgeBg = Color(0xFF3A1A2D)
private val PinkBadgeHeart = Color(0xFFEC4899)
private val PinkBadgeText = Color(0xFFFBCFE8)

private enum class PendingUltraPermission {
    DEVICE_ADMIN_UNINSTALL,
    DEVICE_ADMIN_STRICT,
    DND_NOTIFICATIONS,
    ACCESSIBILITY_HOME,
    ACCESSIBILITY_YT,
    ACCESSIBILITY_SPLIT_SCREEN,
    ACCESSIBILITY_FLOATING_WINDOW
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UltraFocusSheet(
    config: UltraFocusConfig,
    hasDndPermission: Boolean,
    hasDeviceAdmin: Boolean,
    hasAccessibility: Boolean,
    blockedPackages: Set<String> = emptySet(),
    installedApps: List<InstalledAppItem> = emptyList(),
    studyHomeAllowedPackages: Set<String> = emptySet(),
    onStudyHomeAllowedPackagesChanged: (Set<String>) -> Unit = {},
    onUnblockYoutubeComplete: () -> Unit = {},
    blockSplitScreen: Boolean = false,
    blockFloatingWindow: Boolean = false,
    scheduleType: ScheduleType? = null,
    onScheduleTypeChange: ((ScheduleType) -> Unit)? = null,
    onBlockSplitScreenChange: (Boolean) -> Unit = {},
    onBlockFloatingWindowChange: (Boolean) -> Unit = {},
    onToggleYtStudyMode: (Boolean) -> Unit = {},
    onToggleUninstallProtectionPref: (Boolean) -> Unit = {},
    onRequestDndPermission: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onRequestAccessibility: () -> Unit = {},
    onConfigChange: (UltraFocusConfig) -> Unit,
    onOpenServiceHealth: () -> Unit,
    lockStrictModeOff: Boolean = false,
    isStopwatchMode: Boolean = false,
    uninstallProtectionPrefEnabled: Boolean = false,
    primaryButtonLabel: String = "Start Focus Now",
    onStartFocusNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showStrictWarningDialog by remember { mutableStateOf(false) }
    var showSelectStudyAppsSheet by remember { mutableStateOf(false) }
    var pendingPermission by rememberSaveable { mutableStateOf<PendingUltraPermission?>(null) }
    var pendingAddYoutubeStudyApp by rememberSaveable { mutableStateOf(false) }
    var resumeTrigger by remember { mutableIntStateOf(0) }

    val isYoutubeCompletelyBlocked = ShortsDetectionRules.YOUTUBE_PACKAGE in blockedPackages && !config.blockHomeScreen
    val effectiveYoutubeStudyMode = if (isYoutubeCompletelyBlocked) false else config.youtubeStudyMode
    val effectiveStrictMode = !isStopwatchMode && config.strictMode
    val effectiveUninstallProtection = config.uninstallProtection || effectiveStrictMode
    val uninstallLockedByStrict = effectiveStrictMode
    val studyHomeLockedByStrict = lockStrictModeOff && effectiveStrictMode && config.blockHomeScreen
    val studyAppsReadOnly = lockStrictModeOff && effectiveStrictMode
    val ytLockedByStrict = lockStrictModeOff && effectiveStrictMode
    val multiWindowLockedByStrict = lockStrictModeOff && effectiveStrictMode
    val canEnableYoutubeInStudyApps = !ytLockedByStrict && (!isYoutubeCompletelyBlocked || !lockStrictModeOff)

    val latestConfig by rememberUpdatedState(config)
    val latestStudyHomeAllowedPackages by rememberUpdatedState(studyHomeAllowedPackages)
    val latestIsYoutubeCompletelyBlocked by rememberUpdatedState(isYoutubeCompletelyBlocked)
    val latestHasDeviceAdmin by rememberUpdatedState(hasDeviceAdmin)
    val latestHasDndPermission by rememberUpdatedState(hasDndPermission)
    val latestHasAccessibility by rememberUpdatedState(hasAccessibility)
    val latestOnConfigChange by rememberUpdatedState(onConfigChange)
    val latestOnStudyHomeAllowedPackagesChanged by rememberUpdatedState(onStudyHomeAllowedPackagesChanged)
    val latestOnUnblockYoutubeComplete by rememberUpdatedState(onUnblockYoutubeComplete)
    val latestOnToggleYtStudyMode by rememberUpdatedState(onToggleYtStudyMode)
    val latestOnToggleUninstallProtectionPref by rememberUpdatedState(onToggleUninstallProtectionPref)
    val latestOnBlockSplitScreenChange by rememberUpdatedState(onBlockSplitScreenChange)
    val latestOnBlockFloatingWindowChange by rememberUpdatedState(onBlockFloatingWindowChange)
    val latestOnRequestAccessibility by rememberUpdatedState(onRequestAccessibility)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumeTrigger) {
        val pending = pendingPermission
        if (resumeTrigger > 0 && pending != null) {
            delay(250L)
            val stillUngranted = when (pending) {
                PendingUltraPermission.DEVICE_ADMIN_UNINSTALL,
                PendingUltraPermission.DEVICE_ADMIN_STRICT -> !latestHasDeviceAdmin
                PendingUltraPermission.DND_NOTIFICATIONS -> !latestHasDndPermission
                PendingUltraPermission.ACCESSIBILITY_HOME,
                PendingUltraPermission.ACCESSIBILITY_YT,
                PendingUltraPermission.ACCESSIBILITY_SPLIT_SCREEN,
                PendingUltraPermission.ACCESSIBILITY_FLOATING_WINDOW -> !latestHasAccessibility
            }
            if (stillUngranted && pendingPermission == pending) {
                pendingPermission = null
                pendingAddYoutubeStudyApp = false
            }
        }
    }

    val effectiveStudyHomeCount = if (effectiveYoutubeStudyMode) {
        (studyHomeAllowedPackages + ShortsDetectionRules.YOUTUBE_PACKAGE).size
    } else {
        studyHomeAllowedPackages.size
    }

    // Automatically activate the requested toggle once its system permission returns granted
    LaunchedEffect(hasDeviceAdmin, pendingPermission) {
        if (hasDeviceAdmin && pendingPermission == PendingUltraPermission.DEVICE_ADMIN_UNINSTALL) {
            pendingPermission = null
            latestOnToggleUninstallProtectionPref(true)
            latestOnConfigChange(latestConfig.copy(uninstallProtection = true))
        } else if (hasDeviceAdmin && pendingPermission == PendingUltraPermission.DEVICE_ADMIN_STRICT) {
            pendingPermission = null
            latestOnConfigChange(
                latestConfig.copy(
                    strictMode = true,
                    uninstallProtection = true
                )
            )
            if (lockStrictModeOff && !latestHasAccessibility) {
                latestOnRequestAccessibility()
            }
        }
    }
    LaunchedEffect(hasDndPermission, pendingPermission) {
        if (hasDndPermission && pendingPermission == PendingUltraPermission.DND_NOTIFICATIONS) {
            pendingPermission = null
            latestOnConfigChange(latestConfig.copy(blockNotifications = true))
        }
    }
    LaunchedEffect(hasAccessibility, pendingPermission) {
        if (!hasAccessibility) return@LaunchedEffect
        when (pendingPermission) {
            PendingUltraPermission.ACCESSIBILITY_HOME -> {
                pendingPermission = null
                latestOnConfigChange(latestConfig.copy(blockHomeScreen = true))
            }
            PendingUltraPermission.ACCESSIBILITY_YT -> {
                pendingPermission = null
                val currentCfg = latestConfig
                val currentStudyPkgs = latestStudyHomeAllowedPackages
                val shouldAddYtToStudyApps = pendingAddYoutubeStudyApp || currentCfg.blockHomeScreen
                pendingAddYoutubeStudyApp = false
                if (!latestIsYoutubeCompletelyBlocked) {
                    if (currentCfg.blockHomeScreen) {
                        latestOnUnblockYoutubeComplete()
                    }
                    if (shouldAddYtToStudyApps &&
                        ShortsDetectionRules.YOUTUBE_PACKAGE !in currentStudyPkgs
                    ) {
                        latestOnStudyHomeAllowedPackagesChanged(
                            currentStudyPkgs + ShortsDetectionRules.YOUTUBE_PACKAGE
                        )
                    }
                    latestOnToggleYtStudyMode(true)
                    latestOnConfigChange(currentCfg.copy(youtubeStudyMode = true))
                }
            }
            PendingUltraPermission.ACCESSIBILITY_SPLIT_SCREEN -> {
                pendingPermission = null
                latestOnBlockSplitScreenChange(true)
            }
            PendingUltraPermission.ACCESSIBILITY_FLOATING_WINDOW -> {
                pendingPermission = null
                latestOnBlockFloatingWindowChange(true)
            }
            else -> Unit
        }
    }
    LaunchedEffect(isYoutubeCompletelyBlocked, config.youtubeStudyMode) {
        if (isYoutubeCompletelyBlocked && config.youtubeStudyMode) {
            onToggleYtStudyMode(false)
            onConfigChange(config.copy(youtubeStudyMode = false))
        }
    }
    LaunchedEffect(isStopwatchMode, config.strictMode, config.uninstallProtection) {
        if (isStopwatchMode && config.strictMode) {
            onConfigChange(
                config.copy(
                    strictMode = false,
                    uninstallProtection = hasDeviceAdmin && uninstallProtectionPrefEnabled
                )
            )
        } else if (!isStopwatchMode && config.strictMode && !config.uninstallProtection) {
            onConfigChange(config.copy(uninstallProtection = true))
        }
    }

    val needsPermissionReview = !hasAccessibility ||
        ((effectiveStrictMode || effectiveUninstallProtection) && !hasDeviceAdmin) ||
        (config.blockNotifications && !hasDndPermission)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Ultra Focus Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
            )

            if (scheduleType != null && onScheduleTypeChange != null) {
                val typeChoices = listOf(
                    ScheduleType.RECURRING to "Recurring",
                    ScheduleType.NIGHT_MODE to "Night Mode",
                    ScheduleType.ONE_TIME to "One-Time"
                )
                val selectedIdx = typeChoices.indexOfFirst { it.first == scheduleType }.coerceAtLeast(0)
                var draftTypeIdx by remember(scheduleType) { mutableIntStateOf(selectedIdx) }
                GemVaultSegmentedPillRow(
                    options = typeChoices.map { it.second },
                    selectedIndex = draftTypeIdx,
                    onSelected = { idx ->
                        draftTypeIdx = idx
                        onScheduleTypeChange(typeChoices[idx].first)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 1. Strict mode card
            val strictLockedOnMidSession = lockStrictModeOff && effectiveStrictMode
            UltraFocusRowCard(
                icon = Icons.Rounded.Bolt,
                title = "Strict mode",
                subtitle = when {
                    isStopwatchMode -> "Not available in Stopwatch mode (requires a timed session)"
                    strictLockedOnMidSession -> "Locked until session timer finishes"
                    else -> "You cannot quit till timer ends"
                },
                checked = effectiveStrictMode,
                enabled = !strictLockedOnMidSession && !isStopwatchMode,
                onCheckedChange = { enable ->
                    if (isStopwatchMode) return@UltraFocusRowCard
                    if (enable) {
                        showStrictWarningDialog = true
                    } else if (!strictLockedOnMidSession) {
                        onConfigChange(
                            config.copy(
                                strictMode = false,
                                uninstallProtection = hasDeviceAdmin && uninstallProtectionPrefEnabled
                            )
                        )
                    }
                },
                extraContent = {
                    AnimatedVisibility(visible = effectiveStrictMode) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = colors.warningAmber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = colors.warningAmber,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Session cannot be cancelled or paused until the timer finishes.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.warningAmber
                                )
                            }
                        }
                    }
                }
            )

            // 2. YouTube Study Mode card with magenta/pink "Students' favorite feature" badge
            UltraFocusRowCard(
                icon = Icons.Rounded.SmartDisplay,
                title = "YouTube Study Mode",
                subtitle = when {
                    ytLockedByStrict -> "Locked while Strict mode is active"
                    isYoutubeCompletelyBlocked -> "Unavailable while YouTube is completely blocked"
                    else -> null
                },
                checked = effectiveYoutubeStudyMode,
                enabled = !isYoutubeCompletelyBlocked && !ytLockedByStrict,
                onCheckedChange = { enable ->
                    if (isYoutubeCompletelyBlocked || ytLockedByStrict) return@UltraFocusRowCard
                    if (enable && !hasAccessibility) {
                        pendingAddYoutubeStudyApp = false
                        pendingPermission = PendingUltraPermission.ACCESSIBILITY_YT
                        onRequestAccessibility()
                    } else {
                        if (enable && config.blockHomeScreen) {
                            onUnblockYoutubeComplete()
                            if (ShortsDetectionRules.YOUTUBE_PACKAGE !in studyHomeAllowedPackages) {
                                onStudyHomeAllowedPackagesChanged(
                                    studyHomeAllowedPackages + ShortsDetectionRules.YOUTUBE_PACKAGE
                                )
                            }
                        }
                        onToggleYtStudyMode(enable)
                        onConfigChange(config.copy(youtubeStudyMode = enable))
                        if (!enable && ShortsDetectionRules.YOUTUBE_PACKAGE in studyHomeAllowedPackages) {
                            onStudyHomeAllowedPackagesChanged(
                                studyHomeAllowedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE
                            )
                        }
                    }
                },
                badgeContent = {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = PinkBadgeBg,
                        border = BorderStroke(1.dp, PinkBadgeHeart.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = PinkBadgeHeart,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Students' favorite feature",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = PinkBadgeText,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Blocks Shorts, home recommendations & distracting feeds while allowing approved educational channels.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            )

            // 3. Uninstall Protection card
            UltraFocusRowCard(
                icon = Icons.Rounded.DeleteOutline,
                title = "Uninstall Protection",
                subtitle = if (uninstallLockedByStrict) {
                    "Locked ON while Strict mode is active"
                } else {
                    "Cannot uninstall GemVault app"
                },
                checked = effectiveUninstallProtection,
                enabled = !uninstallLockedByStrict,
                onCheckedChange = { enable ->
                    if (uninstallLockedByStrict) return@UltraFocusRowCard
                    if (enable && !hasDeviceAdmin) {
                        pendingPermission = PendingUltraPermission.DEVICE_ADMIN_UNINSTALL
                        onRequestDeviceAdmin()
                    } else {
                        onToggleUninstallProtectionPref(enable)
                        onConfigChange(config.copy(uninstallProtection = enable))
                    }
                }
            )

            // 4. Block Notifications card
            UltraFocusRowCard(
                icon = Icons.Rounded.NotificationsOff,
                title = "Block Notifications",
                subtitle = "Block notifications from apps",
                checked = config.blockNotifications,
                onCheckedChange = { enable ->
                    if (enable && !hasDndPermission) {
                        pendingPermission = PendingUltraPermission.DND_NOTIFICATIONS
                        onRequestDndPermission()
                    } else {
                        onConfigChange(config.copy(blockNotifications = enable))
                    }
                }
            )

            // 5. Minimalist Study Home card + Allowed Study Apps + Split screen & Floating window sub-protections
            if (scheduleType == null) {
                UltraFocusRowCard(
                    icon = Icons.Rounded.Home,
                    title = "Minimalist Study Home",
                    subtitle = if (studyHomeLockedByStrict) {
                        "Locked ON while Strict mode is active"
                    } else {
                        "Replaces home screen with only your allowed study apps until timer ends"
                    },
                    checked = config.blockHomeScreen,
                    enabled = !studyHomeLockedByStrict,
                    onCheckedChange = { enable ->
                        if (studyHomeLockedByStrict) return@UltraFocusRowCard
                        if (enable && !hasAccessibility) {
                            pendingPermission = PendingUltraPermission.ACCESSIBILITY_HOME
                            onRequestAccessibility()
                        } else {
                            onConfigChange(config.copy(blockHomeScreen = enable))
                        }
                    },
                    extraContent = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.7f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSelectStudyAppsSheet = true }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Apps,
                                    contentDescription = null,
                                    tint = if (config.blockHomeScreen) LeafGreenTrack else colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    text = "Allowed Study Apps",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )
                                Text(
                                    text = "$effectiveStudyHomeCount ${if (effectiveStudyHomeCount == 1) "app" else "apps"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (config.blockHomeScreen) LeafGreenTrack else colors.textSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "Configure allowed study apps",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.7f))
                            UltraFocusSubProtectionRow(
                                icon = Icons.Rounded.Splitscreen,
                                label = "Block split screen",
                                checked = if (multiWindowLockedByStrict) true else blockSplitScreen,
                                enabled = !multiWindowLockedByStrict,
                                onCheckedChange = { enable ->
                                    if (enable && !hasAccessibility) {
                                        pendingPermission = PendingUltraPermission.ACCESSIBILITY_SPLIT_SCREEN
                                        onRequestAccessibility()
                                    } else {
                                        onBlockSplitScreenChange(enable)
                                    }
                                }
                            )
                            UltraFocusSubProtectionRow(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                label = "Block floating window",
                                checked = if (multiWindowLockedByStrict) true else blockFloatingWindow,
                                enabled = !multiWindowLockedByStrict,
                                onCheckedChange = { enable ->
                                    if (enable && !hasAccessibility) {
                                        pendingPermission = PendingUltraPermission.ACCESSIBILITY_FLOATING_WINDOW
                                        onRequestAccessibility()
                                    } else {
                                        onBlockFloatingWindowChange(enable)
                                    }
                                }
                            )
                        }
                    }
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        UltraFocusSubProtectionRow(
                            icon = Icons.Rounded.Splitscreen,
                            label = "Block split screen",
                            checked = if (multiWindowLockedByStrict) true else blockSplitScreen,
                            enabled = !multiWindowLockedByStrict,
                            onCheckedChange = { enable ->
                                if (enable && !hasAccessibility) {
                                    pendingPermission = PendingUltraPermission.ACCESSIBILITY_SPLIT_SCREEN
                                    onRequestAccessibility()
                                } else {
                                    onBlockSplitScreenChange(enable)
                                }
                            }
                        )
                        UltraFocusSubProtectionRow(
                            icon = Icons.Rounded.PictureInPictureAlt,
                            label = "Block floating window",
                            checked = if (multiWindowLockedByStrict) true else blockFloatingWindow,
                            enabled = !multiWindowLockedByStrict,
                            onCheckedChange = { enable ->
                                if (enable && !hasAccessibility) {
                                    pendingPermission = PendingUltraPermission.ACCESSIBILITY_FLOATING_WINDOW
                                    onRequestAccessibility()
                                } else {
                                    onBlockFloatingWindowChange(enable)
                                }
                            }
                        )
                    }
                }
            }

            if (needsPermissionReview) {
                Surface(
                    onClick = onOpenServiceHealth,
                    shape = RoundedCornerShape(16.dp),
                    color = colors.warningAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = colors.warningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Text(
                                text = "Some shields need activation",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Review Accessibility, Device Admin, or DND in Service Health",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open Service Health",
                            tint = colors.warningAmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            GemVaultPrimaryPillButton(
                text = primaryButtonLabel,
                leadingIcon = if (scheduleType == null) Icons.Rounded.Bolt else null,
                onClick = onStartFocusNow,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showStrictWarningDialog) {
        AlertDialog(
            onDismissRequest = { showStrictWarningDialog = false },
            containerColor = colors.elevatedSheet,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = "Enable Strict mode?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Once active, this session cannot be cancelled, snoozed, or paused until the timer finishes."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStrictWarningDialog = false
                        if (lockStrictModeOff && !hasDeviceAdmin) {
                            pendingPermission = PendingUltraPermission.DEVICE_ADMIN_STRICT
                            onRequestDeviceAdmin()
                        } else {
                            onConfigChange(
                                config.copy(
                                    strictMode = true,
                                    uninstallProtection = true
                                )
                            )
                            if (lockStrictModeOff && !hasAccessibility) {
                                onRequestAccessibility()
                            }
                        }
                    }
                ) {
                    Text(
                        text = "Enable Strict mode",
                        color = LeafGreenTrack,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showStrictWarningDialog = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        )
    }

    if (showSelectStudyAppsSheet) {
        SelectStudyAppsSheet(
            installedApps = installedApps,
            allowedPackages = studyHomeAllowedPackages,
            youtubeStudyMode = effectiveYoutubeStudyMode,
            readOnly = studyAppsReadOnly,
            youtubeToggleEnabled = canEnableYoutubeInStudyApps,
            onAllowedPackagesChanged = onStudyHomeAllowedPackagesChanged,
            onEnableYoutubeStudyMode = {
                if (!canEnableYoutubeInStudyApps) return@SelectStudyAppsSheet
                onUnblockYoutubeComplete()
                if (!hasAccessibility) {
                    pendingAddYoutubeStudyApp = true
                    pendingPermission = PendingUltraPermission.ACCESSIBILITY_YT
                    onRequestAccessibility()
                } else {
                    onStudyHomeAllowedPackagesChanged(
                        studyHomeAllowedPackages + ShortsDetectionRules.YOUTUBE_PACKAGE
                    )
                    onToggleYtStudyMode(true)
                    onConfigChange(config.copy(youtubeStudyMode = true))
                }
            },
            onDisableYoutubeStudyMode = {
                onToggleYtStudyMode(false)
                onConfigChange(config.copy(youtubeStudyMode = false))
            },
            onDismiss = { showSelectStudyAppsSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectStudyAppsSheet(
    installedApps: List<InstalledAppItem>,
    allowedPackages: Set<String>,
    youtubeStudyMode: Boolean,
    readOnly: Boolean,
    youtubeToggleEnabled: Boolean = true,
    onAllowedPackagesChanged: (Set<String>) -> Unit,
    onEnableYoutubeStudyMode: () -> Unit,
    onDisableYoutubeStudyMode: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val q = searchQuery.trim().lowercase(Locale.ROOT)
    val ownPkg = context.packageName

    val candidateApps = remember(installedApps, ownPkg) {
        val seen = LinkedHashSet<String>()
        buildList {
            installedApps.forEach { app ->
                val pkg = app.packageName
                if (pkg == ownPkg) return@forEach
                if (AppCategoryClassifier.isAlwaysAllowed(pkg, null)) return@forEach
                if (seen.add(pkg)) add(app)
            }
        }
    }

    val studyEssentials = remember(candidateApps, q) {
        candidateApps
            .filter { app ->
                val pkg = app.packageName
                val isEssential = AppCategoryClassifier.isStudyEssentialPackage(pkg) ||
                    pkg == ShortsDetectionRules.YOUTUBE_PACKAGE
                val displayName = if (pkg == ShortsDetectionRules.YOUTUBE_PACKAGE) {
                    "YouTube (Study Mode)"
                } else {
                    app.label
                }
                isEssential && (
                    q.isEmpty() ||
                        displayName.lowercase(Locale.ROOT).contains(q) ||
                        pkg.lowercase(Locale.ROOT).contains(q)
                    )
            }
            .sortedBy {
                if (it.packageName == ShortsDetectionRules.YOUTUBE_PACKAGE) "youtube"
                else it.label.lowercase(Locale.ROOT)
            }
    }

    val otherApps = remember(candidateApps, q) {
        candidateApps
            .filter { app ->
                val pkg = app.packageName
                val isEssential = AppCategoryClassifier.isStudyEssentialPackage(pkg) ||
                    pkg == ShortsDetectionRules.YOUTUBE_PACKAGE
                !isEssential && (
                    q.isEmpty() ||
                        app.label.lowercase(Locale.ROOT).contains(q) ||
                        pkg.lowercase(Locale.ROOT).contains(q)
                    )
            }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(colors.textMuted.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Allowed Study Apps",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            if (readOnly) {
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.warningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = colors.warningAmber,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Read-only while Strict mode is active mid-session",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warningAmber
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "Search installed apps",
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.cardSurface,
                    unfocusedContainerColor = colors.cardSurface,
                    focusedBorderColor = LeafGreenTrack.copy(alpha = 0.7f),
                    unfocusedBorderColor = colors.cardBorder,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                )
            )

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (studyEssentials.isNotEmpty()) {
                    item(key = "header_study_essentials") {
                        Text(
                            text = "STUDY ESSENTIALS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = LeafGreenTrack,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                    item(key = "card_study_essentials") {
                        StudyAppsSectionCard(
                            apps = studyEssentials,
                            allowedPackages = allowedPackages,
                            youtubeStudyMode = youtubeStudyMode,
                            readOnly = readOnly,
                            youtubeToggleEnabled = youtubeToggleEnabled,
                            onToggleApp = { pkg, enable ->
                                if (pkg == ShortsDetectionRules.YOUTUBE_PACKAGE) {
                                    if (enable) {
                                        if (youtubeToggleEnabled) {
                                            onEnableYoutubeStudyMode()
                                        }
                                    } else {
                                        onAllowedPackagesChanged(allowedPackages - pkg)
                                        onDisableYoutubeStudyMode()
                                    }
                                } else {
                                    val next = if (enable) allowedPackages + pkg else allowedPackages - pkg
                                    onAllowedPackagesChanged(next)
                                }
                            }
                        )
                    }
                }

                if (otherApps.isNotEmpty()) {
                    item(key = "header_other_apps") {
                        Text(
                            text = "ALL INSTALLED APPS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    item(key = "card_other_apps") {
                        StudyAppsSectionCard(
                            apps = otherApps,
                            allowedPackages = allowedPackages,
                            youtubeStudyMode = youtubeStudyMode,
                            readOnly = readOnly,
                            onToggleApp = { pkg, enable ->
                                val next = if (enable) allowedPackages + pkg else allowedPackages - pkg
                                onAllowedPackagesChanged(next)
                            }
                        )
                    }
                }

                if (studyEssentials.isEmpty() && otherApps.isEmpty()) {
                    item(key = "empty_study_search") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = "No matching installed apps",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyAppsSectionCard(
    apps: List<InstalledAppItem>,
    allowedPackages: Set<String>,
    youtubeStudyMode: Boolean,
    readOnly: Boolean,
    youtubeToggleEnabled: Boolean = true,
    onToggleApp: (String, Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            apps.forEachIndexed { index, app ->
                val isYouTube = app.packageName == ShortsDetectionRules.YOUTUBE_PACKAGE
                val isChecked = if (isYouTube) {
                    (app.packageName in allowedPackages) || youtubeStudyMode
                } else {
                    app.packageName in allowedPackages
                }
                val rowEnabled = !readOnly && (!isYouTube || isChecked || youtubeToggleEnabled)
                val titleText = if (isYouTube) "YouTube (Study Mode)" else app.label
                val subtitleText = when {
                    isYouTube && isChecked ->
                        "YouTube opens in Study Mode (Shorts & non-approved channels blocked)"
                    isYouTube && !youtubeToggleEnabled ->
                        "Unavailable while YouTube is completely blocked"
                    else -> null
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = rowEnabled) { onToggleApp(app.packageName, !isChecked) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIconBadge(
                        packageName = app.packageName,
                        fallbackLabel = app.label,
                        size = 38.dp
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (subtitleText != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isChecked) LeafGreenTrack else colors.textSecondary
                            )
                        }
                    }
                    UltraLeafGreenSwitch(
                        checked = isChecked,
                        enabled = rowEnabled,
                        onCheckedChange = { onToggleApp(app.packageName, it) }
                    )
                }

                if (index < apps.lastIndex) {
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
private fun UltraFocusRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    badgeContent: (@Composable () -> Unit)? = null,
    extraContent: (@Composable () -> Unit)? = null
) {
    val colors = GemVaultTheme.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { onCheckedChange(!checked) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = when {
                        !enabled && !checked -> colors.textMuted.copy(alpha = 0.5f)
                        checked -> LeafGreenTrack
                        else -> colors.textMuted
                    },
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (enabled || checked) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    badgeContent?.invoke()
                }
                UltraLeafGreenSwitch(
                    checked = checked,
                    enabled = enabled,
                    onCheckedChange = onCheckedChange
                )
            }
            extraContent?.invoke()
        }
    }
}

@Composable
private fun UltraFocusSubProtectionRow(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = when {
                !enabled && !checked -> colors.textMuted.copy(alpha = 0.5f)
                checked -> LeafGreenTrack
                else -> colors.textMuted
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (enabled || checked) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        UltraLeafGreenSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun UltraLeafGreenSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val colors = GemVaultTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = LeafGreenThumb,
            checkedTrackColor = LeafGreenTrack,
            checkedBorderColor = LeafGreenTrack,
            disabledCheckedThumbColor = LeafGreenThumb,
            disabledCheckedTrackColor = LeafGreenTrack.copy(alpha = 0.7f),
            disabledCheckedBorderColor = LeafGreenTrack.copy(alpha = 0.7f),
            uncheckedThumbColor = colors.textSecondary,
            uncheckedTrackColor = colors.ringTrack,
            uncheckedBorderColor = colors.cardBorder,
            disabledUncheckedThumbColor = colors.textMuted,
            disabledUncheckedTrackColor = colors.ringTrack.copy(alpha = 0.45f),
            disabledUncheckedBorderColor = colors.cardBorder.copy(alpha = 0.45f)
        )
    )
}
