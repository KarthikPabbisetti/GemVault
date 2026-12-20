package com.example.gemvault.data.usage

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Archives daily stitched UsageStats totals into Room's `daily_usage_snapshots` so historical
 * insights survive past Android's ~7-day event retention window.
 */
class UsageRollupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            syncRecentDaysToRoom(applicationContext, daysBack = 7)
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "gemvault_nightly_usage_rollup"

        suspend fun syncRecentDaysToRoom(
            context: Context,
            daysBack: Int = 7
        ) = withContext(Dispatchers.IO) {
            val db = GemVaultDatabase.getInstance(context)
            AppCategoryClassifier.ensureDefaultsSeeded(db.appCategoryDao())
            if (!UsageStatsStitcher.hasUsageAccess(context)) return@withContext

            val categories = db.appCategoryDao().observeAll().first().associateBy { it.packageName }
            val usageDao = db.dailyUsageSnapshotDao()
            val zoneId = ZoneId.systemDefault()
            val nowInstant = Instant.now()
            val nowMs = nowInstant.toEpochMilli()
            val today = nowInstant.atZone(zoneId).toLocalDate()

            for (offset in daysBack downTo 0) {
                val day = today.minusDays(offset.toLong())
                val dayKey = day.toString()
                val stitched = UsageStatsStitcher.queryAndStitchForDay(
                    context = context,
                    day = day,
                    nowMs = nowMs,
                    zoneId = zoneId
                )
                if (stitched.isEmpty()) continue

                val existingMap = usageDao.observeForDay(dayKey).first().associateBy { it.packageName }
                val entities = stitched.values.map { item ->
                    val existing = existingMap[item.packageName]
                    val bucket = AppCategoryClassifier.resolveBucket(item.packageName, categories, context)
                    val preservedForegroundMs = if (offset >= 1 && existing != null) {
                        maxOf(item.foregroundMs, existing.foregroundMs)
                    } else {
                        item.foregroundMs
                    }
                    val preservedLaunches = if (offset >= 1 && existing != null) {
                        maxOf(item.launchCount, existing.launchCount)
                    } else {
                        item.launchCount
                    }
                    DailyUsageSnapshotEntity(
                        dayKey = dayKey,
                        packageName = item.packageName,
                        foregroundMs = preservedForegroundMs,
                        launchCount = preservedLaunches,
                        blockedAttemptCount = existing?.blockedAttemptCount ?: 0,
                        bucketSnapshot = bucket,
                        lastSyncedMs = nowMs
                    )
                }
                usageDao.upsertAllUsagePreservingBlockedAttempts(entities)
            }
        }

        fun scheduleNightlyRollup(context: Context) {
            val now = LocalDateTime.now()
            var nextRun = now.toLocalDate().atTime(0, 5)
            if (!nextRun.isAfter(now)) {
                nextRun = nextRun.plusDays(1)
            }
            val initialDelayMinutes = Duration.between(now, nextRun).toMinutes().coerceAtLeast(1L)

            val request = PeriodicWorkRequestBuilder<UsageRollupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(initialDelayMinutes, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
