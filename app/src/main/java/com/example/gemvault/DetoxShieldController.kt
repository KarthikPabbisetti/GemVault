package com.example.gemvault

import android.accessibilityservice.AccessibilityService
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.edit
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.DetoxTimerManager.TimerState
import com.example.gemvault.focus.FocusEngineCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DetoxShieldUiState(
    val ytState: TimerState = TimerState(isActive = false, remainingMillis = 0L, justExpired = false),
    val igState: TimerState = TimerState(isActive = false, remainingMillis = 0L, justExpired = false),
    val ytStrictEnabled: Boolean = false,
    val igStrictEnabled: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val isDeviceAdminActive: Boolean = false
) {
    val anyTimerActive: Boolean get() = ytState.isActive || igState.isActive
}

sealed interface DetoxStartOutcome {
    data object Started : DetoxStartOutcome
    data object NeedsAccessibility : DetoxStartOutcome
    data object NeedsDeviceAdmin : DetoxStartOutcome
    data object InvalidDuration : DetoxStartOutcome
}

/**
 * Bridges Compose UI state with the existing [DetoxTimerManager], [ShortsBlockerService],
 * and [AppDeviceAdminReceiver] so blocking timers stay reconciled and active.
 */
class DetoxShieldController(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
    private val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
    private val dpm =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val adminComponent = ComponentName(appContext, AppDeviceAdminReceiver::class.java)

    private val _uiState = MutableStateFlow(DetoxShieldUiState())
    val uiState: StateFlow<DetoxShieldUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val currentElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)

        val ytState = DetoxTimerManager.reconcileTimer(
            storage = storage,
            platform = Platform.YOUTUBE,
            currentElapsed = currentElapsed,
            bootCount = bootCount,
            persistCheckpoint = true
        )
        val igState = DetoxTimerManager.reconcileTimer(
            storage = storage,
            platform = Platform.INSTAGRAM,
            currentElapsed = currentElapsed,
            bootCount = bootCount,
            persistCheckpoint = true
        )

        val ytStrictEnabled = DetoxTimerManager.isStrictModeEnabled(storage, Platform.YOUTUBE)
        val igStrictEnabled = DetoxTimerManager.isStrictModeEnabled(storage, Platform.INSTAGRAM)
        val ytDetoxStrict = ytState.isActive && ytStrictEnabled &&
            !FocusEngineCoordinator.isFocusOwnedYoutubeDetox(appContext)
        val igDetoxStrict = igState.isActive && igStrictEnabled
        ShortsBlockerService.updateCachedDetoxStrictState(ytDetoxStrict || igDetoxStrict)

        _uiState.update {
            DetoxShieldUiState(
                ytState = ytState,
                igState = igState,
                ytStrictEnabled = ytStrictEnabled,
                igStrictEnabled = igStrictEnabled,
                isAccessibilityEnabled = isAccessibilityServiceEnabled(
                    appContext,
                    ShortsBlockerService::class.java
                ),
                isDeviceAdminActive = dpm.isAdminActive(adminComponent)
            )
        }
    }

    fun persistCheckpoints() {
        val currentElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        for (platform in Platform.entries) {
            DetoxTimerManager.reconcileTimer(
                storage = storage,
                platform = platform,
                currentElapsed = currentElapsed,
                bootCount = bootCount,
                persistCheckpoint = true
            )
        }
    }

    fun setStrictMode(platform: Platform, enabled: Boolean) {
        if (!enabled) {
            val active = DetoxTimerManager.reconcileTimer(
                storage = storage,
                platform = platform,
                currentElapsed = SystemClock.elapsedRealtime(),
                bootCount = DetoxTimerManager.getCurrentBootCount(appContext),
                persistCheckpoint = false
            ).isActive
            if (active) {
                refresh()
                return
            }
        }
        prefs.edit { putBoolean(platform.strictModeKey, enabled) }
        refresh()
    }

    fun requestStartTimer(platform: Platform, durationMillis: Long): DetoxStartOutcome {
        if (!isAccessibilityServiceEnabled(appContext, ShortsBlockerService::class.java)) {
            refresh()
            return DetoxStartOutcome.NeedsAccessibility
        }
        if (durationMillis <= 0L) {
            return DetoxStartOutcome.InvalidDuration
        }
        val strictEnabled = DetoxTimerManager.isStrictModeEnabled(storage, platform)
        if (strictEnabled && !dpm.isAdminActive(adminComponent)) {
            refresh()
            return DetoxStartOutcome.NeedsDeviceAdmin
        }
        val started = DetoxTimerManager.startTimer(
            storage = storage,
            platform = platform,
            durationMillis = durationMillis,
            currentElapsed = SystemClock.elapsedRealtime(),
            bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        )
        refresh()
        return if (started) DetoxStartOutcome.Started else DetoxStartOutcome.InvalidDuration
    }

    fun startTimerDirectlyAfterAdminGranted(platform: Platform, durationMillis: Long): Boolean {
        val started = DetoxTimerManager.startTimer(
            storage = storage,
            platform = platform,
            durationMillis = durationMillis,
            currentElapsed = SystemClock.elapsedRealtime(),
            bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        )
        refresh()
        return started
    }

    fun cancelTimer(platform: Platform) {
        if (DetoxTimerManager.isStrictModeEnabled(storage, platform)) {
            // Preserve strict mode lock guarantee when strict mode is enabled.
            refresh()
            return
        }
        DetoxTimerManager.cancelTimer(storage, platform)
        refresh()
    }

    fun isDeviceAdminActive(): Boolean = dpm.isAdminActive(adminComponent)

    fun createDeviceAdminIntent(): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                appContext.getString(R.string.device_admin_explanation)
            )
        }

    fun createAccessibilityIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    companion object {
        fun isAccessibilityServiceEnabled(
            context: Context,
            service: Class<out AccessibilityService>
        ): Boolean {
            val accessibilityEnabled = try {
                Settings.Secure.getInt(
                    context.applicationContext.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED
                )
            } catch (_: Settings.SettingNotFoundException) {
                0
            }

            if (accessibilityEnabled != 1) return false

            val settingValue = Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val expectedComponent = ComponentName(context, service)
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(settingValue)
            while (splitter.hasNext()) {
                val enabledComponent = ComponentName.unflattenFromString(splitter.next())
                if (enabledComponent == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}
