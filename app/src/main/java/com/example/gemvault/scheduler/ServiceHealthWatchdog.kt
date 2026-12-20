package com.example.gemvault.scheduler

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.gemvault.DetoxShieldController
import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.MainActivity
import com.example.gemvault.R
import com.example.gemvault.ShortsBlockerService
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.UsageStatsStitcher
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

data class OemBatteryGuideInfo(
    val vendorTitle: String,
    val steps: List<String>
)

/**
 * Provides device-specific 2-tap anti-kill instructions tailored for aggressive OEM battery savers.
 */
object OemBatteryGuide {

    fun forManufacturer(rawManufacturer: String = Build.MANUFACTURER.orEmpty()): OemBatteryGuideInfo {
        val m = rawManufacturer.trim().lowercase(Locale.ROOT)
        return when {
            m.contains("motorola") || m.contains("moto") || m.contains("lenovo") -> OemBatteryGuideInfo(
                vendorTitle = "Motorola / MyUX Battery Guard",
                steps = listOf(
                    "Open App Battery Usage -> tap the \"Allow background usage\" text row (not the switch) -> select Unrestricted.",
                    "Open Settings -> Battery -> turn OFF Adaptive Battery so long Focus sessions & schedules are not killed overnight."
                )
            )
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemBatteryGuideInfo(
                vendorTitle = "Xiaomi / HyperOS / MIUI Anti-Kill",
                steps = listOf(
                    "Enable Autostart inside Security -> Permissions -> Autostart -> GemVault.",
                    "Set App Info -> Battery saver to \"No restrictions\", then tap the padlock icon in Recents to pin GemVault."
                )
            )
            m.contains("samsung") -> OemBatteryGuideInfo(
                vendorTitle = "Samsung One UI Battery Guard",
                steps = listOf(
                    "Open Device care -> Battery -> Background usage limits -> Never auto sleeping apps -> add GemVault.",
                    "Open App Info -> Battery -> select Unrestricted."
                )
            )
            m.contains("vivo") || m.contains("iqoo") || m.contains("oppo") ||
                m.contains("realme") || m.contains("oneplus") -> OemBatteryGuideInfo(
                vendorTitle = "ColorOS / OxygenOS / Funtouch Anti-Kill",
                steps = listOf(
                    "Open App Info -> Battery usage -> enable \"Allow background activity\" and \"Allow auto-launch\".",
                    "Open Recents and Lock GemVault so background monitoring is preserved."
                )
            )
            else -> OemBatteryGuideInfo(
                vendorTitle = "Android Background Survival",
                steps = listOf(
                    "Open App Battery Usage -> choose Unrestricted background execution.",
                    "Disable battery hibernation for GemVault if accessibility stops after sleep."
                )
            )
        }
    }
}

/**
 * 15-minute WorkManager watchdog detecting silent OEM kills of [ShortsBlockerService] and
 * firing at most one daily actionable notification when monitored distraction usage crosses 10m.
 */
object ServiceHealthWatchdog {

    private const val WORK_NAME = "gemvault_service_health_watchdog"
    private const val PREFS_NAME = "gemvault_watchdog_prefs"
    private const val KEY_BANKING_PAUSED_AT_MS = "banking_paused_at_ms"
    private const val KEY_LAST_ALERT_DAY = "last_watchdog_alert_day"
    private const val BANKING_GRACE_MS = 30 * 60_000L
    private const val CHANNEL_HEALTH = "gemvault_service_health"
    const val MONITORED_THRESHOLD_MS = 10 * 60_000L

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<ServiceHealthWorker>(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun markPausedForBanking(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_BANKING_PAUSED_AT_MS, System.currentTimeMillis())
            .apply()
    }

    fun clearBankingPause(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_BANKING_PAUSED_AT_MS)
            .apply()
    }

    fun isInBankingPauseWindow(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val pausedAt = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_BANKING_PAUSED_AT_MS, 0L)
        return pausedAt > 0L && (nowMs - pausedAt) in 0L until BANKING_GRACE_MS
    }

    suspend fun evaluateAndAlertIfNeeded(context: Context): Boolean {
        val appContext = context.applicationContext
        if (DetoxShieldController.isAccessibilityServiceEnabled(appContext, ShortsBlockerService::class.java)) {
            clearBankingPause(appContext)
            return false
        }

        if (isInBankingPauseWindow(appContext)) return false
        if (!UsageStatsStitcher.hasUsageAccess(appContext)) return false

        val prefs = UserPreferencesRepository.create(appContext).userPreferences.first()
        val db = GemVaultDatabase.getInstance(appContext)
        val shortFormActive = db.shortFormRuleDao().getAll().any { it.isEnabled }
        val limits = db.appLimitDao().observeEnabled().first()
        val webActive = prefs.blockWebsitesEnabled &&
            db.websiteRuleDao().getAll().any { it.ruleType == WebsiteRuleType.BLOCK }
        val hasMonitoredProtection = shortFormActive ||
            limits.isNotEmpty() ||
            prefs.youtubeStudyModeEnabled ||
            prefs.browserStudyModeEnabled ||
            prefs.adultContentFilterEnabled ||
            webActive

        if (!hasMonitoredProtection) return false

        val monitoredPkgs = buildSet {
            add(ShortsDetectionRules.YOUTUBE_PACKAGE)
            add(ShortsDetectionRules.INSTAGRAM_PACKAGE)
            add(ShortsDetectionRules.FACEBOOK_PACKAGE)
            add(ShortsDetectionRules.SNAPCHAT_PACKAGE)
            limits.forEach { add(it.packageName) }
            if (prefs.browserStudyModeEnabled || prefs.adultContentFilterEnabled || webActive) {
                addAll(ExternalDetectionRules.loadFromAssets(appContext).browserUrlBarIds.keys)
            }
        }

        val recentWindowMs = 20 * 60_000L
        val recentUsage = queryRecentWindowUsage(appContext, recentWindowMs)
        val hasExcessUsage = monitoredPkgs.any { pkg -> (recentUsage[pkg] ?: 0L) >= MONITORED_THRESHOLD_MS }
        if (!hasExcessUsage) return false

        val todayKey = LocalDate.now().toString()
        val watchdogPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (watchdogPrefs.getString(KEY_LAST_ALERT_DAY, null) == todayKey) {
            return false
        }

        if (firePausedSystemNotification(appContext)) {
            watchdogPrefs.edit().putString(KEY_LAST_ALERT_DAY, todayKey).apply()
            return true
        }
        return false
    }

    private fun queryRecentWindowUsage(context: Context, lookbackMs: Long): Map<String, Long> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val nowMs = System.currentTimeMillis()
        val startMs = (nowMs - lookbackMs).coerceAtLeast(0L)
        val queryStartMs = (startMs - 60 * 60_000L).coerceAtLeast(0L)
        val events = runCatching { usm.queryEvents(queryStartMs, nowMs) }.getOrNull() ?: return emptyMap()

        val activeStarts = HashMap<String, Long>()
        val totals = HashMap<String, Long>()
        val event = UsageEvents.Event()

        fun creditInterval(pkg: String, rawStartMs: Long, rawEndMs: Long) {
            if (rawEndMs < rawStartMs) return
            val clampedStart = maxOf(rawStartMs, startMs)
            val clampedEnd = minOf(rawEndMs, nowMs)
            val delta = (clampedEnd - clampedStart).coerceAtLeast(0L)
            if (delta > 0L) {
                totals[pkg] = (totals[pkg] ?: 0L) + delta
            }
        }

        while (events.hasNextEvent()) {
            if (!events.getNextEvent(event)) break
            val pkg = event.packageName.orEmpty()
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (pkg.isBlank()) continue
                    val key = "$pkg/${event.className.orEmpty()}"
                    activeStarts[key] = event.timeStamp
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    if (pkg.isBlank()) continue
                    val key = "$pkg/${event.className.orEmpty()}"
                    val began = activeStarts.remove(key) ?: continue
                    creditInterval(pkg, began, event.timeStamp)
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN,
                UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    activeStarts.forEach { (k, began) ->
                        val p = k.substringBefore('/')
                        creditInterval(p, began, event.timeStamp)
                    }
                    activeStarts.clear()
                }
            }
        }
        if (powerManager?.isInteractive == true) {
            activeStarts.forEach { (k, began) ->
                val p = k.substringBefore('/')
                creditInterval(p, began, nowMs)
            }
        }
        return totals
    }

    @SuppressLint("MissingPermission")
    private fun firePausedSystemNotification(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_HEALTH,
                "Service Health Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts if Android battery optimization paused GemVault protection."
            }
        )

        val fixIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, "service_health")
        }
        val pi = PendingIntent.getActivity(
            context,
            6401,
            fixIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_HEALTH)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("GemVault protection paused by system — Tap to fix")
            .setContentText("Re-enable Accessibility & disable battery restrictions to stay protected.")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        nm.notify(6401, notification)
        return true
    }
}

class ServiceHealthWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        ServiceHealthWatchdog.evaluateAndAlertIfNeeded(applicationContext)
        return Result.success()
    }
}
