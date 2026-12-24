package com.example.gemvault

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.UserStorageAvailability

class AppDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        val appContext = context.applicationContext
        val isUninstallProtected = isProtectionActive(appContext)
        if (isUninstallProtected) {
            ShortsBlockerService.triggerAntiTamperFailSafe()
            return "GemVault Uninstall Protection is active. Deactivating Device Admin is blocked until your active focus session or strict lock ends."
        }
        return "Deactivating Device Admin allows GemVault to be uninstalled while Strict Mode timers are running."
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
    }

    private fun isProtectionActive(appContext: Context): Boolean {
        if (runCatching { DirectBootLockStore.isUninstallProtectedInDirectBoot(appContext) }.getOrDefault(false)) {
            return true
        }
        if (runCatching { DirectBootLockStore.hasActiveStrictLock(appContext) }.getOrDefault(false)) {
            return true
        }
        if (UserStorageAvailability.isCredentialStorageAvailable(appContext)) {
            val prefs = runCatching {
                appContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
            if (prefs != null) {
                val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
                val elapsed = SystemClock.elapsedRealtime()
                val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
                val ytStrict = DetoxTimerManager.isStrictModeEnabled(storage, DetoxTimerManager.Platform.YOUTUBE) &&
                    DetoxTimerManager.reconcileTimer(
                        storage, DetoxTimerManager.Platform.YOUTUBE, elapsed, bootCount, persistCheckpoint = false
                    ).isActive
                val igStrict = DetoxTimerManager.isStrictModeEnabled(storage, DetoxTimerManager.Platform.INSTAGRAM) &&
                    DetoxTimerManager.reconcileTimer(
                        storage, DetoxTimerManager.Platform.INSTAGRAM, elapsed, bootCount, persistCheckpoint = false
                    ).isActive
                if (ytStrict || igStrict) return true
            }
            if (runCatching { BlockerEngineCoordinator.getInstance(appContext).isAntiTamperActiveInMemory() }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }
}