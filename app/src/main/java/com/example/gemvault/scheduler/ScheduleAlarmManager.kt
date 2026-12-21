package com.example.gemvault.scheduler

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.MainActivity
import com.example.gemvault.R
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.StreakCalculator
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.service.FocusChimePlayer
import com.example.gemvault.service.FocusDndManager
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

data class ScheduleWindowTrigger(
    val startEpochMs: Long,
    val endEpochMs: Long
)

/**
 * Pure schedule date/time occurrence math for Recurring, Night Mode, and One-Time focus routines.
 */
object ScheduleTriggerCalculator {

    fun isValidTimeRange(startMinuteOfDay: Int, endMinuteOfDay: Int): Boolean =
        startMinuteOfDay in 0..1439 &&
            endMinuteOfDay in 0..1439 &&
            startMinuteOfDay != endMinuteOfDay

    fun computeUpcomingWindow(
        schedule: ScheduleEntity,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ScheduleWindowTrigger? {
        if (!schedule.isEnabled) return null
        val nowEpochMs = now.atZone(zone).toInstant().toEpochMilli()
        val snoozedUntil = schedule.snoozedUntilMs
        if (snoozedUntil != null && snoozedUntil > nowEpochMs) {
            // Re-evaluate from when snooze expires.
            val afterSnooze = LocalDateTime.ofInstant(Instant.ofEpochMilli(snoozedUntil), zone)
            val window = computeWindowFrom(schedule, afterSnooze, snoozedUntil, zone) ?: return null
            return if (window.startEpochMs < snoozedUntil && snoozedUntil < window.endEpochMs) {
                window.copy(startEpochMs = snoozedUntil)
            } else {
                window
            }
        }
        return computeWindowFrom(schedule, now, nowEpochMs, zone)
    }

    private fun computeWindowFrom(
        schedule: ScheduleEntity,
        searchFrom: LocalDateTime,
        nowEpochMs: Long,
        zone: ZoneId
    ): ScheduleWindowTrigger? {
        if (!isValidTimeRange(schedule.startMinuteOfDay, schedule.endMinuteOfDay)) return null
        val startTime = LocalTime.of(
            (schedule.startMinuteOfDay / 60).coerceIn(0, 23),
            (schedule.startMinuteOfDay % 60).coerceIn(0, 59)
        )
        val endTime = LocalTime.of(
            (schedule.endMinuteOfDay / 60).coerceIn(0, 23),
            (schedule.endMinuteOfDay % 60).coerceIn(0, 59)
        )
        val wrapsMidnight = schedule.endMinuteOfDay <= schedule.startMinuteOfDay

        if (schedule.type == ScheduleType.ONE_TIME) {
            val dateKey = schedule.oneTimeDateKey
            val targetDate = if (dateKey != null) {
                runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: return null
            } else {
                searchFrom.toLocalDate()
            }
            val startDt = LocalDateTime.of(targetDate, startTime)
            val endDt = LocalDateTime.of(if (wrapsMidnight) targetDate.plusDays(1) else targetDate, endTime)
            val startMs = startDt.atZone(zone).toInstant().toEpochMilli()
            val endMs = endDt.atZone(zone).toInstant().toEpochMilli()
            return if (endMs > nowEpochMs) ScheduleWindowTrigger(startMs, endMs) else null
        }

        val bitmask = if (schedule.daysOfWeekBitmask == 0) {
            ScheduleDayBits.ALL_DAYS
        } else {
            schedule.daysOfWeekBitmask
        }

        // Start searching from yesterday in case a midnight-wrapping window is currently active.
        val baseDate = searchFrom.toLocalDate()
        for (offset in -1..8) {
            val candidateDate = baseDate.plusDays(offset.toLong())
            if (!ScheduleDayBits.includes(bitmask, candidateDate.dayOfWeek)) continue
            val startDt = LocalDateTime.of(candidateDate, startTime)
            val endDt = LocalDateTime.of(
                if (wrapsMidnight) candidateDate.plusDays(1) else candidateDate,
                endTime
            )
            val startMs = startDt.atZone(zone).toInstant().toEpochMilli()
            val endMs = endDt.atZone(zone).toInstant().toEpochMilli()
            if (endMs > nowEpochMs) {
                return ScheduleWindowTrigger(startEpochMs = startMs, endEpochMs = endMs)
            }
        }
        return null
    }
}

internal fun activeRemainingMs(window: ScheduleWindowTrigger?, nowMs: Long): Long? {
    if (window == null) return null
    if (window.startEpochMs >= window.endEpochMs) return null
    if (nowMs < window.startEpochMs || nowMs >= window.endEpochMs) return null
    return window.endEpochMs - nowMs
}

/**
 * Coordinates [AlarmManager] schedule start/end triggers with strict `canScheduleExactAlarms()`
 * compliance on Android 12–16 and graceful `setAndAllowWhileIdle` + WorkManager fallback
 * when exact alarm permission is denied (never throwing `SecurityException`).
 */
object ScheduleAlarmManager {

    const val ACTION_SCHEDULE_START = "com.example.gemvault.action.SCHEDULE_START"
    const val ACTION_SCHEDULE_END = "com.example.gemvault.action.SCHEDULE_END"
    const val EXTRA_SCHEDULE_ID = "extra_schedule_id"

    private const val FALLBACK_WORK_PREFIX = "gemvault_schedule_fallback_"
    private const val CHANNEL_SCHEDULE_ALARM = "gemvault_schedule_alarms"
    private const val CHANNEL_SCHEDULE_ALARM_SILENT = "gemvault_schedule_alarms_silent"
    private const val PREFS_SCHEDULE_SIDE_EFFECTS = "gemvault_schedule_side_effects"
    private const val KEY_SCHEDULE_DND_OWNED = "schedule_dnd_owned"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    suspend fun rearmAllFromDatabase(context: Context) {
        val appContext = context.applicationContext
        val db = GemVaultDatabase.getInstance(appContext)
        val schedules = db.scheduleDao().getAll()
        rearmAll(appContext, schedules)
    }

    fun rearmAll(context: Context, schedules: List<ScheduleEntity>) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull()
        val exactAllowed = canScheduleExactAlarms(appContext)
        val nowMs = System.currentTimeMillis()
        val nowDt = LocalDateTime.now()

        for (schedule in schedules) {
            cancelScheduleAlarms(appContext, am, wm, schedule.id)
            if (!schedule.isEnabled) continue

            val window = ScheduleTriggerCalculator.computeUpcomingWindow(schedule, nowDt) ?: continue
            if (window.startEpochMs > nowMs) {
                armAlarmSafe(
                    context = appContext,
                    am = am,
                    wm = wm,
                    exactAllowed = exactAllowed,
                    action = ACTION_SCHEDULE_START,
                    scheduleId = schedule.id,
                    requestCode = requestCodeFor(schedule.id, isEnd = false),
                    triggerAtMs = window.startEpochMs
                )
            }
            if (window.endEpochMs > nowMs) {
                armAlarmSafe(
                    context = appContext,
                    am = am,
                    wm = wm,
                    exactAllowed = exactAllowed,
                    action = ACTION_SCHEDULE_END,
                    scheduleId = schedule.id,
                    requestCode = requestCodeFor(schedule.id, isEnd = true),
                    triggerAtMs = window.endEpochMs
                )
            }
        }
    }

    fun cancelScheduleById(context: Context, scheduleId: Long) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull()
        cancelScheduleAlarms(appContext, am, wm, scheduleId)
    }

    private fun cancelScheduleAlarms(
        context: Context,
        am: AlarmManager,
        wm: WorkManager?,
        scheduleId: Long
    ) {
        val startPi = buildPendingIntent(context, ACTION_SCHEDULE_START, scheduleId, requestCodeFor(scheduleId, false))
        val endPi = buildPendingIntent(context, ACTION_SCHEDULE_END, scheduleId, requestCodeFor(scheduleId, true))
        runCatching { am.cancel(startPi) }
        runCatching { am.cancel(endPi) }
        wm?.cancelUniqueWork("${FALLBACK_WORK_PREFIX}start_$scheduleId")
        wm?.cancelUniqueWork("${FALLBACK_WORK_PREFIX}end_$scheduleId")
    }

    private fun armAlarmSafe(
        context: Context,
        am: AlarmManager,
        wm: WorkManager?,
        exactAllowed: Boolean,
        action: String,
        scheduleId: Long,
        requestCode: Int,
        triggerAtMs: Long
    ) {
        val pi = buildPendingIntent(context, action, scheduleId, requestCode)
        var exactScheduled = false
        if (exactAllowed) {
            exactScheduled = runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }.isSuccess
        }

        if (!exactScheduled) {
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
            val delayMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(5_000L)
            val suffix = if (action == ACTION_SCHEDULE_START) "start_$scheduleId" else "end_$scheduleId"
            val work = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            wm?.enqueueUniqueWork("$FALLBACK_WORK_PREFIX$suffix", ExistingWorkPolicy.REPLACE, work)
        }
    }

    private fun buildPendingIntent(
        context: Context,
        action: String,
        scheduleId: Long,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, ScheduleAlarmReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_SCHEDULE_ID, scheduleId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestCodeFor(scheduleId: Long, isEnd: Boolean): Int {
        val base = ((scheduleId and 0x0FFF_FFFFL) * 2L).toInt()
        return if (isEnd) base + 1 else base
    }

    @SuppressLint("MissingPermission")
    fun postScheduleStartNotificationIfAllowed(
        context: Context,
        schedule: ScheduleEntity,
        alarmToneLabel: String = ScheduleExtraPolicy.DEFAULT_ALARM_TONE
    ) {
        if (!schedule.ringStartAlarm) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val isSilent = alarmToneLabel.equals("Silent Banner", ignoreCase = true)
        val channelId = if (isSilent) CHANNEL_SCHEDULE_ALARM_SILENT else CHANNEL_SCHEDULE_ALARM
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                channelId,
                if (isSilent) "Focus Schedule Banners (Silent)" else "Focus Schedule Triggers",
                if (isSilent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts you when a scheduled focus block begins."
                if (isSilent) {
                    setSound(null, null)
                }
            }
        )

        val openPi = PendingIntent.getActivity(
            context,
            5100 + schedule.id.toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("extra_open_tab", "schedule")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${schedule.emoji} ${schedule.title} started")
            .setContentText("Your scheduled focus block is now active.")
            .setSilent(isSilent)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()

        nm.notify(5100 + schedule.id.toInt(), notification)
        if (!isSilent) {
            FocusChimePlayer.playShortChime(context, durationMs = 5_000L)
        }
    }

    fun isScheduleNotificationBlockingActive(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_SCHEDULE_SIDE_EFFECTS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCHEDULE_DND_OWNED, false)

    suspend fun reconcileActiveScheduleStatuses(context: Context) {
        val appContext = context.applicationContext
        val db = GemVaultDatabase.getInstance(appContext)
        val dao = db.scheduleDao()
        val schedules = dao.getAll()
        val schedulePolicies = runCatching {
            UserPreferencesRepository.create(appContext).userPreferences.first().schedulePolicies
        }.getOrDefault(emptyMap())
        val now = LocalDateTime.now()
        val nowMs = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        var anyActiveScheduleRequestsDnd = false

        for (schedule in schedules) {
            val isWindowActive = isScheduleWindowActiveNow(schedule, now)
            val lockId = "schedule_${schedule.id}"
            val extraPolicy = schedulePolicies[schedule.id]

            if (isWindowActive) {
                if (schedule.status != ScheduleStatus.ACTIVE) {
                    dao.updateStatus(schedule.id, ScheduleStatus.ACTIVE, null)
                }
                if (extraPolicy?.blockNotifications == true) {
                    anyActiveScheduleRequestsDnd = true
                }
                val needsLock = schedule.isStrict
                if (needsLock) {
                    val window = ScheduleTriggerCalculator.computeUpcomingWindow(schedule, now)
                    val remainingMs = activeRemainingMs(window, nowMs)
                    if (remainingMs == null) {
                        db.strictLockStateDao().deleteById(lockId)
                        DirectBootLockStore.removeLock(appContext, lockId)
                    } else {
                        val lock = StrictLockStateEntity(
                            lockId = lockId,
                            sourceType = "SCHEDULE",
                            sourceId = schedule.id.toString(),
                            startWallMs = nowMs,
                            startElapsedRealtimeMs = nowElapsed,
                            durationMs = remainingMs,
                            bootCountAtStart = bootCount,
                            hideHomeScreen = false,
                            uninstallProtected = schedule.isStrict,
                            blockSplitScreen = schedule.isStrict,
                            blockFloatingWindow = schedule.isStrict
                        )
                        db.strictLockStateDao().upsert(lock)
                        DirectBootLockStore.upsertLock(appContext, lock, nowElapsed, nowMs)
                    }
                } else {
                    db.strictLockStateDao().deleteById(lockId)
                    DirectBootLockStore.removeLock(appContext, lockId)
                }
            } else {
                db.strictLockStateDao().deleteById(lockId)
                DirectBootLockStore.removeLock(appContext, lockId)
                if (schedule.status == ScheduleStatus.ACTIVE) {
                    if (schedule.type == ScheduleType.ONE_TIME) {
                        dao.updateStatus(schedule.id, ScheduleStatus.ENDED, null)
                        dao.setEnabled(schedule.id, false)
                    } else {
                        dao.updateStatus(schedule.id, ScheduleStatus.SCHEDULED, null)
                    }
                    val snoozed = schedule.snoozedUntilMs?.let { it > nowMs } == true
                    if (schedule.isEnabled && !snoozed) {
                        incrementSchedulesCompletedToday(appContext, db)
                    }
                }
            }
        }

        val sideEffectPrefs = appContext.getSharedPreferences(PREFS_SCHEDULE_SIDE_EFFECTS, Context.MODE_PRIVATE)
        val wasDndOwned = sideEffectPrefs.getBoolean(KEY_SCHEDULE_DND_OWNED, false)
        if (anyActiveScheduleRequestsDnd) {
            sideEffectPrefs.edit().putBoolean(KEY_SCHEDULE_DND_OWNED, true).apply()
            FocusDndManager.enableFocusDnd(appContext)
        } else if (wasDndOwned) {
            sideEffectPrefs.edit().putBoolean(KEY_SCHEDULE_DND_OWNED, false).apply()
            val focusDndActive = FocusEngineCoordinator.getInstance(appContext)
                .runtimeState.value?.config?.ultraFocus?.blockNotifications == true
            if (!focusDndActive) {
                FocusDndManager.disableFocusDnd(appContext)
            }
        }
        rearmAll(appContext, dao.getAll())
    }

    private suspend fun incrementSchedulesCompletedToday(context: Context, db: GemVaultDatabase) {
        val todayDate = LocalDate.now()
        val today = todayDate.toString()
        val yesterday = todayDate.minusDays(1).toString()
        val streakDao = db.streakRecordDao()
        val existing = streakDao.getByDay(today)
        val yesterdayRecord = streakDao.getByDay(yesterday)
        val goalMinutes = runCatching {
            UserPreferencesRepository.create(context).userPreferences.first().dailyFocusGoalMinutes
        }.getOrDefault(480)
        val baseStreak = StreakCalculator.computeBaseStreak(yesterdayRecord)
        streakDao.upsert(
            (existing ?: StreakRecordEntity(
                dayKey = today,
                focusMinutesLogged = 0,
                dailyGoalMinutes = goalMinutes,
                goalMet = false,
                limitsRespected = true,
                schedulesCompleted = 0,
                currentStreakCount = baseStreak
            )).let {
                it.copy(
                    dailyGoalMinutes = goalMinutes,
                    schedulesCompleted = it.schedulesCompleted + 1
                )
            }
        )
    }
}

class ScheduleAlarmReceiver : BroadcastReceiver() {

    private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext

        receiverScope.launch {
            try {
                withTimeout(8_000L) {
                    val db = GemVaultDatabase.getInstance(appContext)
                    when (action) {
                        ScheduleAlarmManager.ACTION_SCHEDULE_START -> {
                            val id = intent.getLongExtra(ScheduleAlarmManager.EXTRA_SCHEDULE_ID, -1L)
                            val schedule = if (id > 0L) db.scheduleDao().getById(id) else null
                            if (schedule != null && isScheduleWindowActiveNow(schedule)) {
                                val tone = runCatching {
                                    UserPreferencesRepository.create(appContext)
                                        .userPreferences.first().schedulePolicies[id]?.alarmToneLabel
                                }.getOrNull() ?: ScheduleExtraPolicy.DEFAULT_ALARM_TONE
                                ScheduleAlarmManager.postScheduleStartNotificationIfAllowed(appContext, schedule, tone)
                            }
                            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
                        }
                        ScheduleAlarmManager.ACTION_SCHEDULE_END -> {
                            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                pendingResult.finish()
                receiverScope.cancel()
            }
        }
    }
}

class ScheduleExactAlarmPermissionReceiver : BroadcastReceiver() {

    private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
            return
        }
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        receiverScope.launch {
            try {
                withTimeout(8_000L) {
                    ScheduleAlarmManager.rearmAllFromDatabase(appContext)
                }
            } catch (_: Throwable) {
            } finally {
                pendingResult.finish()
                receiverScope.cancel()
            }
        }
    }
}

class ScheduleSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        ScheduleAlarmManager.reconcileActiveScheduleStatuses(applicationContext)
        return Result.success()
    }
}
