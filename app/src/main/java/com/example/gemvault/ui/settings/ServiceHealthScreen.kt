package com.example.gemvault.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.gemvault.focus.FocusRecoveryState
import com.example.gemvault.health.AccessibilityHealthState
import com.example.gemvault.health.BackgroundRestrictionState
import com.example.gemvault.health.OemDeepLinkTarget
import com.example.gemvault.health.OemDetector
import com.example.gemvault.health.OemGuidedStep
import com.example.gemvault.health.OemLaunchResult
import com.example.gemvault.health.OemSettingsIntentResolver
import com.example.gemvault.health.OemStepPriority
import com.example.gemvault.health.OverallHealthLevel
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.obsidianForestGlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun ServiceHealthScreen(
    uiState: GemVaultAppUiState,
    onBack: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestExactAlarmPermission: () -> Unit,
    onRequestDndPermission: () -> Unit,
    onRequestBatteryOptimizationSettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onReleaseDeviceAdmin: () -> Unit,
    onRefreshHealth: () -> Unit = {},
    onToggleOemStepConfirmed: (stepId: String, confirmed: Boolean) -> Unit = { _, _ -> },
    onLaunchOemTarget: (OemGuidedStep) -> OemLaunchResult = { step ->
        OemLaunchResult.ManualInstructionOnly(step.manualPathHint)
    },
    onRetryPersistenceRepair: () -> Unit = {},
    onClearCorruptFocusRecovery: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = GemVaultTheme.colors
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val fallbackOemProfile = remember { OemDetector.detectCurrentDeviceProfile() }
    val snapshot = uiState.serviceHealth
    val oemProfile = snapshot?.oemProfile ?: fallbackOemProfile
    val confirmedStepIds = snapshot?.confirmedOemStepIds ?: emptySet()
    var expandedManualStepId by remember { mutableStateOf<String?>(null) }

    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            )
        if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            runCatching { context.startActivity(intent) }
        }
        onRefreshHealth()
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasNotificationPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                }
                onRefreshHealth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun showFeedback(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun handleStepLaunch(step: OemGuidedStep) {
        if (step.target == OemDeepLinkTarget.MANUAL_RECENTS_LOCK) {
            expandedManualStepId = if (expandedManualStepId == step.id) null else step.id
            showFeedback(step.manualPathHint)
            return
        }
        when (val result = onLaunchOemTarget(step)) {
            is OemLaunchResult.LaunchedSpecific -> Unit
            is OemLaunchResult.LaunchedFallback -> {
                expandedManualStepId = step.id
                showFeedback("Opened ${result.label} — follow: ${step.manualPathHint}")
            }
            is OemLaunchResult.ManualInstructionOnly -> {
                expandedManualStepId = step.id
                showFeedback(step.manualPathHint)
            }
            is OemLaunchResult.Failed -> {
                expandedManualStepId = step.id
                showFeedback("Could not open directly — follow: ${step.manualPathHint}")
            }
        }
    }

    val accessibilityState = snapshot?.accessibilityState ?: if (uiState.detoxState.isAccessibilityEnabled) {
        AccessibilityHealthState.ACTIVE
    } else {
        AccessibilityHealthState.DISABLED
    }
    val hasUsage = snapshot?.hasUsageAccess ?: uiState.hasUsagePermission
    val hasOverlay = snapshot?.hasOverlayPermission ?: uiState.hasOverlayPermission
    val hasExactAlarm = snapshot?.canScheduleExactAlarms ?: uiState.hasExactAlarmPermission
    val hasNotifs = snapshot?.hasNotificationPermission ?: hasNotificationPermission
    val ignoringBattery = snapshot?.isIgnoringBatteryOptimizations ?: uiState.isIgnoringBatteryOptimizations
    val bgState = snapshot?.backgroundRestrictionState ?: if (ignoringBattery) {
        BackgroundRestrictionState.UNRESTRICTED
    } else {
        BackgroundRestrictionState.OPTIMIZED
    }
    val overallLevel = snapshot?.overallLevel ?: if (
        accessibilityState == AccessibilityHealthState.ACTIVE && hasUsage && hasOverlay
    ) {
        OverallHealthLevel.NEEDS_ATTENTION
    } else {
        OverallHealthLevel.ACTION_REQUIRED
    }
    val needsRestrictedGuide = snapshot?.needsRestrictedSettingsGuidance
        ?: (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && accessibilityState == AccessibilityHealthState.DISABLED)
    val recentKill = snapshot?.recentOemKill
    val focusRecoveryState = snapshot?.focusRecoveryState ?: FocusRecoveryState.READY
    val durabilityRepairPending = snapshot?.durabilityRepairPending == true
    val showRecoveryCard = focusRecoveryState != FocusRecoveryState.READY || durabilityRepairPending

    Box(
        modifier = modifier
            .fillMaxSize()
            .obsidianForestGlow()
            .statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "Service Health & Permissions",
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "OEM Anti-Kill & Live System Checks",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
                IconButton(onClick = onRefreshHealth) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh health checks",
                        tint = colors.textPrimary
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 84.dp)
            ) {
                // 1. Overall Health Status Banner
                item {
                    OverallHealthBanner(
                        level = overallLevel,
                        oemDisplayName = oemProfile.displayName,
                        onRefresh = onRefreshHealth
                    )
                }

                // 2. Zombie Accessibility Alert Card
                if (accessibilityState == AccessibilityHealthState.ZOMBIE_KILLED) {
                    item {
                        GemVaultCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, colors.strictCrimson, RoundedCornerShape(22.dp))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = colors.strictCrimson,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Accessibility Stopped in Background",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.strictCrimson
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "GemVault's Accessibility Service is ON in Android Settings, but your phone's system killed it in the background. Toggle GemVault OFF, then ON again to restore blocking.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    val res = OemSettingsIntentResolver.launchTarget(
                                        context,
                                        OemDeepLinkTarget.ANDROID_ACCESSIBILITY_SETTINGS
                                    )
                                    if (res is OemLaunchResult.Failed) {
                                        onOpenAccessibilitySettings()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(100.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.strictCrimson,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Re-enable Accessibility", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // 3. Android 13-16 Restricted Settings Guide Card
                if (needsRestrictedGuide) {
                    item {
                        GemVaultCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, colors.warningAmber, RoundedCornerShape(22.dp))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = colors.warningAmber,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Android 13–16 Restricted Settings",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "If Accessibility is greyed out for a sideloaded install:\n" +
                                    "1. Open App Info below.\n" +
                                    "2. Tap the 3-dot menu (⋮) → Allow restricted settings.\n" +
                                    "3. Return to Accessibility and enable GemVault.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    val res = OemSettingsIntentResolver.launchTarget(
                                        context,
                                        OemDeepLinkTarget.ANDROID_APP_DETAILS
                                    )
                                    if (res is OemLaunchResult.Failed) {
                                        onOpenAppInfoSettings()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(100.dp),
                                border = BorderStroke(1.dp, colors.warningAmber)
                            ) {
                                Text("Open App Info", color = colors.warningAmber, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // 4. Recent System / OEM Kill Diagnostics Card
                if (recentKill != null) {
                    item {
                        val relTime = remember(recentKill.timestampMs) {
                            DateUtils.getRelativeTimeSpanString(
                                recentKill.timestampMs,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS
                            ).toString()
                        }
                        val absTime = remember(recentKill.timestampMs) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(recentKill.timestampMs))
                        }
                        GemVaultCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, colors.warningAmber, RoundedCornerShape(22.dp))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = colors.warningAmber,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Recent Background Kill Detected",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = recentKill.reasonLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.warningAmber
                            )
                            Text(
                                text = "$relTime ($absTime)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                            if (!recentKill.description.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = recentKill.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Complete the ${oemProfile.displayName} checklist below to prevent future kills.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                // 5. Persistence & Recovery Card
                if (showRecoveryCard) {
                    item {
                        val isCorrupt = focusRecoveryState == FocusRecoveryState.CORRUPT
                        val accent = if (isCorrupt) colors.strictCrimson else colors.warningAmber
                        val statusLabel = when {
                            isCorrupt -> "Focus Recovery: CORRUPT"
                            durabilityRepairPending -> "Durability Repair Pending"
                            else -> "Focus Recovery: ${focusRecoveryState.name}"
                        }
                        GemVaultCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, accent, RoundedCornerShape(22.dp))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (isCorrupt) Icons.Rounded.ErrorOutline else Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (isCorrupt) {
                                    "A saved focus checkpoint could not be parsed safely. No restrictions were fabricated. You can retry repair or reset the corrupt checkpoint."
                                } else {
                                    "A previous persistence write needs reconciliation. Retry repair to verify Room and Direct Boot storage consistency."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onRetryPersistenceRepair,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(100.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.actionCircleFill,
                                        contentColor = colors.actionCircleIcon
                                    )
                                ) {
                                    Text("Retry Repair", fontWeight = FontWeight.Bold)
                                }
                                if (isCorrupt) {
                                    OutlinedButton(
                                        onClick = onClearCorruptFocusRecovery,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(100.dp),
                                        border = BorderStroke(1.dp, colors.strictCrimson)
                                    ) {
                                        Text(
                                            "Reset Corrupt Checkpoint",
                                            color = colors.strictCrimson,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Core Android Permissions & Battery Section
                item {
                    SectionLabel(title = "Core Android Permissions & Battery")
                }
                item {
                    val badgeLabel = when (accessibilityState) {
                        AccessibilityHealthState.ACTIVE -> "Active"
                        AccessibilityHealthState.ZOMBIE_KILLED -> "Stopped"
                        AccessibilityHealthState.DISABLED -> "Disabled"
                    }
                    PermissionStatusCard(
                        title = "Accessibility Service",
                        subtitle = "Detects Shorts, Reels, Study channels, Website rules & Split-screen",
                        isGranted = accessibilityState == AccessibilityHealthState.ACTIVE,
                        grantedLabel = badgeLabel,
                        actionLabel = if (accessibilityState == AccessibilityHealthState.ZOMBIE_KILLED) "Fix" else "Enable",
                        statusColorOverride = if (accessibilityState == AccessibilityHealthState.ZOMBIE_KILLED) {
                            colors.strictCrimson
                        } else {
                            null
                        },
                        onAction = {
                            val res = OemSettingsIntentResolver.launchTarget(
                                context,
                                OemDeepLinkTarget.ANDROID_ACCESSIBILITY_SETTINGS
                            )
                            if (res is OemLaunchResult.Failed) {
                                onOpenAccessibilitySettings()
                            }
                        }
                    )
                }
                item {
                    PermissionStatusCard(
                        title = "Display Over Other Apps",
                        subtitle = "Mindful Pause breathing overlay, Guided setup & Mini-timer",
                        isGranted = hasOverlay,
                        actionLabel = "Grant",
                        onAction = onRequestOverlayPermission
                    )
                }
                item {
                    PermissionStatusCard(
                        title = "Usage Access",
                        subtitle = "Midnight-exact UsageStats event stitcher & 15m watchdog",
                        isGranted = hasUsage,
                        actionLabel = "Grant",
                        onAction = onRequestUsageAccess
                    )
                }
                item {
                    val batteryLabel = when (bgState) {
                        BackgroundRestrictionState.UNRESTRICTED -> "Unrestricted"
                        BackgroundRestrictionState.OPTIMIZED -> "Optimized"
                        BackgroundRestrictionState.RESTRICTED_BUCKET -> "Restricted Bucket"
                        BackgroundRestrictionState.BACKGROUND_RESTRICTED -> "Background Restricted"
                    }
                    val managedByDeviceAdmin = snapshot?.isBatteryUnrestrictedByDeviceAdmin == true
                    val batterySubtitle = if (managedByDeviceAdmin) {
                        "Status: Unrestricted (Managed & locked by Device Admin)"
                    } else {
                        "Status: $batteryLabel — prevents Doze/OS kills during Focus sessions"
                    }
                    PermissionStatusCard(
                        title = "Battery & Background",
                        subtitle = batterySubtitle,
                        isGranted = bgState == BackgroundRestrictionState.UNRESTRICTED,
                        grantedLabel = "Unrestricted",
                        actionLabel = batteryLabel,
                        statusColorOverride = if (bgState == BackgroundRestrictionState.BACKGROUND_RESTRICTED) {
                            colors.strictCrimson
                        } else {
                            null
                        },
                        onAction = {
                            val res = OemSettingsIntentResolver.launchTarget(
                                context,
                                OemDeepLinkTarget.ANDROID_IGNORE_BATTERY_OPTIMIZATIONS
                            )
                            if (res is OemLaunchResult.Failed) {
                                onRequestBatteryOptimizationSettings()
                            }
                        }
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    item {
                        PermissionStatusCard(
                            title = "Exact Alarms",
                            subtitle = "Zero-delay Focus Schedule triggers on Android 12–16",
                            isGranted = hasExactAlarm,
                            grantedLabel = "Allowed",
                            actionLabel = "Restricted",
                            onAction = {
                                val res = OemSettingsIntentResolver.launchTarget(
                                    context,
                                    OemDeepLinkTarget.ANDROID_EXACT_ALARM_SETTINGS
                                )
                                if (res is OemLaunchResult.Failed) {
                                    onRequestExactAlarmPermission()
                                }
                            }
                        )
                    }
                }
                item {
                    PermissionStatusCard(
                        title = "Do Not Disturb Policy",
                        subtitle = if (Build.VERSION.SDK_INT >= 35) {
                            "Android 15+ AutomaticZenRule popup suppression"
                        } else {
                            "Silences distracting notifications during Focus"
                        },
                        isGranted = uiState.hasDndPermission,
                        actionLabel = "Grant",
                        onAction = onRequestDndPermission
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    item {
                        PermissionStatusCard(
                            title = "Notifications",
                            subtitle = "Shows live focus countdown & schedule start alerts on Android 13+",
                            isGranted = hasNotifs,
                            grantedLabel = "Allowed",
                            actionLabel = "Muted",
                            onAction = {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        )
                    }
                }

                // 7. OEM Reliability Checklist Card
                item {
                    val batteryUnrestricted = bgState == BackgroundRestrictionState.UNRESTRICTED
                    val managedByDeviceAdmin = snapshot?.isBatteryUnrestrictedByDeviceAdmin == true
                    val isStepAutoSatisfied: (OemGuidedStep) -> Boolean = { step ->
                        !step.requiresManualConfirmation &&
                            step.target == OemDeepLinkTarget.ANDROID_IGNORE_BATTERY_OPTIMIZATIONS &&
                            batteryUnrestricted
                    }
                    val doneCount = oemProfile.steps.count { step ->
                        step.id in confirmedStepIds || isStepAutoSatisfied(step)
                    }
                    GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = colors.warningAmber,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = oemProfile.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "OEM Reliability Checklist",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(100.dp),
                                color = colors.elevatedSheet,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text(
                                    text = "$doneCount/${oemProfile.steps.size} done",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (doneCount == oemProfile.steps.size) {
                                        colors.primaryAccent
                                    } else {
                                        colors.textPrimary
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = oemProfile.shortKillRiskNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        oemProfile.steps.forEachIndexed { index, step ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = colors.subtleDivider,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                            val autoSatisfied = isStepAutoSatisfied(step)
                            OemStepRow(
                                step = step,
                                isConfirmed = step.id in confirmedStepIds,
                                isAutoSatisfied = autoSatisfied,
                                autoSatisfiedNote = when {
                                    autoSatisfied && managedByDeviceAdmin ->
                                        "Managed & locked by Device Admin — battery usage is already Unrestricted."
                                    autoSatisfied ->
                                        "Already set to Unrestricted — no manual toggle needed."
                                    else -> null
                                },
                                showExpandedHint = expandedManualStepId == step.id,
                                onToggleConfirmed = { checked ->
                                    onToggleOemStepConfirmed(step.id, checked)
                                },
                                onActionClick = { handleStepLaunch(step) }
                            )
                        }
                    }
                }

                // 8. Device Admin & Uninstall Protection Section (behavior preserved verbatim)
                item {
                    SectionLabel(title = "Device Admin & Uninstall Protection")
                }
                item {
                    GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                        val uninstallGuardEnabled = uiState.userPreferences.strictBlockUninstall
                        val adminLocked = uiState.isStrictModeActiveNow || uninstallGuardEnabled
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AdminPanelSettings,
                                    contentDescription = null,
                                    tint = colors.primaryAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Device Admin (Uninstall Guard)",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = if (uiState.detoxState.isDeviceAdminActive) {
                                            if (uiState.isStrictModeActiveNow) {
                                                "Active & Locked until Strict Mode expires"
                                            } else if (uninstallGuardEnabled) {
                                                "Active (Protected — turn off Uninstall Guard in Blocks to release)"
                                            } else {
                                                "Active (Idle — safe to release anytime)"
                                            }
                                        } else {
                                            "Inactive — automatically requested only when Strict Mode is enabled"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (uiState.detoxState.isDeviceAdminActive) {
                            Button(
                                onClick = onReleaseDeviceAdmin,
                                enabled = !adminLocked,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(100.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (adminLocked) {
                                        colors.elevatedSheet
                                    } else {
                                        colors.segmentedSelectedFill
                                    },
                                    contentColor = if (adminLocked) {
                                        colors.textMuted
                                    } else {
                                        colors.segmentedSelectedText
                                    }
                                )
                            ) {
                                if (uiState.isStrictModeActiveNow) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Locked during active Strict Mode")
                                } else if (uninstallGuardEnabled) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Uninstall Guard Enabled")
                                } else {
                                    Text("Release Device Admin", fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = onRequestDeviceAdmin,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(100.dp),
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text("Enable Device Admin", color = colors.textPrimary)
                            }
                        }
                    }
                }

                item {
                    Spacer(
                        modifier = Modifier
                            .height(12.dp)
                            .navigationBarsPadding()
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun OverallHealthBanner(
    level: OverallHealthLevel,
    oemDisplayName: String,
    onRefresh: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val accent = when (level) {
        OverallHealthLevel.HEALTHY -> colors.primaryAccent
        OverallHealthLevel.NEEDS_ATTENTION -> colors.warningAmber
        OverallHealthLevel.ACTION_REQUIRED -> colors.strictCrimson
    }
    val title = when (level) {
        OverallHealthLevel.HEALTHY -> "All Protections Active"
        OverallHealthLevel.NEEDS_ATTENTION -> "Optimization Needed for Background Reliability"
        OverallHealthLevel.ACTION_REQUIRED -> "Action Required to Keep Blocking Active"
    }
    val icon = when (level) {
        OverallHealthLevel.HEALTHY -> Icons.Rounded.CheckCircle
        OverallHealthLevel.NEEDS_ATTENTION -> Icons.Rounded.WarningAmber
        OverallHealthLevel.ACTION_REQUIRED -> Icons.Rounded.ErrorOutline
    }

    GemVaultCard(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent, RoundedCornerShape(22.dp))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = oemDisplayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh status",
                    tint = accent
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    val colors = GemVaultTheme.colors
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = colors.textSecondary,
        modifier = Modifier.padding(top = 4.dp, start = 2.dp)
    )
}

@Composable
private fun OemStepRow(
    step: OemGuidedStep,
    isConfirmed: Boolean,
    isAutoSatisfied: Boolean = false,
    autoSatisfiedNote: String? = null,
    showExpandedHint: Boolean,
    onToggleConfirmed: (Boolean) -> Unit,
    onActionClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val isCritical = step.priority == OemStepPriority.CRITICAL
    val chipColor = when {
        isAutoSatisfied -> colors.primaryAccent
        isCritical -> colors.warningAmber
        else -> colors.textSecondary
    }
    val chipLabel = when {
        isAutoSatisfied -> "Auto-satisfied"
        isCritical -> "Critical"
        else -> "Recommended"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Checkbox(
                checked = isConfirmed || isAutoSatisfied,
                enabled = !isAutoSatisfied,
                onCheckedChange = if (isAutoSatisfied) null else onToggleConfirmed,
                colors = CheckboxDefaults.colors(
                    checkedColor = colors.primaryAccent,
                    uncheckedColor = colors.textMuted,
                    disabledCheckedColor = colors.primaryAccent.copy(alpha = 0.7f)
                )
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = chipColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, chipColor.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = chipLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = chipColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = autoSatisfiedNote ?: step.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isAutoSatisfied) colors.primaryAccent else colors.textSecondary
                )
                if (!isAutoSatisfied) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = step.manualPathHint,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (showExpandedHint) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (showExpandedHint) colors.primaryAccent else colors.textMuted
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onActionClick,
                        shape = RoundedCornerShape(100.dp),
                        border = BorderStroke(1.dp, colors.cardBorder),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (step.target == OemDeepLinkTarget.MANUAL_RECENTS_LOCK) {
                                "How to Lock"
                            } else {
                                "Open Settings"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String,
    grantedLabel: String = "Granted",
    statusColorOverride: Color? = null,
    onAction: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val badgeColor = when {
        isGranted -> colors.primaryAccent
        statusColorOverride != null -> statusColorOverride
        else -> colors.warningAmber
    }
    GemVaultCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Icon(
                    imageVector = if (isGranted) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            Surface(
                onClick = onAction,
                enabled = !isGranted,
                shape = RoundedCornerShape(100.dp),
                color = if (isGranted) colors.segmentedSelectedFill else badgeColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, badgeColor)
            ) {
                Text(
                    text = if (isGranted) grantedLabel else actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isGranted) colors.segmentedSelectedText else badgeColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}
