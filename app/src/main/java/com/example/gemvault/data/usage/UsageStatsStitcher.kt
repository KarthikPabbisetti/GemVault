package com.example.gemvault.data.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class UsageEventRecord(
    val packageName: String,
    val className: String?,
    val eventType: Int,
    val timeStamp: Long
)

data class StitchedPackageUsage(
    val packageName: String,
    val foregroundMs: Long,
    val launchCount: Int
)

/**
 * Exact local-midnight UsageStats event stitcher using [UsageStatsManager.queryEvents]
 * (and [UsageEventsQuery.Builder] on API 35+), avoiding `INTERVAL_DAILY` bucket drift and
 * closing all open activities on screen-off/keyguard/shutdown to prevent phantom screen time.
 */
object UsageStatsStitcher {

    const val LOOKBACK_MS = 60 * 60_000L

    const val EVENT_ACTIVITY_RESUMED = UsageEvents.Event.ACTIVITY_RESUMED
    const val EVENT_ACTIVITY_PAUSED = UsageEvents.Event.ACTIVITY_PAUSED
    const val EVENT_ACTIVITY_STOPPED = UsageEvents.Event.ACTIVITY_STOPPED
    const val EVENT_SCREEN_NON_INTERACTIVE = UsageEvents.Event.SCREEN_NON_INTERACTIVE
    const val EVENT_KEYGUARD_SHOWN = UsageEvents.Event.KEYGUARD_SHOWN
    const val EVENT_DEVICE_SHUTDOWN = UsageEvents.Event.DEVICE_SHUTDOWN
    const val EVENT_DEVICE_STARTUP = 27

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun localDayBounds(
        day: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Long, Long> {
        val start = day.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to end
    }

    /**
     * Queries and stitches foreground usage for [day] up to `min(nowMs, endOfDayMs)`.
     */
    fun queryAndStitchForDay(
        context: Context,
        day: LocalDate,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<String, StitchedPackageUsage> {
        if (!hasUsageAccess(context)) return emptyMap()
        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return emptyMap()
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        val (startOfDayMs, endOfDayMs) = localDayBounds(day, zoneId)
        val endWindowMs = minOf(nowMs, endOfDayMs)
        if (endWindowMs <= startOfDayMs) return emptyMap()

        val isToday = day == Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val queryBeginMs = (startOfDayMs - LOOKBACK_MS).coerceAtLeast(0L)
        val queryEndMs = if (isToday) endWindowMs else minOf(nowMs, endOfDayMs + LOOKBACK_MS)
        val rawEvents = queryEventRecords(usageStatsManager, queryBeginMs, queryEndMs)
        val isInteractiveAtEnd = if (isToday) (powerManager?.isInteractive == true) else false

        return stitchEvents(
            events = rawEvents,
            startOfLocalDayMs = startOfDayMs,
            endOfWindowMs = endWindowMs,
            isScreenInteractiveAtEnd = isInteractiveAtEnd
        )
    }

    private fun queryEventRecords(
        usageStatsManager: UsageStatsManager,
        beginMs: Long,
        endMs: Long
    ): List<UsageEventRecord> {
        val usageEvents = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val query = UsageEventsQuery.Builder(beginMs, endMs)
                .setEventTypes(
                    EVENT_ACTIVITY_RESUMED,
                    EVENT_ACTIVITY_PAUSED,
                    EVENT_ACTIVITY_STOPPED,
                    EVENT_SCREEN_NON_INTERACTIVE,
                    EVENT_KEYGUARD_SHOWN,
                    EVENT_DEVICE_SHUTDOWN,
                    EVENT_DEVICE_STARTUP
                )
                .build()
            usageStatsManager.queryEvents(query)
        } else {
            usageStatsManager.queryEvents(beginMs, endMs)
        } ?: return emptyList()

        val result = ArrayList<UsageEventRecord>(256)
        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            if (!usageEvents.getNextEvent(event)) break
            val pkg = event.packageName.orEmpty()
            result.add(
                UsageEventRecord(
                    packageName = pkg,
                    className = event.className,
                    eventType = event.eventType,
                    timeStamp = event.timeStamp
                )
            )
        }
        return result
    }

    /**
     * Pure deterministic stitching algorithm operating on event records.
     * - Maintains active map keyed by `"$packageName/$className"`.
     * - Clamps resume times with `max(event.timeStamp, startOfLocalDayMs)`.
     * - Closes open activities on `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED` with bounded positive delta.
     * - Immediately closes ALL open activities on `SCREEN_NON_INTERACTIVE`, `KEYGUARD_SHOWN`,
     *   or `DEVICE_SHUTDOWN` to eliminate overnight phantom screen time.
     * - Clamps remaining still-open activities to [endOfWindowMs] only when
     *   [isScreenInteractiveAtEnd] is `true`.
     * - Guards safely against negative or out-of-order timestamps.
     */
    fun stitchEvents(
        events: List<UsageEventRecord>,
        startOfLocalDayMs: Long,
        endOfWindowMs: Long,
        isScreenInteractiveAtEnd: Boolean
    ): Map<String, StitchedPackageUsage> {
        if (endOfWindowMs <= startOfLocalDayMs) return emptyMap()

        val activeByComponent = HashMap<String, Long>()
        val intervalsByPkg = HashMap<String, MutableList<Pair<Long, Long>>>()
        val launchCountByPkg = HashMap<String, Int>()

        fun recordInterval(pkg: String, rawStartMs: Long, rawEndMs: Long) {
            if (rawEndMs < rawStartMs) return
            val clampedStart = maxOf(rawStartMs, startOfLocalDayMs)
            val clampedEnd = minOf(rawEndMs, endOfWindowMs)
            if (clampedEnd > clampedStart) {
                intervalsByPkg.getOrPut(pkg) { mutableListOf() }.add(clampedStart to clampedEnd)
            }
        }

        fun closeEntry(componentKey: String, closeTimestampMs: Long) {
            val startTs = activeByComponent[componentKey] ?: return
            if (closeTimestampMs < startTs) {
                // Out-of-order stale pause/stop event: discard safely without deleting active session
                return
            }
            activeByComponent.remove(componentKey)
            recordInterval(componentKey.substringBefore('/'), startTs, closeTimestampMs)
        }

        fun closeAllOpen(closeTimestampMs: Long) {
            if (activeByComponent.isEmpty()) return
            val keys = activeByComponent.keys.toList()
            for (key in keys) {
                closeEntry(key, closeTimestampMs)
            }
        }

        for (event in events) {
            val ts = event.timeStamp
            if (ts < 0L) continue

            when (event.eventType) {
                EVENT_ACTIVITY_RESUMED -> {
                    val pkg = event.packageName
                    if (pkg.isBlank()) continue
                    val key = "$pkg/${event.className.orEmpty()}"
                    if (ts > endOfWindowMs) continue

                    val existingStart = activeByComponent[key]
                    if (existingStart == null) {
                        activeByComponent[key] = ts
                        if (ts >= startOfLocalDayMs) {
                            launchCountByPkg[pkg] = (launchCountByPkg[pkg] ?: 0) + 1
                        }
                    } else if (ts >= existingStart) {
                        // Consecutive resume for same component: record prior interval safely
                        recordInterval(pkg, existingStart, ts)
                        activeByComponent[key] = ts
                    }
                    // Out-of-order older RESUMED while a newer RESUMED is active is safely ignored.
                }

                EVENT_ACTIVITY_PAUSED,
                EVENT_ACTIVITY_STOPPED -> {
                    val pkg = event.packageName
                    if (pkg.isBlank()) continue
                    val key = "$pkg/${event.className.orEmpty()}"
                    closeEntry(key, ts)
                }

                EVENT_SCREEN_NON_INTERACTIVE,
                EVENT_KEYGUARD_SHOWN,
                EVENT_DEVICE_SHUTDOWN -> {
                    closeAllOpen(ts)
                }

                EVENT_DEVICE_STARTUP -> {
                    activeByComponent.clear()
                }
            }
        }

        if (isScreenInteractiveAtEnd) {
            closeAllOpen(endOfWindowMs)
        } else {
            activeByComponent.clear()
        }

        val result = LinkedHashMap<String, StitchedPackageUsage>(intervalsByPkg.size)
        for ((pkg, intervals) in intervalsByPkg) {
            val mergedMs = mergeIntervalsTotalMs(intervals)
            if (mergedMs > 0L) {
                result[pkg] = StitchedPackageUsage(
                    packageName = pkg,
                    foregroundMs = mergedMs,
                    launchCount = launchCountByPkg[pkg] ?: 0
                )
            }
        }
        return result
    }

    private fun mergeIntervalsTotalMs(intervals: List<Pair<Long, Long>>): Long {
        if (intervals.isEmpty()) return 0L
        val sorted = intervals.sortedBy { it.first }
        var total = 0L
        var curStart = sorted[0].first
        var curEnd = sorted[0].second
        for (i in 1 until sorted.size) {
            val (nextStart, nextEnd) = sorted[i]
            if (nextStart <= curEnd) {
                if (nextEnd > curEnd) curEnd = nextEnd
            } else {
                total += (curEnd - curStart)
                curStart = nextStart
                curEnd = nextEnd
            }
        }
        total += (curEnd - curStart)
        return total
    }
}
