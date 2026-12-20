package com.example.gemvault

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.data.local.ThemeAppearanceMode
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.overlay.AppBlockerInterceptor
import com.example.gemvault.overlay.BlockOverlayController
import com.example.gemvault.overlay.GuidedPermissionOverlay
import com.example.gemvault.overlay.GuidedSettingTarget
import com.example.gemvault.ui.GemVaultViewModel
import com.example.gemvault.ui.navigation.GemVaultRootShell
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.widget.FocusStreakWidget
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private val viewModel: GemVaultViewModel by viewModels()

    private var pendingDetoxPlatform: Platform? = null
    private var pendingDetoxDurationMs: Long = 0L
    private var pendingFocusConfigAfterNotification: FocusSessionConfig? = null
    private var pendingFocusConfigAfterAdmin: FocusSessionConfig? = null
    private var pendingEnableStrictUninstallAfterAdmin = false
    private var requestedOpenTabState = mutableStateOf<String?>(null)
    private var startFocusLauncherTriggerState = mutableIntStateOf(0)
    private var showAccessibilityDialogState = mutableStateOf(false)

    private val deviceAdminLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val platform = pendingDetoxPlatform
            val durationMs = pendingDetoxDurationMs
            val focusConfig = pendingFocusConfigAfterAdmin
            val enableStrictUninstall = pendingEnableStrictUninstallAfterAdmin
            pendingDetoxPlatform = null
            pendingDetoxDurationMs = 0L
            pendingFocusConfigAfterAdmin = null
            pendingEnableStrictUninstallAfterAdmin = false
            if (platform != null) {
                if ((result.resultCode == RESULT_OK || viewModel.detoxController.isDeviceAdminActive()) && durationMs > 0L) {
                    viewModel.startDetoxTimerAfterAdminGranted(platform, durationMs)
                } else {
                    Toast.makeText(
                        this,
                        R.string.error_device_admin_required,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            if (focusConfig != null) {
                if (result.resultCode == RESULT_OK || viewModel.detoxController.isDeviceAdminActive()) {
                    startFocusAfterNotificationCheck(focusConfig)
                } else {
                    Toast.makeText(
                        this,
                        R.string.error_device_admin_required,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            if (enableStrictUninstall) {
                if (result.resultCode == RESULT_OK || viewModel.detoxController.isDeviceAdminActive()) {
                    viewModel.setStrictBlockUninstall(true)
                } else {
                    viewModel.setStrictBlockUninstall(false)
                    Toast.makeText(
                        this,
                        "Device Admin is required to block GemVault uninstall.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else if (result.resultCode != RESULT_OK &&
                !viewModel.detoxController.isDeviceAdminActive() &&
                viewModel.uiState.value.userPreferences.strictBlockUninstall
            ) {
                viewModel.setStrictBlockUninstall(false)
                Toast.makeText(
                    this,
                    "Device Admin is required to block GemVault uninstall.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            viewModel.refreshEnvironmentAndDetox()
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            val pending = pendingFocusConfigAfterNotification
            pendingFocusConfigAfterNotification = null
            if (pending != null) {
                viewModel.startFocusSession(pending)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        if (savedInstanceState != null) {
            pendingDetoxPlatform = savedInstanceState.getString(KEY_PENDING_PLATFORM)
                ?.let { runCatching { Platform.valueOf(it) }.getOrNull() }
            pendingDetoxDurationMs = savedInstanceState.getLong(KEY_PENDING_DURATION_MS, 0L)
            pendingFocusConfigAfterAdmin = decodeFocusConfig(
                savedInstanceState.getString(KEY_PENDING_FOCUS_ADMIN_JSON)
            )
            pendingFocusConfigAfterNotification = decodeFocusConfig(
                savedInstanceState.getString(KEY_PENDING_FOCUS_NOTIF_JSON)
            )
            pendingEnableStrictUninstallAfterAdmin = savedInstanceState.getBoolean(
                KEY_PENDING_ENABLE_STRICT_UNINSTALL,
                false
            )
        } else {
            consumeLaunchExtras(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (uiState.userPreferences.appearanceMode) {
                ThemeAppearanceMode.DARK -> true
                ThemeAppearanceMode.LIGHT -> false
                ThemeAppearanceMode.SYSTEM -> systemDark
            }

            val showAccessibilityDialog by showAccessibilityDialogState

            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            var isResumed by remember { mutableStateOf(false) }
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> {
                            viewModel.focusCoordinator.setAppInForeground(true)
                        }
                        Lifecycle.Event.ON_RESUME -> {
                            isResumed = true
                            GuidedPermissionOverlay.dismiss()
                            viewModel.focusCoordinator.setAppInForeground(true)
                            AppBlockerInterceptor.onMainActivityResumed(this@MainActivity)
                            viewModel.refreshEnvironmentAndDetox()
                            viewModel.syncTodayUsageIfStale()
                        }
                        Lifecycle.Event.ON_PAUSE -> {
                            isResumed = false
                            viewModel.persistDetoxCheckpoints()
                            viewModel.persistFocusCheckpoint()
                        }
                        Lifecycle.Event.ON_STOP -> {
                            viewModel.focusCoordinator.setAppInForeground(false)
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            LaunchedEffect(isResumed, uiState.detoxState.anyTimerActive) {
                while (isResumed && uiState.detoxState.anyTimerActive) {
                    delay(1000L)
                    viewModel.refreshEnvironmentAndDetox()
                }
            }

            GemVaultTheme(
                darkTheme = isDark,
                accentThemeId = uiState.userPreferences.selectedThemeId
            ) {
                GemVaultRootShell(
                    uiState = uiState,
                    viewModel = viewModel,
                    requestedOpenTabRoute = requestedOpenTabState.value,
                    onOpenTabHandled = { requestedOpenTabState.value = null },
                    startFocusLauncherTrigger = startFocusLauncherTriggerState.intValue,
                    onFocusLauncherHandled = { startFocusLauncherTriggerState.intValue = 0 },
                    onOpenAccessibilitySettings = {
                        GuidedPermissionOverlay.showIfPermitted(
                            context = this,
                            target = GuidedSettingTarget.ACCESSIBILITY,
                            enabledInPrefs = uiState.userPreferences.guidedOverlayEnabled
                        )
                        val opened = runCatching {
                            startActivity(viewModel.detoxController.createAccessibilityIntent())
                        }.isSuccess
                        if (!opened) {
                            GuidedPermissionOverlay.dismiss()
                            Toast.makeText(
                                this,
                                "Accessibility settings unavailable on this device.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onRequestUsageAccess = {
                        GuidedPermissionOverlay.showIfPermitted(
                            context = this,
                            target = GuidedSettingTarget.USAGE_ACCESS,
                            enabledInPrefs = uiState.userPreferences.guidedOverlayEnabled
                        )
                        val opened = runCatching {
                            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }.isSuccess
                        if (!opened) {
                            GuidedPermissionOverlay.dismiss()
                            Toast.makeText(
                                this,
                                "Usage Access settings unavailable on this device.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onRequestDndPermission = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        }
                    },
                    onRequestDeviceAdmin = {
                        if (!viewModel.detoxController.isDeviceAdminActive()) {
                            val launched = runCatching {
                                deviceAdminLauncher.launch(viewModel.detoxController.createDeviceAdminIntent())
                            }.isSuccess
                            if (!launched && viewModel.uiState.value.userPreferences.strictBlockUninstall) {
                                viewModel.setStrictBlockUninstall(false)
                                Toast.makeText(
                                    this,
                                    "Device Admin settings unavailable on this device.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onEnableUninstallProtectionWithAdmin = {
                        if (viewModel.detoxController.isDeviceAdminActive()) {
                            viewModel.setStrictBlockUninstall(true)
                        } else {
                            pendingEnableStrictUninstallAfterAdmin = true
                            val launched = runCatching {
                                deviceAdminLauncher.launch(viewModel.detoxController.createDeviceAdminIntent())
                            }.isSuccess
                            if (!launched) {
                                pendingEnableStrictUninstallAfterAdmin = false
                                viewModel.setStrictBlockUninstall(false)
                                Toast.makeText(
                                    this,
                                    "Device Admin settings unavailable on this device.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onRequestOverlayPermission = {
                        val overlayIntent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        runCatching { startActivity(overlayIntent) }
                    },
                    onRequestExactAlarmPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            runCatching {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            }
                        }
                    },
                    onRequestBatteryOptimizationSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    },
                    onOpenAppInfoSettings = {
                        runCatching {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    },
                    onRequestStartFocusWithPermissions = { config ->
                        startFocusAfterNotificationCheck(config)
                    },
                    onLaunchAllowedApp = { pkg ->
                        val launch = runCatching {
                            packageManager.getLaunchIntentForPackage(pkg)
                        }.getOrNull()
                        val opened = if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { startActivity(launch) }.isSuccess
                        } else {
                            false
                        }
                        if (!opened) {
                            Toast.makeText(this, "Cannot open app", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRequestStartDetoxTimer = { platform, durationMs ->
                        when (viewModel.requestStartDetoxTimer(platform, durationMs)) {
                            DetoxStartOutcome.Started -> Unit
                            DetoxStartOutcome.NeedsAccessibility -> {
                                showAccessibilityDialogState.value = true
                            }
                            DetoxStartOutcome.NeedsDeviceAdmin -> {
                                pendingDetoxPlatform = platform
                                pendingDetoxDurationMs = durationMs
                                val launched = runCatching {
                                    deviceAdminLauncher.launch(
                                        viewModel.detoxController.createDeviceAdminIntent()
                                    )
                                }.isSuccess
                                if (!launched) {
                                    pendingDetoxPlatform = null
                                    pendingDetoxDurationMs = 0L
                                    Toast.makeText(
                                        this,
                                        "Device Admin settings unavailable on this device.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                            DetoxStartOutcome.InvalidDuration -> {
                                Toast.makeText(
                                    this,
                                    R.string.error_invalid_duration,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )

                if (showAccessibilityDialog) {
                    AlertDialog(
                        onDismissRequest = { showAccessibilityDialogState.value = false },
                        title = { Text(getString(R.string.accessibility_dialog_title)) },
                        text = { Text(getString(R.string.accessibility_dialog_message)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showAccessibilityDialogState.value = false
                                    GuidedPermissionOverlay.showIfPermitted(
                                        context = this@MainActivity,
                                        target = GuidedSettingTarget.ACCESSIBILITY,
                                        enabledInPrefs = uiState.userPreferences.guidedOverlayEnabled
                                    )
                                    val opened = runCatching {
                                        startActivity(viewModel.detoxController.createAccessibilityIntent())
                                    }.isSuccess
                                    if (!opened) {
                                        GuidedPermissionOverlay.dismiss()
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Accessibility settings unavailable on this device.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            ) {
                                Text(getString(R.string.go_to_settings))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAccessibilityDialogState.value = false }) {
                                Text(getString(android.R.string.cancel))
                            }
                        }
                    )
                }
            }
        }
    }

    private fun startFocusAfterNotificationCheck(config: FocusSessionConfig) {
        val requiresAccessibility = config.blockedPackages.isNotEmpty() ||
            config.ultraFocus.youtubeStudyMode ||
            config.ultraFocus.strictMode ||
            config.ultraFocus.uninstallProtection ||
            config.ultraFocus.blockHomeScreen
        if (requiresAccessibility &&
            !DetoxShieldController.isAccessibilityServiceEnabled(this, ShortsBlockerService::class.java)
        ) {
            showAccessibilityDialogState.value = true
            return
        }

        val requiresDeviceAdmin = config.ultraFocus.strictMode || config.ultraFocus.uninstallProtection
        if (requiresDeviceAdmin && !viewModel.detoxController.isDeviceAdminActive()) {
            pendingFocusConfigAfterAdmin = config
            val launched = runCatching {
                deviceAdminLauncher.launch(viewModel.detoxController.createDeviceAdminIntent())
            }.isSuccess
            if (!launched) {
                pendingFocusConfigAfterAdmin = null
                Toast.makeText(
                    this,
                    "Device Admin settings unavailable on this device.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingFocusConfigAfterNotification = config
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.startFocusSession(config)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppBlockerInterceptor.onMainActivityResumed(this)
        consumeLaunchExtras(intent)
    }

    private fun consumeLaunchExtras(targetIntent: Intent?) {
        if (targetIntent == null) return
        val route = extractRequestedRoute(targetIntent)
        if (route != null) {
            requestedOpenTabState.value = route
        }
        targetIntent.removeExtra(EXTRA_OPEN_ROUTE)
        targetIntent.removeExtra(BlockOverlayController.EXTRA_OPEN_TAB)

        if (targetIntent.getBooleanExtra(FocusStreakWidget.EXTRA_START_FOCUS, false)) {
            startFocusLauncherTriggerState.intValue += 1
        }
        targetIntent.removeExtra(FocusStreakWidget.EXTRA_START_FOCUS)
    }

    private fun extractRequestedRoute(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_OPEN_ROUTE)
            ?: intent?.getStringExtra(BlockOverlayController.EXTRA_OPEN_TAB)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_PLATFORM, pendingDetoxPlatform?.name)
        outState.putLong(KEY_PENDING_DURATION_MS, pendingDetoxDurationMs)
        pendingFocusConfigAfterAdmin?.let {
            outState.putString(KEY_PENDING_FOCUS_ADMIN_JSON, encodeFocusConfig(it))
        }
        pendingFocusConfigAfterNotification?.let {
            outState.putString(KEY_PENDING_FOCUS_NOTIF_JSON, encodeFocusConfig(it))
        }
        outState.putBoolean(
            KEY_PENDING_ENABLE_STRICT_UNINSTALL,
            pendingEnableStrictUninstallAfterAdmin
        )
    }

    private fun encodeFocusConfig(config: FocusSessionConfig): String = JSONObject().apply {
        put("mode", config.mode.name)
        put("timerDurationMs", config.timerDurationMs)
        put("maxBreaksAllowed", config.maxBreaksAllowed)
        put("manualBreakDurationMs", config.manualBreakDurationMs)
        put("pomodoroFocusMs", config.pomodoroFocusMs)
        put("pomodoroShortBreakMs", config.pomodoroShortBreakMs)
        put("pomodoroLongBreakMs", config.pomodoroLongBreakMs)
        put("pomodoroTotalRounds", config.pomodoroTotalRounds)
        put("tagId", config.tagId)
        put("tagName", config.tagName)
        put("blockedPackages", JSONArray(config.blockedPackages.toList()))
        put("allowedStudyPackages", JSONArray(config.allowedStudyPackages.toList()))
        put("strictMode", config.ultraFocus.strictMode)
        put("youtubeStudyMode", config.ultraFocus.youtubeStudyMode)
        put("uninstallProtection", config.ultraFocus.uninstallProtection)
        put("blockNotifications", config.ultraFocus.blockNotifications)
        put("blockHomeScreen", config.ultraFocus.blockHomeScreen)
    }.toString()

    private fun decodeFocusConfig(raw: String?): FocusSessionConfig? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val blockedArr = obj.optJSONArray("blockedPackages")
            val blocked = buildSet {
                if (blockedArr != null) {
                    for (i in 0 until blockedArr.length()) {
                        val pkg = blockedArr.optString(i)
                        if (pkg.isNotBlank()) add(pkg)
                    }
                }
            }
            val allowedStudyArr = obj.optJSONArray("allowedStudyPackages")
            val allowedStudy = buildSet {
                if (allowedStudyArr != null) {
                    for (i in 0 until allowedStudyArr.length()) {
                        val pkg = allowedStudyArr.optString(i)
                        if (pkg.isNotBlank()) add(pkg)
                    }
                }
            }
            FocusSessionConfig(
                mode = FocusMode.valueOf(obj.optString("mode", FocusMode.TIMER.name)),
                timerDurationMs = obj.optLong("timerDurationMs", 25 * 60_000L),
                maxBreaksAllowed = obj.optInt("maxBreaksAllowed", 1),
                manualBreakDurationMs = obj.optLong("manualBreakDurationMs", 5 * 60_000L),
                pomodoroFocusMs = obj.optLong("pomodoroFocusMs", 25 * 60_000L),
                pomodoroShortBreakMs = obj.optLong("pomodoroShortBreakMs", 5 * 60_000L),
                pomodoroLongBreakMs = obj.optLong("pomodoroLongBreakMs", 15 * 60_000L),
                pomodoroTotalRounds = obj.optInt("pomodoroTotalRounds", 4),
                tagId = obj.optLong("tagId", 1L),
                tagName = obj.optString("tagName", "Untagged"),
                blockedPackages = blocked,
                allowedStudyPackages = allowedStudy,
                ultraFocus = UltraFocusConfig(
                    strictMode = obj.optBoolean("strictMode", false),
                    youtubeStudyMode = obj.optBoolean("youtubeStudyMode", false),
                    uninstallProtection = obj.optBoolean("uninstallProtection", false),
                    blockNotifications = obj.optBoolean("blockNotifications", false),
                    blockHomeScreen = obj.optBoolean("blockHomeScreen", false)
                )
            )
        }.getOrNull()
    }

    companion object {
        const val EXTRA_OPEN_ROUTE = "extra_open_route"
        private const val KEY_PENDING_PLATFORM = "pending_platform"
        private const val KEY_PENDING_DURATION_MS = "pending_duration_ms"
        private const val KEY_PENDING_FOCUS_ADMIN_JSON = "pending_focus_admin_json"
        private const val KEY_PENDING_FOCUS_NOTIF_JSON = "pending_focus_notif_json"
        private const val KEY_PENDING_ENABLE_STRICT_UNINSTALL = "pending_enable_strict_uninstall"
    }
}
