package com.example.gemvault.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.gemvault.scheduler.OemBatteryGuide
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.obsidianForestGlow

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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = GemVaultTheme.colors
    val oemGuide = remember { OemBatteryGuide.forManufacturer(Build.MANUFACTURER.orEmpty()) }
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
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hasNotificationPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .obsidianForestGlow()
            .padding(horizontal = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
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

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            item {
                PermissionStatusCard(
                    title = "Accessibility Service",
                    subtitle = "Detects Shorts, Reels, Study channels, Website rules & Split-screen",
                    isGranted = uiState.detoxState.isAccessibilityEnabled,
                    actionLabel = "Configure",
                    onAction = onOpenAccessibilitySettings
                )
            }
            item {
                PermissionStatusCard(
                    title = "Usage Access",
                    subtitle = "Midnight-exact UsageStats event stitcher & 15m watchdog",
                    isGranted = uiState.hasUsagePermission,
                    actionLabel = "Grant",
                    onAction = onRequestUsageAccess
                )
            }
            item {
                PermissionStatusCard(
                    title = "Display Over Other Apps",
                    subtitle = "Mindful Pause breathing overlay, Guided setup & Mini-timer",
                    isGranted = uiState.hasOverlayPermission,
                    actionLabel = "Grant",
                    onAction = onRequestOverlayPermission
                )
            }
            item {
                PermissionStatusCard(
                    title = "Exact Alarms",
                    subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        "Zero-delay Focus Schedule triggers on Android 12–16"
                    } else {
                        "Automatically granted on this Android version"
                    },
                    isGranted = uiState.hasExactAlarmPermission,
                    actionLabel = "Allow",
                    onAction = onRequestExactAlarmPermission
                )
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
            item {
                PermissionStatusCard(
                    title = "Unrestricted Background Battery",
                    subtitle = "Prevents Doze / OEM process kill during active focus sessions",
                    isGranted = uiState.isIgnoringBatteryOptimizations,
                    actionLabel = "Battery",
                    onAction = onRequestBatteryOptimizationSettings
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                item {
                    PermissionStatusCard(
                        title = "Notifications",
                        subtitle = "Shows live focus countdown & schedule start alerts on Android 13+",
                        isGranted = hasNotificationPermission,
                        actionLabel = "Allow",
                        onAction = {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    )
                }
            }

            // Device Admin + One-Tap Idle Release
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

            // OEM Anti-Kill Card
            item {
                GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = colors.warningAmber,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = oemGuide.vendorTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Detected manufacturer: ${Build.MANUFACTURER}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    oemGuide.steps.forEachIndexed { idx, step ->
                        Text(
                            text = "${idx + 1}. $step",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onRequestBatteryOptimizationSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(100.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.actionCircleFill,
                                contentColor = colors.actionCircleIcon
                            )
                        ) {
                            Text("Battery Saver", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onOpenAppInfoSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(100.dp),
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text("Open App Info", color = colors.textPrimary)
                        }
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
    onAction: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).padding(end = 10.dp)
            ) {
                Icon(
                    imageVector = if (isGranted) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = if (isGranted) colors.primaryAccent else colors.warningAmber,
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
                color = if (isGranted) colors.segmentedSelectedFill else colors.warningAmber.copy(alpha = 0.16f),
                border = BorderStroke(
                    1.dp,
                    if (isGranted) colors.primaryAccent else colors.warningAmber
                )
            ) {
                Text(
                    text = if (isGranted) "Granted" else actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isGranted) colors.segmentedSelectedText else colors.warningAmber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}
