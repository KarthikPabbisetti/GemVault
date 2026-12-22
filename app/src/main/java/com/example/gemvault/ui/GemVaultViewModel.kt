package com.example.gemvault.ui

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.gemvault.DetoxShieldController
import com.example.gemvault.DetoxStartOutcome
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.ShortsBlockerService
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.blocker.YouTubeStudyModeEngine
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.StreakCalculator
import com.example.gemvault.data.local.ThemeAppearanceMode
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.entity.FocusSessionEntity
import com.example.gemvault.data.local.entity.FocusTagEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.local.model.ScheduleExtraPolicy
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ScheduleType
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.data.usage.UsageRollupWorker
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionConfig
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.focus.InstalledAppsProvider
import com.example.gemvault.focus.StartFocusLauncherState
import com.example.gemvault.focus.UltraFocusConfig
import com.example.gemvault.overlay.GuidedPermissionOverlay
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.scheduler.ScheduleTriggerCalculator
import com.example.gemvault.scheduler.ServiceHealthWatchdog
import com.example.gemvault.service.AmbientAudioService
import com.example.gemvault.service.FocusEngineService
import com.example.gemvault.ui.common.ScheduleDayBits
import com.example.gemvault.ui.common.defaultMorningStudySchedule
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import com.example.gemvault.ui.common.selectUpcomingSchedule
import com.example.gemvault.widget.GemVaultWidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@OptIn(ExperimentalCoroutinesApi::class)
class GemVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val database = GemVaultDatabase.getInstance(appContext)
    private val prefsRepo = UserPreferencesRepository.create(appContext)
    val detoxController = DetoxShieldController(appContext)
    val focusCoordinator = FocusEngineCoordinator.getInstance(appContext)
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val focusSessionDao = database.focusSessionDao()
    private val focusTagDao = database.focusTagDao()
    private val scheduleDao = database.scheduleDao()
    private val dailyUsageDao = database.dailyUsageSnapshotDao()
    private val appCategoryDao = database.appCategoryDao()
    private val streakDao = database.streakRecordDao()
    private val shortFormRuleDao = database.shortFormRuleDao()
    private val appLimitDao = database.appLimitDao()
    private val websiteRuleDao = database.websiteRuleDao()
    private val ytWhitelistDao = database.ytChannelWhitelistDao()
    private val strictLockDao = database.strictLockStateDao()

    private val installedAppsFlow = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val permissionsFlow = MutableStateFlow(readPermissionsSnapshot())
    private val focusLauncherStateFlow = MutableStateFlow(StartFocusLauncherState())
    private val todayDateFlow = MutableStateFlow(LocalDate.now())
    private val isSyncingUsageFlow = MutableStateFlow(true)
    @Volatile
    private var lastTodaySyncElapsedMs: Long = 0L

    private val _uiState = MutableStateFlow(GemVaultAppUiState())
    val uiState: StateFlow<GemVaultAppUiState> = _uiState.asStateFlow()

    init {
        observeState()
        loadInitialEnvironment()
    }

    private fun todayKey(): String = LocalDate.now().toString()

    private fun readPermissionsSnapshot(): PermissionsSnapshot = PermissionsSnapshot(
        hasDnd = notificationManager.isNotificationPolicyAccessGranted,
        hasOverlay = Settings.canDrawOverlays(appContext),
        hasUsageStats = UsageStatsStitcher.hasUsageAccess(appContext),
        hasExactAlarm = ScheduleAlarmManager.canScheduleExactAlarms(appContext),
        isIgnoringBatteryOptimizations = powerManager.isIgnoringBatteryOptimizations(appContext.packageName)
    )

    private fun loadInitialEnvironment() {
        viewModelScope.launch(Dispatchers.IO) {
            focusTagDao.count()
            AppCategoryClassifier.ensureDefaultsSeeded(appCategoryDao)
            val prefs = prefsRepo.userPreferences.first()
            FocusEngineCoordinator.setStrictBlockUninstallFlag(appContext, prefs.strictBlockUninstall)
            reconcileCalendarDayResets(LocalDate.now())
            val loadedApps = InstalledAppsProvider.loadLaunchableApps(appContext)
            installedAppsFlow.value = loadedApps
            if (!prefs.studyHomeInitialized) {
                val seededStudyPkgs = AppCategoryClassifier.defaultStudyHomePackages(
                    loadedApps.map { it.packageName }.toSet()
                )
                prefsRepo.setStudyHomeAllowedPackages(seededStudyPkgs)
            }
            UsageRollupWorker.scheduleNightlyRollup(appContext)
            runCatching {
                UsageRollupWorker.syncRecentDaysToRoom(appContext, daysBack = 14)
                lastTodaySyncElapsedMs = SystemClock.elapsedRealtime()
            }
            isSyncingUsageFlow.value = false
            ServiceHealthWatchdog.schedulePeriodic(appContext)
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
            GemVaultWidgetUpdater.requestUpdateAll(appContext)
            if (focusCoordinator.runtimeState.value != null && !FocusEngineService.isRunning.get()) {
                FocusEngineService.startOrSync(appContext)
            }
        }
    }

    private suspend fun reconcileCalendarDayResets(today: LocalDate) {
        val todayKey = today.toString()
        val nowMs = System.currentTimeMillis()
        val existingLimits = appLimitDao.observeAll().first()
        for (limit in existingLimits) {
            val reconciled = DailyLimitResetHelper.reconcileAppLimit(limit, today, nowMs)
            if (reconciled != limit) {
                appLimitDao.upsert(reconciled)
            }
        }
        val shortRules = shortFormRuleDao.getAll()
        for (rule in shortRules) {
            val reconciled = DailyLimitResetHelper.reconcileShortFormRule(rule, today)
            if (reconciled != rule) {
                shortFormRuleDao.updateUsage(rule.platformKey, 0L, todayKey)
            }
        }
        prefsRepo.resetAppLimitPoliciesForDayIfNeeded(todayKey)
    }

    private fun observeState() {
        val blocksFlow = combine(
            shortFormRuleDao.observeAll(),
            appLimitDao.observeAll(),
            appCategoryDao.observeAll(),
            websiteRuleDao.observeAll(),
            ytWhitelistDao.observeAll()
        ) { shortRules, limits, categories, websites, channels ->
            BlocksBundle(
                shortFormRules = shortRules,
                appLimits = limits,
                appCategories = categories.associateBy { it.packageName },
                websiteRules = websites,
                ytWhitelistedChannels = channels,
                counts = BlocksCountsSummary(
                    activeAppLimitsCount = limits.count { it.isEnabled },
                    websiteRulesCount = websites.size,
                    whitelistedChannelsCount = channels.size
                )
            )
        }

        val minuteTickFlow = flow {
            while (true) {
                val nowDt = LocalDateTime.now()
                val nextToday = nowDt.toLocalDate()
                if (todayDateFlow.value != nextToday) {
                    todayDateFlow.value = nextToday
                    viewModelScope.launch(Dispatchers.IO) {
                        reconcileCalendarDayResets(nextToday)
                    }
                }
                emit(nowDt)
                val sec = nowDt.second
                val nano = nowDt.nano
                val delayMs = ((60 - sec) * 1000L - (nano / 1_000_000L)).coerceIn(250L, 60_000L)
                delay(delayMs)
            }
        }

        val runtimeFlow = combine(
            focusCoordinator.runtimeState,
            detoxController.uiState,
            strictLockDao.observeAllActive(),
            focusLauncherStateFlow,
            minuteTickFlow
        ) { a, d, strictLocks, launcherState, nowDt ->
            RuntimeAndLauncherBundle(a, d, strictLocks, launcherState, nowDt)
        }

        viewModelScope.launch {
            todayDateFlow.flatMapLatest { today ->
                val dayKey = today.toString()
                val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val weekEnd = weekStart.plusDays(6)
                val sixtyDaysAgo = today.minusDays(60).toString()

                val coreFlow = combine(
                    prefsRepo.userPreferences,
                    focusTagDao.observeActiveTags(),
                    scheduleDao.observeAll(),
                    focusSessionDao.observeTotalFocusedMsForDay(dayKey),
                    streakDao.observeLatest()
                ) { prefs, tags, schedules, focusedTodayMs, latestStreak ->
                    CoreBundle(prefs, tags, schedules, focusedTodayMs, latestStreak)
                }

                val usageStatsFlow = combine(
                    dailyUsageDao.observeForDay(dayKey),
                    dailyUsageDao.observeBetweenDays(weekStart.toString(), weekEnd.toString()),
                    dailyUsageDao.observeBetweenDays(today.minusDays(35).toString(), dayKey),
                    dailyUsageDao.observeTotalScreenTimeMsForDay(dayKey),
                    dailyUsageDao.observeBucketMsForDay(dayKey, AppBucket.PRODUCTIVE),
                    dailyUsageDao.observeBucketMsForDay(dayKey, AppBucket.DISTRACTING),
                    dailyUsageDao.observeBucketMsForDay(dayKey, AppBucket.OTHERS),
                    isSyncingUsageFlow
                ) { values ->
                    @Suppress("UNCHECKED_CAST")
                    val todayList = values[0] as List<DailyUsageSnapshotEntity>
                    @Suppress("UNCHECKED_CAST")
                    val weekList = values[1] as List<DailyUsageSnapshotEntity>
                    @Suppress("UNCHECKED_CAST")
                    val recentList = values[2] as List<DailyUsageSnapshotEntity>
                    val totalMs = values[3] as Long
                    val prodMs = values[4] as Long
                    val distMs = values[5] as Long
                    val otherMs = values[6] as Long
                    val syncing = values[7] as Boolean
                    UsageBundle(
                        todaySnapshots = todayList,
                        weeklySnapshots = weekList,
                        recentSnapshots = recentList,
                        isSyncing = syncing,
                        summary = ScreenTimeSummary(
                            totalMs = totalMs,
                            productiveMs = prodMs,
                            distractingMs = distMs,
                            othersMs = otherMs
                        )
                    )
                }

                val historyAndEnvFlow = combine(
                    focusSessionDao.observeRecent(20),
                    focusSessionDao.observeCompletedBetweenDays(sixtyDaysAgo, dayKey),
                    streakDao.observeAll(),
                    installedAppsFlow,
                    permissionsFlow
                ) { sessions, completedHistory, allStreaks, apps, perms ->
                    HistoryAndEnvBundle(
                        sessions = sessions,
                        completedHistory = completedHistory,
                        allStreaks = allStreaks,
                        installedApps = apps,
                        permissions = perms
                    )
                }

                combine(
                    coreFlow,
                    usageStatsFlow,
                    blocksFlow,
                    historyAndEnvFlow,
                    runtimeFlow
                ) { core, usage, blocks, env, runtimeBundle ->
                    val (runtimeState, detoxState, strictLocks, launcherState, now) = runtimeBundle
                    val anyStrictSchedule = core.schedules.any {
                        it.isEnabled && it.isStrict && isScheduleWindowActiveNow(it, now)
                    }
                    val isStrictNow = isStrictModeActiveForUi(
                        ytStrictActive = detoxState.ytState.isActive &&
                            detoxState.ytStrictEnabled &&
                            !FocusEngineCoordinator.isFocusOwnedYoutubeDetox(appContext),
                        igStrictActive = detoxState.igState.isActive && detoxState.igStrictEnabled,
                        runtimeState = runtimeState,
                        strictLocks = strictLocks,
                        anyStrictSchedule = anyStrictSchedule
                    )
                    val latestStreakCount = StreakCalculator.computeEffectiveDisplayStreak(
                        recordsByDay = env.allStreaks.associateBy { it.dayKey },
                        latestRecord = core.latestStreak,
                        today = now.toLocalDate()
                    )
                    GemVaultAppUiState(
                        isLoaded = true,
                        userPreferences = core.prefs,
                        todayDayKey = dayKey,
                        focusedTodayMs = core.focusedTodayMs,
                        currentStreakCount = latestStreakCount,
                        tags = core.tags,
                        schedules = core.schedules,
                        upcomingSchedule = selectUpcomingSchedule(core.schedules, now),
                        screenTimeSummary = usage.summary,
                        todayUsageSnapshots = usage.todaySnapshots,
                        weeklyUsageSnapshots = usage.weeklySnapshots,
                        recentUsageSnapshots = usage.recentSnapshots,
                        isSyncingUsage = usage.isSyncing,
                        appCategories = blocks.appCategories,
                        appLimits = blocks.appLimits,
                        recentFocusSessions = env.sessions,
                        completedSessionsHistory = env.completedHistory,
                        recentStreaks = env.allStreaks.sortedByDescending { it.dayKey }.take(31),
                        allStreaks = env.allStreaks,
                        shortFormRules = blocks.shortFormRules,
                        websiteRules = blocks.websiteRules,
                        ytWhitelistedChannels = blocks.ytWhitelistedChannels,
                        blocksCounts = blocks.counts,
                        installedApps = env.installedApps,
                        hasDndPermission = env.permissions.hasDnd,
                        hasOverlayPermission = env.permissions.hasOverlay,
                        hasUsagePermission = env.permissions.hasUsageStats,
                        hasExactAlarmPermission = env.permissions.hasExactAlarm,
                        isIgnoringBatteryOptimizations = env.permissions.isIgnoringBatteryOptimizations,
                        activeFocusRuntime = runtimeState,
                        detoxState = detoxState,
                        isStrictModeActiveNow = isStrictNow,
                        focusLauncherState = launcherState
                    )
                }
            }.collect { newState ->
                _uiState.value = newState
            }
        }
    }

    // --- Usage & Category Management ---

    fun syncUsageStatsNow() {
        viewModelScope.launch(Dispatchers.IO) {
            isSyncingUsageFlow.value = true
            try {
                permissionsFlow.value = readPermissionsSnapshot()
                UsageRollupWorker.syncRecentDaysToRoom(appContext, daysBack = 14)
                lastTodaySyncElapsedMs = SystemClock.elapsedRealtime()
                GemVaultWidgetUpdater.requestUpdateAll(appContext)
            } finally {
                isSyncingUsageFlow.value = false
            }
        }
    }

    fun syncTodayUsageIfStale(minIntervalMs: Long = 15_000L) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastTodaySyncElapsedMs < minIntervalMs && lastTodaySyncElapsedMs > 0L) {
            return
        }
        lastTodaySyncElapsedMs = nowElapsed
        viewModelScope.launch(Dispatchers.IO) {
            if (UsageStatsStitcher.hasUsageAccess(appContext)) {
                runCatching {
                    UsageRollupWorker.syncRecentDaysToRoom(appContext, daysBack = 0)
                }
            }
        }
    }

    fun updateAppCategory(
        packageName: String,
        bucket: AppBucket,
        isAlwaysAllowed: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val existingCategory = appCategoryDao.getByPackage(packageName)
            val isLocked = isAppLimitModificationLocked(packageName) || _uiState.value.isStrictModeActiveNow
            if (isAlwaysAllowed && isLocked && existingCategory?.isAlwaysAllowed != true) {
                return@launch
            }
            val effectiveAlwaysAllowed = if (isLocked) {
                existingCategory?.isAlwaysAllowed ?: false
            } else {
                isAlwaysAllowed
            }
            appCategoryDao.upsert(
                AppCategoryEntity(
                    packageName = packageName,
                    bucket = bucket,
                    isUserOverridden = true,
                    isAlwaysAllowed = effectiveAlwaysAllowed,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            dailyUsageDao.updateBucketForPackage(packageName, bucket)
        }
    }

    // --- App Daily Limits Management ---

    private suspend fun isAppLimitModificationLocked(packageName: String): Boolean {
        val today = LocalDate.now()
        val todayKey = today.toString()
        val nowMs = System.currentTimeMillis()
        val rawExisting = appLimitDao.getByPackage(packageName) ?: return false
        val existing = DailyLimitResetHelper.reconcileAppLimit(rawExisting, today, nowMs)
        if (existing.strictLockedUntilMs > nowMs) return true
        val policy = prefsRepo.userPreferences.first().appLimitPolicies[packageName]?.reconcileForDay(todayKey)
        if (policy?.strictMode != true || !existing.isEnabled) return false
        val snapshot = dailyUsageDao.getSnapshot(todayKey, packageName)?.foregroundMs ?: 0L
        val stitched = UsageStatsStitcher.queryAndStitchForDay(appContext, today, nowMs)[packageName]?.foregroundMs ?: 0L
        val usedTodayMs = maxOf(snapshot, stitched)
        return DailyLimitResetHelper.isLimitModificationLockedToday(existing, policy, usedTodayMs, today, nowMs)
    }

    fun upsertAppLimit(
        packageName: String,
        dailyBudgetMinutes: Int,
        mindfulPauseEnabled: Boolean
    ) {
        val budgetMs = dailyBudgetMinutes.coerceIn(5, 720) * 60_000L
        viewModelScope.launch(Dispatchers.IO) {
            val cat = appCategoryDao.getByPackage(packageName)
            if (AppCategoryClassifier.isAlwaysAllowed(packageName, cat)) return@launch

            val today = LocalDate.now()
            val todayKey = today.toString()
            val nowMs = System.currentTimeMillis()
            val rawExisting = appLimitDao.getByPackage(packageName)
            val existing = rawExisting?.let { DailyLimitResetHelper.reconcileAppLimit(it, today, nowMs) }
            if (existing != null && budgetMs > existing.dailyBudgetMs && isAppLimitModificationLocked(packageName)) {
                return@launch
            }
            appLimitDao.upsert(
                AppLimitEntity(
                    packageName = packageName,
                    dailyBudgetMs = budgetMs,
                    isEnabled = existing?.isEnabled ?: true,
                    mindfulPauseEnabled = mindfulPauseEnabled,
                    pauseDurationSec = existing?.pauseDurationSec ?: 4,
                    strictLockedUntilMs = existing?.strictLockedUntilMs ?: 0L,
                    emergencyMinutesUsedToday = existing?.emergencyMinutesUsedToday ?: 0,
                    lastResetDayKey = todayKey
                )
            )
            val existingPolicy = prefsRepo.userPreferences.first().appLimitPolicies[packageName]
                ?.reconcileForDay(todayKey)
            prefsRepo.upsertAppLimitPolicy(
                (existingPolicy ?: AppLimitPolicy(packageName = packageName, lastResetDayKey = todayKey))
                    .copy(
                        showRemindersBeforeLimit = mindfulPauseEnabled,
                        lastResetDayKey = todayKey
                    )
            )
        }
    }

    fun saveAppLimitConfig(
        packageName: String,
        dailyBudgetMinutes: Int,
        maxEmergencyUses: Int,
        showRemindersBeforeLimit: Boolean,
        strictMode: Boolean
    ) {
        val budgetMs = dailyBudgetMinutes.coerceIn(5, 720) * 60_000L
        val safeEmergency = maxEmergencyUses.coerceIn(0, AppLimitPolicy.MAX_EMERGENCY_USES)
        viewModelScope.launch(Dispatchers.IO) {
            val cat = appCategoryDao.getByPackage(packageName)
            if (AppCategoryClassifier.isAlwaysAllowed(packageName, cat)) return@launch

            val today = LocalDate.now()
            val todayKey = today.toString()
            val nowMs = System.currentTimeMillis()
            val rawExisting = appLimitDao.getByPackage(packageName)
            val existing = rawExisting?.let { DailyLimitResetHelper.reconcileAppLimit(it, today, nowMs) }
            val existingPolicy = prefsRepo.userPreferences.first().appLimitPolicies[packageName]
                ?.reconcileForDay(todayKey)

            val isStrictLockedToday = existing != null && isAppLimitModificationLocked(packageName)
            val effectiveBudgetMs = if (isStrictLockedToday) {
                minOf(budgetMs, existing.dailyBudgetMs)
            } else {
                budgetMs
            }
            val effectiveStrict = if (isStrictLockedToday) true else strictMode
            val effectiveEmergencyMax = if (effectiveStrict) 0 else safeEmergency
            val lockedUntil = if (effectiveStrict) {
                DailyLimitResetHelper.nextMidnightEpochMs(today)
            } else {
                0L
            }

            appLimitDao.upsert(
                AppLimitEntity(
                    packageName = packageName,
                    dailyBudgetMs = effectiveBudgetMs,
                    isEnabled = true,
                    mindfulPauseEnabled = showRemindersBeforeLimit,
                    pauseDurationSec = existing?.pauseDurationSec ?: 4,
                    strictLockedUntilMs = lockedUntil,
                    emergencyMinutesUsedToday = existing?.emergencyMinutesUsedToday ?: 0,
                    lastResetDayKey = todayKey
                )
            )
            prefsRepo.upsertAppLimitPolicy(
                AppLimitPolicy(
                    packageName = packageName,
                    maxEmergencyUses = effectiveEmergencyMax,
                    emergencyUsesUsedToday = existingPolicy?.emergencyUsesUsedToday ?: 0,
                    showRemindersBeforeLimit = showRemindersBeforeLimit,
                    strictMode = effectiveStrict,
                    lastResetDayKey = todayKey
                )
            )
        }
    }

    fun updateAppLimitBudget(packageName: String, budgetMinutes: Int) {
        val budgetMs = budgetMinutes.coerceIn(5, 720) * 60_000L
        viewModelScope.launch(Dispatchers.IO) {
            val existing = appLimitDao.getByPackage(packageName) ?: return@launch
            if (budgetMs > existing.dailyBudgetMs && isAppLimitModificationLocked(packageName)) return@launch
            appLimitDao.updateBudget(packageName, budgetMs)
        }
    }

    fun toggleAppLimitEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            appLimitDao.getByPackage(packageName) ?: return@launch
            if (!enabled && isAppLimitModificationLocked(packageName)) return@launch
            appLimitDao.setEnabled(packageName, enabled)
        }
    }

    fun toggleAppLimitMindfulPause(packageName: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            appLimitDao.setMindfulPauseEnabled(packageName, enabled)
            val todayKey = todayKey()
            val existingPolicy = prefsRepo.userPreferences.first().appLimitPolicies[packageName]
                ?.reconcileForDay(todayKey)
                ?: AppLimitPolicy(packageName = packageName, lastResetDayKey = todayKey)
            prefsRepo.upsertAppLimitPolicy(
                existingPolicy.copy(
                    showRemindersBeforeLimit = enabled,
                    lastResetDayKey = todayKey
                )
            )
        }
    }

    fun lockAppLimitStrictForToday(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val today = LocalDate.now()
            val endOfTodayMs = DailyLimitResetHelper.nextMidnightEpochMs(today)
            appLimitDao.setStrictLockedUntil(packageName, endOfTodayMs)
            val existingPolicy = prefsRepo.userPreferences.first().appLimitPolicies[packageName]
                ?.reconcileForDay(today.toString())
                ?: AppLimitPolicy(packageName = packageName, lastResetDayKey = today.toString())
            prefsRepo.upsertAppLimitPolicy(existingPolicy.copy(strictMode = true))
        }
    }

    fun deleteAppLimit(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            appLimitDao.getByPackage(packageName) ?: return@launch
            if (isAppLimitModificationLocked(packageName)) return@launch
            appLimitDao.deleteByPackage(packageName)
            prefsRepo.removeAppLimitPolicy(packageName)
        }
    }

    // --- Onboarding Actions ---

    fun setOnboardingStep(step: Int) {
        viewModelScope.launch { prefsRepo.setOnboardingStep(step) }
    }

    fun saveExamAndTargetYear(exam: String, year: Int) {
        viewModelScope.launch { prefsRepo.setExamAndTargetYear(exam, year) }
    }

    fun saveGoalAndFirstSchedule(
        goalMinutes: Int,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        isStrict: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setDailyFocusGoalMinutes(goalMinutes)
            val existing = scheduleDao.getById(1L)
            val schedule = defaultMorningStudySchedule(
                startMinuteOfDay = startMinuteOfDay,
                endMinuteOfDay = endMinuteOfDay
            ).copy(
                id = existing?.id ?: 1L,
                isStrict = isStrict
            )
            scheduleDao.upsert(schedule)
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch(Dispatchers.IO) {
            if (scheduleDao.count() == 0) {
                scheduleDao.upsert(defaultMorningStudySchedule())
            }
            prefsRepo.completeOnboarding()
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun skipOnboarding() {
        viewModelScope.launch(Dispatchers.IO) {
            if (scheduleDao.count() == 0) {
                scheduleDao.upsert(defaultMorningStudySchedule())
            }
            prefsRepo.skipOnboarding()
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun reopenOnboarding() {
        viewModelScope.launch { prefsRepo.resetOnboardingForReview() }
    }

    // --- Preferences / Goal / Theme / Audio Actions ---

    fun updateDailyGoalMinutes(minutes: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setDailyFocusGoalMinutes(minutes)
            focusCoordinator.updateTodayStreakRecord()
        }
    }

    fun setThemeAccent(themeId: String) {
        viewModelScope.launch { prefsRepo.setSelectedThemeId(themeId) }
    }

    fun setFocusWallpaperTheme(wallpaperId: String) {
        viewModelScope.launch { prefsRepo.setSelectedFocusWallpaperId(wallpaperId) }
    }

    fun setAppearanceMode(mode: ThemeAppearanceMode) {
        viewModelScope.launch { prefsRepo.setAppearanceMode(mode) }
    }

    fun setSelectedAudio(audioId: String) {
        viewModelScope.launch {
            prefsRepo.setSelectedAudioId(audioId)
            val volume = prefsRepo.userPreferences.first().ambientAudioVolume
            val active = focusCoordinator.runtimeState.value
            if (active != null) {
                if (audioId == AmbientTrack.NONE.id) {
                    AmbientAudioService.stop(appContext)
                } else {
                    AmbientAudioService.playTrack(appContext, audioId, volume)
                    if (active.isPaused || active.isBreakActive) {
                        AmbientAudioService.pause(appContext)
                    }
                }
            }
        }
    }

    fun selectAmbientTrack(track: AmbientTrack) {
        setSelectedAudio(track.id)
    }

    fun setAmbientAudioVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        viewModelScope.launch { prefsRepo.setAmbientAudioVolume(clamped) }
        AmbientAudioService.setVolume(appContext, clamped)
    }

    fun saveBlockedPackages(packages: Set<String>) {
        focusCoordinator.launchSaveBlockedPackages(packages)
    }

    fun setStudyHomeAllowedPackages(packages: Set<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStudyHomeAllowedPackages(packages)
        }
    }

    fun updateLiveStudyHomePackages(packages: Set<String>) {
        if (focusCoordinator.runtimeState.value?.config?.ultraFocus?.strictMode == true) return
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStudyHomeAllowedPackages(packages)
            focusCoordinator.updateActiveAllowedStudyPackages(packages)
        }
    }

    // --- Focus Session Engine Actions ---

    fun updateFocusLauncherState(updated: StartFocusLauncherState) {
        focusLauncherStateFlow.value = updated
    }

    fun startFocusSession(config: FocusSessionConfig) {
        if (focusCoordinator.runtimeState.value != null) return
        viewModelScope.launch {
            val prefs = prefsRepo.userPreferences.first()
            val effectiveAllowedStudy = if (config.allowedStudyPackages.isEmpty() && prefs.studyHomeAllowedPackages.isNotEmpty()) {
                prefs.studyHomeAllowedPackages
            } else {
                config.allowedStudyPackages
            }
            val sanitizedConfig = sanitizeSessionConfigForUltraFocus(
                config.copy(allowedStudyPackages = effectiveAllowedStudy)
            )
            focusCoordinator.startSessionOrNull(sanitizedConfig) ?: return@launch
            FocusEngineService.startOrSync(appContext)
            if (prefs.selectedAudioId != AmbientTrack.NONE.id) {
                AmbientAudioService.playTrack(appContext, prefs.selectedAudioId, prefs.ambientAudioVolume)
            }
        }
    }

    fun togglePauseFocusSession() {
        viewModelScope.launch {
            val updated = focusCoordinator.togglePause()
            if (updated != null) {
                val prefs = prefsRepo.userPreferences.first()
                if (AmbientTrack.fromId(prefs.selectedAudioId) != AmbientTrack.NONE) {
                    if (updated.isPaused || updated.isBreakActive) {
                        AmbientAudioService.pause(appContext)
                    } else {
                        AmbientAudioService.playTrack(
                            appContext,
                            prefs.selectedAudioId,
                            prefs.ambientAudioVolume
                        )
                    }
                }
            }
        }
    }

    fun takeBreakFocusSession() {
        viewModelScope.launch {
            focusCoordinator.takeManualBreak()
            val selectedAudioId = prefsRepo.userPreferences.first().selectedAudioId
            if (AmbientTrack.fromId(selectedAudioId) != AmbientTrack.NONE) {
                AmbientAudioService.pause(appContext)
            }
        }
    }

    fun endBreakFocusSession() {
        viewModelScope.launch {
            val resumed = focusCoordinator.endManualBreakEarly()
            if (resumed != null && !resumed.isPaused && !resumed.isBreakActive) {
                val prefs = prefsRepo.userPreferences.first()
                if (AmbientTrack.fromId(prefs.selectedAudioId) != AmbientTrack.NONE) {
                    AmbientAudioService.playTrack(
                        appContext,
                        prefs.selectedAudioId,
                        prefs.ambientAudioVolume
                    )
                }
            }
        }
    }

    fun updateActiveUltraFocus(ultraFocus: UltraFocusConfig) {
        val currentRuntime = focusCoordinator.runtimeState.value ?: return
        val sanitizedUltra = sanitizeUltraFocusUpdate(
            requested = ultraFocus,
            blockedPackages = currentRuntime.config.blockedPackages
        )
        viewModelScope.launch {
            val updated = focusCoordinator.updateActiveUltraFocus(sanitizedUltra)
            if (updated != null) {
                FocusEngineService.startOrSync(appContext)
                if (updated.config.ultraFocus.strictMode &&
                    !updated.isBreakActive &&
                    !updated.isPaused
                ) {
                    val prefs = prefsRepo.userPreferences.first()
                    if (AmbientTrack.fromId(prefs.selectedAudioId) != AmbientTrack.NONE) {
                        AmbientAudioService.playTrack(
                            appContext,
                            prefs.selectedAudioId,
                            prefs.ambientAudioVolume
                        )
                    }
                }
            }
        }
    }

    fun stopFocusSession(completedNaturally: Boolean) {
        viewModelScope.launch {
            focusCoordinator.stopSession(completedNaturally)
            if (focusCoordinator.runtimeState.value == null) {
                AmbientAudioService.stop(appContext)
                FocusEngineService.stop(appContext)
            }
        }
    }

    fun selectFocusTag(tag: FocusTagEntity) {
        viewModelScope.launch { focusCoordinator.updateActiveTag(tag) }
    }

    fun createAndSelectFocusTag(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val nextSort = (focusTagDao.count() + 1)
            val newId = focusTagDao.upsert(
                FocusTagEntity(
                    name = clean,
                    colorHex = "#8EE065",
                    isArchived = false,
                    sortOrder = nextSort
                )
            )
            val tag = focusTagDao.getById(newId)
            if (tag != null) {
                focusCoordinator.updateActiveTag(tag)
            }
        }
    }

    // --- Schedule Actions ---

    private fun isScheduleLockedStrictNow(schedule: ScheduleEntity?): Boolean =
        schedule != null && schedule.isEnabled && schedule.isStrict && isScheduleWindowActiveNow(schedule)

    fun toggleScheduleEnabled(scheduleId: Long, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = scheduleDao.getById(scheduleId) ?: return@launch
            if (!enabled && isScheduleLockedStrictNow(existing)) return@launch
            scheduleDao.setEnabled(scheduleId, enabled)
            if (!enabled) {
                scheduleDao.updateStatus(scheduleId, ScheduleStatus.PAUSED, null)
                strictLockDao.deleteById("schedule_$scheduleId")
                DirectBootLockStore.removeLock(appContext, "schedule_$scheduleId")
            } else {
                scheduleDao.updateStatus(scheduleId, ScheduleStatus.SCHEDULED, null)
            }
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun snoozeSchedule15m(scheduleId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = scheduleDao.getById(scheduleId) ?: return@launch
            if (isScheduleLockedStrictNow(existing)) return@launch
            val snoozeUntil = System.currentTimeMillis() + 15 * 60_000L
            scheduleDao.updateStatus(scheduleId, ScheduleStatus.PAUSED, snoozeUntil)
            strictLockDao.deleteById("schedule_$scheduleId")
            DirectBootLockStore.removeLock(appContext, "schedule_$scheduleId")
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun addSchedule(
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int = ScheduleDayBits.ALL_DAYS,
        isStrict: Boolean = false,
        ringStartAlarm: Boolean = true
    ) {
        saveSchedule(
            scheduleId = 0L,
            title = title,
            emoji = emoji,
            type = type,
            startMinuteOfDay = startMinuteOfDay,
            endMinuteOfDay = endMinuteOfDay,
            daysBitmask = daysBitmask,
            isStrict = isStrict,
            ringStartAlarm = ringStartAlarm,
            blockedPackages = uiState.value.userPreferences.focusBlockedPackages
        )
    }

    fun saveSchedule(
        scheduleId: Long = 0L,
        title: String,
        emoji: String,
        type: ScheduleType,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysBitmask: Int = ScheduleDayBits.ALL_DAYS,
        isStrict: Boolean = false,
        ringStartAlarm: Boolean = true,
        blockedPackages: Set<String> = emptySet(),
        alarmToneLabel: String = ScheduleExtraPolicy.DEFAULT_ALARM_TONE,
        breakMinutes: Int = ScheduleExtraPolicy.DEFAULT_BREAK_MINUTES,
        breakCount: Int = ScheduleExtraPolicy.DEFAULT_BREAK_COUNT,
        blockNotifications: Boolean = false,
        blockHomeScreen: Boolean = false,
        oneTimeDateKey: String? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!ScheduleTriggerCalculator.isValidTimeRange(startMinuteOfDay, endMinuteOfDay)) {
                return@launch
            }
            val existing = if (scheduleId > 0L) scheduleDao.getById(scheduleId) else null
            if (isScheduleLockedStrictNow(existing)) {
                return@launch
            }
            val blockedJson = JSONArray(blockedPackages.sorted()).toString()
            val nowDt = LocalDateTime.now()
            val todayDate = nowDt.toLocalDate()
            val defaultOneTimeKey = if (type == ScheduleType.ONE_TIME) {
                val wrapsMidnight = endMinuteOfDay <= startMinuteOfDay
                val endTime = LocalTime.of(
                    (endMinuteOfDay / 60).coerceIn(0, 23),
                    (endMinuteOfDay % 60).coerceIn(0, 59)
                )
                val todayEnd = LocalDateTime.of(
                    if (wrapsMidnight) todayDate.plusDays(1) else todayDate,
                    endTime
                )
                if (todayEnd.isAfter(nowDt)) todayDate.toString() else todayDate.plusDays(1).toString()
            } else {
                null
            }
            val candidate = ScheduleEntity(
                id = existing?.id ?: 0L,
                title = title.trim().ifEmpty { "Study Schedule" },
                emoji = emoji.ifEmpty { "📚" },
                type = type,
                daysOfWeekBitmask = daysBitmask,
                oneTimeDateKey = if (type == ScheduleType.ONE_TIME) {
                    oneTimeDateKey?.takeIf { it.isNotBlank() }
                        ?: existing?.oneTimeDateKey
                        ?: defaultOneTimeKey
                } else {
                    null
                },
                startMinuteOfDay = startMinuteOfDay,
                endMinuteOfDay = endMinuteOfDay,
                tagId = existing?.tagId ?: 1L,
                isStrict = isStrict,
                ringStartAlarm = ringStartAlarm,
                isEnabled = existing?.isEnabled ?: true,
                status = existing?.status ?: ScheduleStatus.SCHEDULED,
                snoozedUntilMs = existing?.snoozedUntilMs,
                blockedPackagesJson = blockedJson
            )
            val resolvedStatus = when {
                !candidate.isEnabled -> existing?.status?.takeIf { it == ScheduleStatus.PAUSED } ?: ScheduleStatus.SCHEDULED
                isScheduleWindowActiveNow(candidate, nowDt) -> ScheduleStatus.ACTIVE
                else -> ScheduleStatus.SCHEDULED
            }
            val persistedId = scheduleDao.upsert(candidate.copy(status = resolvedStatus))
            val finalId = if (candidate.id > 0L) candidate.id else persistedId
            prefsRepo.upsertSchedulePolicy(
                ScheduleExtraPolicy(
                    scheduleId = finalId,
                    alarmToneLabel = alarmToneLabel,
                    breakMinutes = breakMinutes,
                    breakCount = breakCount,
                    blockNotifications = blockNotifications,
                    blockHomeScreen = blockHomeScreen
                )
            )
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    fun deleteSchedule(scheduleId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = scheduleDao.getById(scheduleId)
            if (isScheduleLockedStrictNow(existing)) return@launch
            scheduleDao.deleteById(scheduleId)
            prefsRepo.removeSchedulePolicy(scheduleId)
            strictLockDao.deleteById("schedule_$scheduleId")
            DirectBootLockStore.removeLock(appContext, "schedule_$scheduleId")
            ScheduleAlarmManager.cancelScheduleById(appContext, scheduleId)
            ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
        }
    }

    // --- Blocks & Detox Shield Actions ---

    fun toggleShortFormRule(platform: ShortFormPlatform, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            shortFormRuleDao.setEnabled(platform, enabled)
        }
    }

    fun setShortFormBlockMode(platform: ShortFormPlatform, mode: ShortFormBlockMode) {
        viewModelScope.launch(Dispatchers.IO) {
            shortFormRuleDao.setBlockMode(platform, mode)
        }
    }

    fun refreshEnvironmentAndDetox() {
        val nowDate = LocalDate.now()
        if (nowDate != todayDateFlow.value) {
            todayDateFlow.value = nowDate
            viewModelScope.launch(Dispatchers.IO) {
                reconcileCalendarDayResets(nowDate)
            }
        }
        detoxController.refresh()
        val prevUsage = permissionsFlow.value.hasUsageStats
        val nextPerms = readPermissionsSnapshot()
        permissionsFlow.value = nextPerms
        if (detoxController.uiState.value.isAccessibilityEnabled) {
            GuidedPermissionOverlay.dismiss()
        }
        viewModelScope.launch(Dispatchers.IO) {
            val nowDt = LocalDateTime.now()
            val outOfSync = scheduleDao.getAll().any { s ->
                (s.status == ScheduleStatus.ACTIVE) != isScheduleWindowActiveNow(s, nowDt)
            }
            if (outOfSync) {
                ScheduleAlarmManager.reconcileActiveScheduleStatuses(appContext)
            }
        }
        if (!prevUsage && nextPerms.hasUsageStats) {
            syncUsageStatsNow()
        }
        if (focusCoordinator.runtimeState.value != null && !FocusEngineService.isRunning.get()) {
            FocusEngineService.startOrSync(appContext)
        }
    }

    // --- Part 4: YouTube Study Mode, Website Blocker, Strict & Banking Actions ---

    fun setYoutubeStudyModeEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setYoutubeStudyModeEnabled(enabled)
        }
    }

    fun setYoutubeBlockHomeFeed(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setYoutubeBlockHomeFeed(enabled)
        }
    }

    fun addWhitelistedYouTubeChannel(rawInput: String) {
        val cleanDisplay = rawInput.trim()
        val normalized = YouTubeStudyModeEngine.normalizeChannelKey(cleanDisplay)
        if (normalized.isEmpty()) return
        val handle = if (cleanDisplay.startsWith("@")) {
            cleanDisplay
        } else {
            "@$normalized"
        }
        viewModelScope.launch(Dispatchers.IO) {
            ytWhitelistDao.upsert(
                YtChannelWhitelistEntity(
                    displayName = cleanDisplay.removePrefix("@").ifBlank { normalized },
                    channelHandle = handle,
                    normalizedKey = normalized
                )
            )
        }
    }

    fun removeWhitelistedYouTubeChannel(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            ytWhitelistDao.deleteById(id)
        }
    }

    fun setBlockWebsitesEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setBlockWebsitesEnabled(enabled)
        }
    }

    fun setBrowserStudyModeEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setBrowserStudyModeEnabled(enabled)
        }
    }

    fun setAdultContentFilterEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setAdultContentFilterEnabled(enabled)
        }
    }

    fun addWebsiteRule(rawPattern: String, ruleType: WebsiteRuleType) {
        val cleaned = rawPattern.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore('#')
            .substringBefore('?')
            .substringBefore('/')
            .substringBefore(':')
            .trimEnd('.')
        if (cleaned.length < 2 || cleaned.any { it.isWhitespace() }) return
        if (ruleType == WebsiteRuleType.BLOCK &&
            (cleaned == "gemini.google.com" || cleaned == "aistudio.google.com")
        ) {
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val alreadyExists = websiteRuleDao.getAll().any {
                it.pattern.equals(cleaned, ignoreCase = true) && it.ruleType == ruleType
            }
            if (alreadyExists) return@launch
            websiteRuleDao.upsert(
                WebsiteRuleEntity(
                    pattern = cleaned,
                    ruleType = ruleType,
                    isStrictLocked = false,
                    isBuiltIn = false
                )
            )
        }
    }

    fun removeWebsiteRule(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            websiteRuleDao.deleteIfUnlocked(id)
        }
    }

    fun setStrictBlockUninstall(enabled: Boolean) {
        if (!enabled && _uiState.value.isStrictModeActiveNow) return
        FocusEngineCoordinator.setStrictBlockUninstallFlag(appContext, enabled)
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStrictBlockUninstall(enabled)
        }
    }

    fun setStrictBlockSplitScreen(enabled: Boolean) {
        if (!enabled && _uiState.value.isStrictModeActiveNow) return
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStrictBlockSplitScreen(enabled)
        }
    }

    fun setStrictBlockFloatingWindow(enabled: Boolean) {
        if (!enabled && _uiState.value.isStrictModeActiveNow) return
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStrictBlockFloatingWindow(enabled)
        }
    }

    fun setGuidedOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setGuidedOverlayEnabled(enabled)
        }
    }

    fun turnOffAccessibilityServiceForBanking(): Boolean {
        if (_uiState.value.isStrictModeActiveNow) return false
        ServiceHealthWatchdog.markPausedForBanking(appContext)
        val disabled = ShortsBlockerService.requestSelfDisable()
        detoxController.refresh()
        return disabled
    }

    fun releaseDeviceAdmin(): Boolean {
        if (_uiState.value.isStrictModeActiveNow) return false
        val released = FocusEngineCoordinator.releaseDeviceAdminIfIdle(appContext)
        detoxController.refresh()
        return released
    }

    fun persistDetoxCheckpoints() {
        detoxController.persistCheckpoints()
    }

    fun persistFocusCheckpoint() {
        viewModelScope.launch { focusCoordinator.checkpointNow() }
    }

    fun setDetoxStrictMode(platform: Platform, enabled: Boolean) {
        detoxController.setStrictMode(platform, enabled)
    }

    fun requestStartDetoxTimer(platform: Platform, durationMillis: Long): DetoxStartOutcome =
        detoxController.requestStartTimer(platform, durationMillis)

    fun startDetoxTimerAfterAdminGranted(platform: Platform, durationMillis: Long) {
        detoxController.startTimerDirectlyAfterAdminGranted(platform, durationMillis)
    }

    fun cancelDetoxTimer(platform: Platform) {
        detoxController.cancelTimer(platform)
    }

    private data class RuntimeAndLauncherBundle(
        val runtimeState: com.example.gemvault.focus.FocusRuntimeState?,
        val detoxState: com.example.gemvault.DetoxShieldUiState,
        val strictLocks: List<StrictLockStateEntity>,
        val launcherState: StartFocusLauncherState,
        val now: LocalDateTime
    )

    private data class PermissionsSnapshot(
        val hasDnd: Boolean,
        val hasOverlay: Boolean,
        val hasUsageStats: Boolean,
        val hasExactAlarm: Boolean,
        val isIgnoringBatteryOptimizations: Boolean
    )

    private data class CoreBundle(
        val prefs: UserPreferences,
        val tags: List<FocusTagEntity>,
        val schedules: List<ScheduleEntity>,
        val focusedTodayMs: Long,
        val latestStreak: StreakRecordEntity?
    )

    private data class UsageBundle(
        val todaySnapshots: List<DailyUsageSnapshotEntity>,
        val weeklySnapshots: List<DailyUsageSnapshotEntity>,
        val recentSnapshots: List<DailyUsageSnapshotEntity>,
        val isSyncing: Boolean,
        val summary: ScreenTimeSummary
    )

    private data class BlocksBundle(
        val shortFormRules: List<ShortFormRuleEntity>,
        val appLimits: List<AppLimitEntity>,
        val appCategories: Map<String, AppCategoryEntity>,
        val websiteRules: List<WebsiteRuleEntity>,
        val ytWhitelistedChannels: List<YtChannelWhitelistEntity>,
        val counts: BlocksCountsSummary
    )

    private data class HistoryAndEnvBundle(
        val sessions: List<FocusSessionEntity>,
        val completedHistory: List<FocusSessionEntity>,
        val allStreaks: List<StreakRecordEntity>,
        val installedApps: List<InstalledAppItem>,
        val permissions: PermissionsSnapshot
    )

    companion object {
        fun sanitizeUltraFocusUpdate(
            requested: UltraFocusConfig,
            blockedPackages: Set<String>
        ): UltraFocusConfig {
            val isYoutubeBlocked = ShortsDetectionRules.YOUTUBE_PACKAGE in blockedPackages
            val keepYtStudy = requested.youtubeStudyMode &&
                (requested.blockHomeScreen || !isYoutubeBlocked)
            return requested.copy(
                uninstallProtection = requested.uninstallProtection || requested.strictMode,
                youtubeStudyMode = keepYtStudy
            )
        }

        fun sanitizeSessionConfigForUltraFocus(config: FocusSessionConfig): FocusSessionConfig {
            val normalizedUltra = sanitizeUltraFocusUpdate(
                requested = config.ultraFocus,
                blockedPackages = config.blockedPackages
            )
            return if (normalizedUltra.blockHomeScreen && normalizedUltra.youtubeStudyMode) {
                config.copy(
                    blockedPackages = config.blockedPackages - ShortsDetectionRules.YOUTUBE_PACKAGE,
                    allowedStudyPackages = config.allowedStudyPackages + ShortsDetectionRules.YOUTUBE_PACKAGE,
                    ultraFocus = normalizedUltra
                )
            } else {
                config.copy(ultraFocus = normalizedUltra)
            }
        }

        fun isStrictModeActiveForUi(
            ytStrictActive: Boolean,
            igStrictActive: Boolean,
            runtimeState: com.example.gemvault.focus.FocusRuntimeState?,
            strictLocks: List<StrictLockStateEntity>,
            anyStrictSchedule: Boolean
        ): Boolean {
            val hasStrictLock = strictLocks.any { it.blockSplitScreen || it.blockFloatingWindow }
            return ytStrictActive ||
                igStrictActive ||
                (runtimeState?.config?.ultraFocus?.strictMode == true) ||
                hasStrictLock ||
                anyStrictSchedule
        }
    }
}
