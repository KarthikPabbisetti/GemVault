package com.example.gemvault.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.data.local.DirectBootLockMath
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserStorageAvailability
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.scheduler.ServiceHealthWatchdog

/**
 * Direct-Boot-aware broadcast receiver (`android:directBootAware="true"`) handling
 * `LOCKED_BOOT_COMPLETED`, `BOOT_COMPLETED`, time/timezone shifts, and package reinstalls.
 *
 * CRITICAL ANDROID 15/16 COMPLIANCE: Never starts foreground services (`mediaPlayback` /
 * `specialUse` / `dataSync`) from boot broadcasts; delegates post-unlock Room/Alarm
 * reconciliation to WorkManager.
 */
class BootPersistenceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext

        when (action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                // Credential-encrypted storage is still locked: reconcile strict locks strictly in DE storage.
                DirectBootLockStore.reconcileAll(appContext)
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                DirectBootLockStore.reconcileAll(appContext)
                if (UserStorageAvailability.isCredentialStorageAvailable(appContext)) {
                    reconcileDetoxPrefs(appContext)
                    enqueueReconciliationWork(appContext, reinstalledPackage = null)
                }
            }
            Intent.ACTION_PACKAGE_ADDED -> {
                val pkg = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
                if (UserStorageAvailability.isCredentialStorageAvailable(appContext)) {
                    enqueueReconciliationWork(appContext, reinstalledPackage = pkg)
                }
            }
        }
    }

    private fun reconcileDetoxPrefs(context: Context) {
        val prefs = context.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val storage = DetoxTimerManager.SharedPrefsStorage(prefs)
        val elapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(context)
        DetoxTimerManager.reconcileTimer(
            storage = storage,
            platform = DetoxTimerManager.Platform.YOUTUBE,
            currentElapsed = elapsed,
            bootCount = bootCount,
            persistCheckpoint = true
        )
        DetoxTimerManager.reconcileTimer(
            storage = storage,
            platform = DetoxTimerManager.Platform.INSTAGRAM,
            currentElapsed = elapsed,
            bootCount = bootCount,
            persistCheckpoint = true
        )
    }

    companion object {
        fun enqueueReconciliationWork(context: Context, reinstalledPackage: String?) {
            val appContext = context.applicationContext
            val input = if (reinstalledPackage != null) {
                workDataOf(BootReconciliationWorker.KEY_REINSTALLED_PKG to reinstalledPackage)
            } else {
                workDataOf()
            }
            val request = OneTimeWorkRequestBuilder<BootReconciliationWorker>()
                .setInputData(input)
                .build()
            val workName = if (reinstalledPackage != null) {
                "gemvault_reinstall_$reinstalledPackage"
            } else {
                "gemvault_boot_reconcile"
            }
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                workName,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}

internal suspend fun reconcileStrictLockStores(
    context: Context,
    currentElapsedMs: Long = SystemClock.elapsedRealtime(),
    nowWallMs: Long = System.currentTimeMillis(),
    currentBootCount: Int = DetoxTimerManager.getCurrentBootCount(context)
) {
    val appContext = context.applicationContext
    if (!UserStorageAvailability.isCredentialStorageAvailable(appContext)) {
        return
    }
    val db = GemVaultDatabase.getInstance(appContext)
    val activeDirectBootLocks = DirectBootLockStore.reconcileAll(
        appContext,
        currentElapsedMs = currentElapsedMs,
        nowWallMs = nowWallMs,
        currentBootCount = currentBootCount
    )
    val activeIds = activeDirectBootLocks.map { it.lockId }.toSet()
    val dbLocks = db.strictLockStateDao().getAllActive()

    for (lock in dbLocks) {
        if (lock.lockId in activeIds) continue
        val candidate = DirectBootLockSnapshot(
            lockId = lock.lockId,
            sourceType = lock.sourceType,
            sourceId = lock.sourceId,
            startWallMs = lock.startWallMs,
            startElapsedRealtimeMs = lock.startElapsedRealtimeMs,
            lastKnownElapsedRealtimeMs = lock.startElapsedRealtimeMs,
            lastKnownWallMs = lock.startWallMs,
            durationMs = lock.durationMs,
            bootCountAtStart = lock.bootCountAtStart,
            accumulatedPreRebootMs = lock.accumulatedPreRebootMs,
            hideHomeScreen = lock.hideHomeScreen,
            blockSplitScreen = lock.blockSplitScreen,
            blockFloatingWindow = lock.blockFloatingWindow,
            uninstallProtected = lock.uninstallProtected
        )
        val restored = DirectBootLockMath.reconcile(
            candidate,
            currentElapsedMs,
            nowWallMs,
            currentBootCount
        ).updated
        if (restored == null) {
            // Missing DE state is not proof of expiry; delete only when reconciliation proves it.
            db.strictLockStateDao().deleteById(lock.lockId)
            continue
        }

        val restoredEntity = lock.copy(
            startElapsedRealtimeMs = restored.startElapsedRealtimeMs,
            bootCountAtStart = restored.bootCountAtStart,
            accumulatedPreRebootMs = restored.accumulatedPreRebootMs
        )
        db.strictLockStateDao().upsert(restoredEntity)
        DirectBootLockStore.upsertLock(
            appContext,
            restoredEntity,
            nowElapsedMs = restored.lastKnownElapsedRealtimeMs,
            nowWallMs = restored.lastKnownWallMs
        )
    }

    val updatedLocks = activeDirectBootLocks.map { snap ->
        StrictLockStateEntity(
            lockId = snap.lockId,
            sourceType = snap.sourceType,
            sourceId = snap.sourceId,
            startWallMs = snap.startWallMs,
            startElapsedRealtimeMs = snap.startElapsedRealtimeMs,
            durationMs = snap.durationMs,
            bootCountAtStart = snap.bootCountAtStart,
            accumulatedPreRebootMs = snap.accumulatedPreRebootMs,
            hideHomeScreen = snap.hideHomeScreen,
            blockSplitScreen = snap.blockSplitScreen,
            blockFloatingWindow = snap.blockFloatingWindow,
            uninstallProtected = snap.uninstallProtected
        )
    }
    updatedLocks.forEach { db.strictLockStateDao().upsert(it) }
}

class BootReconciliationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!UserStorageAvailability.isCredentialStorageAvailable(applicationContext)) {
            return Result.retry()
        }
        val db = GemVaultDatabase.getInstance(applicationContext)
        reconcileStrictLockStores(applicationContext)

        val reinstalledPkg = inputData.getString(KEY_REINSTALLED_PKG)
        if (!reinstalledPkg.isNullOrBlank()) {
            // Re-affirm package-keyed daily limit rule immediately upon reinstallation.
            val existingLimit = db.appLimitDao().getByPackage(reinstalledPkg)
            if (existingLimit != null && existingLimit.strictLockedUntilMs > System.currentTimeMillis()) {
                db.appLimitDao().setEnabled(reinstalledPkg, true)
            }
        }

        ScheduleAlarmManager.reconcileActiveScheduleStatuses(applicationContext)
        ServiceHealthWatchdog.schedulePeriodic(applicationContext)
        return Result.success()
    }

    companion object {
        const val KEY_REINSTALLED_PKG = "reinstalled_package"
    }
}
