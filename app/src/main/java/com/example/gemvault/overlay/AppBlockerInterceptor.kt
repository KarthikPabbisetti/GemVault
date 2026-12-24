package com.example.gemvault.overlay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.StudyModeExitAction
import com.example.gemvault.blocker.StudyModeSoftBackTracker
import com.example.gemvault.blocker.YouTubeStudyModeEngine
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.data.usage.StitchedPackageUsage
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.ui.common.resolveAppDisplayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Evaluates foreground app changes from Accessibility events and invokes [BlockOverlayController]
 * for Focus-session blocked packages, exhausted Daily App Limits, and Mindful Pause breathing gates.
 */
object AppBlockerInterceptor {

    private const val MINDFUL_PASS_DURATION_MS = 5 * 60_000L
    private const val USAGE_CACHE_TTL_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val studySoftBackTracker = StudyModeSoftBackTracker()
    private val stayInFocusExitGuard = StayInFocusExitGuard()

    private val mindfulPassUntilElapsedMs = ConcurrentHashMap<String, Long>()
    private val emergencyPassUntilElapsedMs = ConcurrentHashMap<String, Long>()
    private val emergencyPassInFlight = ConcurrentHashMap.newKeySet<String>()
    private val openCountLocalByDayAndPkg = ConcurrentHashMap<String, Int>()
    private val cachedRoomUsageMsByDayAndPkg = ConcurrentHashMap<String, Long>()
    private val cachedRoomFetchElapsedMs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var controller: BlockOverlayController? = null

    @Volatile
    private var pendingMindfulPausePackage: String? = null

    private val mindfulPausePostSeq = AtomicLong(0L)
    private val hardBlockPostSeq = AtomicLong(0L)
    @Volatile
    private var pendingHardBlockRunnable: Runnable? = null
    @Volatile
    private var pendingMindfulPauseRunnable: Runnable? = null

    @Volatile
    private var cachedDayKey: String = ""

    @Volatile
    private var cachedUsageElapsedMs: Long = 0L

    @Volatile
    private var cachedTodayUsage: Map<String, StitchedPackageUsage> = emptyMap()

    @Volatile
    private var lastForegroundPackage: String = ""

    @Volatile
    private var lastHardBlockShownElapsedMs: Long = 0L

    @Volatile
    private var lastHardBlockPackage: String = ""

    private fun getOrCreateController(context: Context): BlockOverlayController {
        controller?.let { return it }
        return synchronized(this) {
            controller ?: BlockOverlayController(
                context = context.applicationContext,
                onStayInFocus = { pkg ->
                    val appCtx = context.applicationContext
                    stayInFocusExitGuard.beginExit(pkg, SystemClock.elapsedRealtime())
                    cancelPendingShows()
                    lastHardBlockPackage = ""
                    BlockOverlayController.navigateHome(appCtx)
                },
                onContinueMindfulPass = { pkg ->
                    val dayKey = LocalDate.now().toString()
                    mindfulPassUntilElapsedMs["$dayKey:$pkg"] =
                        SystemClock.elapsedRealtime() + MINDFUL_PASS_DURATION_MS
                },
                onOpenYouTubeStudySettings = {
                    BlockOverlayController.openGemVaultBlocks(context.applicationContext)
                },
                onUseEmergencyPass = { pkg ->
                    val todayKey = LocalDate.now().toString()
                    val inflightKey = "$todayKey:$pkg"
                    if (!emergencyPassInFlight.add(inflightKey)) {
                        return@BlockOverlayController
                    }
                    scope.launch {
                        try {
                            val appCtx = context.applicationContext
                            val granted = UserPreferencesRepository.create(appCtx)
                                .consumeEmergencyUse(pkg, todayKey)
                            if (granted) {
                                grantEmergencyPassGrace(pkg, todayKey)
                                GemVaultDatabase.getInstance(appCtx).appLimitDao()
                                    .addEmergencyMinutes(pkg, AppLimitPolicy.EMERGENCY_PASS_MINUTES, todayKey)
                            } else {
                                emergencyPassUntilElapsedMs.remove(inflightKey)
                                enforceWholeAppHardBlock(
                                    context = appCtx,
                                    packageName = pkg,
                                    isFocusModeBlock = false,
                                    emergencyUsesRemaining = 0
                                )
                            }
                        } finally {
                            emergencyPassInFlight.remove(inflightKey)
                        }
                    }
                },
                onSoftBackExit = { payload ->
                    executeStudyModeSoftBack(
                        context = context.applicationContext,
                        surfaceKey = payload.softBackSurfaceKey,
                        pauseMedia = payload.softBackPauseMedia
                    )
                },
                beforeShowCheck = { pkg ->
                    canAddOverlayForPackage(context.applicationContext, pkg)
                }
            ).also { controller = it }
        }
    }

    private fun cancelPendingShows() {
        hardBlockPostSeq.incrementAndGet()
        mindfulPausePostSeq.incrementAndGet()
        pendingMindfulPausePackage = null
        pendingHardBlockRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHardBlockRunnable = null
        pendingMindfulPauseRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingMindfulPauseRunnable = null
        controller?.cancelPendingShow()
    }

    private fun canAddOverlayForPackage(context: Context, targetPackage: String): Boolean {
        if (stayInFocusExitGuard.shouldSuppressShow(targetPackage, SystemClock.elapsedRealtime())) {
            return false
        }
        val service = AccessibilityOverlayBridge.getService() ?: return true
        val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull() ?: return true
        val activePkg = try {
            activeRoot.packageName?.toString()
        } finally {
            @Suppress("DEPRECATION")
            activeRoot.recycle()
        }
        if (!activePkg.isNullOrBlank()) {
            if (isLauncherPackage(context, activePkg)) return false
            if (activePkg != targetPackage) return false
        }
        return true
    }

    fun exitingBlockedPackage(): String? = stayInFocusExitGuard.exitingBlockedPackage

    fun onHomeWindowEvent(nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        stayInFocusExitGuard.onHomeEvent(nowElapsedMs)
    }

    fun shouldSuppressExitTransitionEvent(
        eventPackage: String,
        isWindowStateChanged: Boolean,
        isWindowContentChanged: Boolean,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean = stayInFocusExitGuard.shouldSuppressEvent(
        eventPackage = eventPackage,
        isWindowStateChanged = isWindowStateChanged,
        isWindowContentChanged = isWindowContentChanged,
        nowElapsedMs = nowElapsedMs
    )

    fun shouldSuppressExitTransitionShow(
        targetPackage: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean = stayInFocusExitGuard.shouldSuppressShow(targetPackage, nowElapsedMs)

    internal fun executeStudyModeSoftBack(
        context: Context,
        surfaceKey: String,
        pauseMedia: Boolean = true,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        tracker: StudyModeSoftBackTracker = studySoftBackTracker,
        resetStudySession: () -> Unit = { YouTubeStudyModeEngine.resetWatchSession() },
        dispatchAction: (StudyModeExitAction, Boolean) -> StudyModeExitAction = { action, shouldPause ->
            BlockOverlayController.performSoftBackOrHome(
                context = context.applicationContext,
                action = action,
                pauseMedia = shouldPause
            )
        }
    ): StudyModeExitAction {
        resetStudySession()
        val planned = tracker.nextAction(surfaceKey, nowElapsedMs)
        val executed = dispatchAction(planned, pauseMedia)
        if (executed == StudyModeExitAction.BACK_AND_PAUSE) {
            tracker.recordGraceWindow(surfaceKey, nowElapsedMs)
        }
        return executed
    }

    fun remainingStudySoftBackGraceMs(
        surfaceKey: String,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Long = studySoftBackTracker.remainingGraceMs(surfaceKey, nowElapsedMs)

    fun resetStudySoftBackState() {
        studySoftBackTracker.reset()
    }

    fun isOverlayShowing(): Boolean = controller?.isShowing == true

    fun isOverlayShowingFor(packageName: String): Boolean =
        controller?.isShowingForPackage(packageName) == true

    fun onMainActivityResumed(context: Context) {
        val appContext = context.applicationContext
        lastForegroundPackage = appContext.packageName
        lastHardBlockPackage = ""
        stayInFocusExitGuard.clear()
        cancelPendingShows()
        resetStudySoftBackState()
        dismissOverlay(appContext)
    }

    fun showCustomCalmHardBlock(
        context: Context,
        packageName: String,
        appName: String,
        titleOverride: String? = null,
        subtitleOverride: String? = null,
        showYouTubeStudyPrompt: Boolean = false,
        softBackExit: Boolean = false,
        softBackSurfaceKey: String = packageName,
        softBackPauseMedia: Boolean = true,
        stayActionLabel: String? = null
    ) {
        val appContext = context.applicationContext
        val isFocusActive = FocusEngineCoordinator.getInstance(appContext).runtimeState.value != null
        val token = hardBlockPostSeq.incrementAndGet()
        pendingHardBlockRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingHardBlockRunnable = null
            if (hardBlockPostSeq.get() != token) return@Runnable
            val ctrl = getOrCreateController(appContext)
            if (!ctrl.isShowing && !canAddOverlayForPackage(appContext, packageName)) {
                return@Runnable
            }
            ctrl.show(
                BlockOverlayPayload.CalmHardBlock(
                    packageName = packageName,
                    appName = appName,
                    isFocusModeBlock = isFocusActive || titleOverride != null,
                    titleOverride = titleOverride,
                    subtitleOverride = subtitleOverride,
                    showYouTubeStudyPrompt = showYouTubeStudyPrompt,
                    softBackExit = softBackExit,
                    softBackSurfaceKey = softBackSurfaceKey,
                    softBackPauseMedia = softBackPauseMedia,
                    stayActionLabel = stayActionLabel
                )
            )
            lastHardBlockPackage = packageName
            lastHardBlockShownElapsedMs = SystemClock.elapsedRealtime()
        }
        pendingHardBlockRunnable = runnable
        mainHandler.post(runnable)
    }

    fun enforceWholeAppHardBlock(
        context: Context,
        packageName: String,
        appName: String = resolveAppDisplayName(context.applicationContext, packageName),
        isFocusModeBlock: Boolean,
        titleOverride: String? = null,
        subtitleOverride: String? = null,
        showYouTubeStudyPrompt: Boolean = true,
        emergencyUsesRemaining: Int = 0
    ) {
        val appContext = context.applicationContext
        if (stayInFocusExitGuard.shouldSuppressShow(packageName, SystemClock.elapsedRealtime())) {
            return
        }
        val isNewTransition = packageName != lastForegroundPackage
        lastForegroundPackage = packageName
        pendingMindfulPausePackage = null
        mindfulPausePostSeq.incrementAndGet()
        if (isNewTransition) {
            scope.launch {
                GemVaultDatabase.getInstance(appContext).dailyUsageSnapshotDao()
                    .incrementBlockedAttempt(LocalDate.now().toString(), packageName)
            }
        }
        val token = hardBlockPostSeq.incrementAndGet()
        pendingHardBlockRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingHardBlockRunnable = null
            if (hardBlockPostSeq.get() != token) return@Runnable
            if (lastForegroundPackage != packageName) return@Runnable
            if (stayInFocusExitGuard.shouldSuppressShow(packageName, SystemClock.elapsedRealtime())) {
                return@Runnable
            }
            val ctrl = getOrCreateController(appContext)
            if (ctrl.isShowingHardBlockForPackage(packageName)) {
                return@Runnable
            }
            if (!ctrl.isShowing && !canAddOverlayForPackage(appContext, packageName)) {
                return@Runnable
            }
            lastHardBlockPackage = packageName
            lastHardBlockShownElapsedMs = SystemClock.elapsedRealtime()
            ctrl.show(
                BlockOverlayPayload.CalmHardBlock(
                    packageName = packageName,
                    appName = appName,
                    isFocusModeBlock = isFocusModeBlock,
                    titleOverride = titleOverride,
                    subtitleOverride = subtitleOverride,
                    showYouTubeStudyPrompt = showYouTubeStudyPrompt,
                    emergencyUsesRemaining = emergencyUsesRemaining
                )
            )
        }
        pendingHardBlockRunnable = runnable
        mainHandler.post(runnable)
    }

    fun grantEmergencyPassGrace(
        packageName: String,
        todayKey: String = LocalDate.now().toString(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ) {
        emergencyPassUntilElapsedMs["$todayKey:$packageName"] =
            nowElapsedMs + AppLimitPolicy.EMERGENCY_PASS_MINUTES * 60_000L
    }

    fun hasActiveEmergencyPass(
        packageName: String,
        todayKey: String = LocalDate.now().toString(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val untilMs = emergencyPassUntilElapsedMs["$todayKey:$packageName"] ?: return false
        return nowElapsedMs < untilMs
    }

    fun clearEmergencyPassForTest(packageName: String, todayKey: String) {
        emergencyPassUntilElapsedMs.remove("$todayKey:$packageName")
    }

    fun isDailyLimitExhausted(
        context: Context,
        packageName: String,
        limit: AppLimitEntity
    ): Boolean {
        if (!limit.isEnabled) return false
        val appContext = context.applicationContext
        val today = LocalDate.now()
        val todayKey = today.toString()
        if (hasActiveEmergencyPass(packageName, todayKey)) {
            return false
        }
        val reconciledLimit = DailyLimitResetHelper.reconcileAppLimit(limit, today)
        val stitched = getTodayUsageCached(appContext, today, todayKey)
        val cacheKey = "$todayKey:$packageName"
        val nowElapsed = SystemClock.elapsedRealtime()
        val lastFetch = cachedRoomFetchElapsedMs[cacheKey] ?: 0L
        if (nowElapsed - lastFetch >= USAGE_CACHE_TTL_MS) {
            cachedRoomFetchElapsedMs[cacheKey] = nowElapsed
            scope.launch {
                val snapshot = GemVaultDatabase.getInstance(appContext)
                    .dailyUsageSnapshotDao()
                    .getSnapshot(todayKey, packageName)
                cachedRoomUsageMsByDayAndPkg[cacheKey] = snapshot?.foregroundMs ?: 0L
            }
        }
        val roomMs = cachedRoomUsageMsByDayAndPkg[cacheKey] ?: 0L
        val usedMs = maxOf(stitched[packageName]?.foregroundMs ?: 0L, roomMs)
        return DailyLimitResetHelper.isLimitReached(reconciledLimit, usedMs, today)
    }

    fun remainingEmergencyUsesForLimit(
        context: Context,
        packageName: String,
        limit: AppLimitEntity
    ): Int {
        val today = LocalDate.now()
        val todayKey = today.toString()
        val policy = BlockerEngineCoordinator.getInstance(context.applicationContext)
            .snapshot.prefs.appLimitPolicies[packageName]
            ?.reconcileForDay(todayKey)
        if (DailyLimitResetHelper.isStrictLockedForToday(limit, policy, today)) return 0
        return policy?.emergencyUsesRemaining(todayKey) ?: 0
    }

    fun dismissOverlay(context: Context) {
        val appContext = context.applicationContext
        lastHardBlockPackage = ""
        cancelPendingShows()
        mainHandler.post {
            getOrCreateController(appContext).dismiss()
        }
    }

    fun onForegroundPackage(context: Context, packageName: String) {
        val appContext = context.applicationContext
        if (packageName.isBlank() ||
            packageName == appContext.packageName ||
            packageName == "com.android.systemui"
        ) {
            // Do NOT dismiss on appContext.packageName here: the floating mini-timer pill
            // and block overlay share GemVault's package name.
            return
        }
        if (isLauncherPackage(appContext, packageName)) {
            lastForegroundPackage = packageName
            dismissOverlay(appContext)
            return
        }

        val isNewTransition = packageName != lastForegroundPackage
        lastForegroundPackage = packageName
        if (pendingMindfulPausePackage != null && pendingMindfulPausePackage != packageName) {
            pendingMindfulPausePackage = null
            mindfulPausePostSeq.incrementAndGet()
        }

        scope.launch {
            if (lastForegroundPackage != packageName) return@launch
            val db = GemVaultDatabase.getInstance(appContext)
            val category = db.appCategoryDao().getByPackage(packageName)
            if (lastForegroundPackage != packageName) return@launch
            if (AppCategoryClassifier.isAlwaysAllowed(packageName, category)) {
                dismissOverlay(appContext)
                return@launch
            }

            // 1. Active Focus Session Hard Block (supports both blocklist and Study Home allowlist)
            val activeRuntime = FocusEngineCoordinator.getInstance(appContext).runtimeState.value
            if (FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                    runtime = activeRuntime,
                    packageName = packageName,
                    isAlwaysAllowed = false,
                    rules = BlockerEngineCoordinator.getInstance(appContext).externalRules
                )
            ) {
                val appName = resolveAppDisplayName(appContext, packageName)
                if (isNewTransition) {
                    db.dailyUsageSnapshotDao().incrementBlockedAttempt(
                        LocalDate.now().toString(),
                        packageName
                    )
                }
                if (lastForegroundPackage != packageName) return@launch
                enforceWholeAppHardBlock(
                    context = appContext,
                    packageName = packageName,
                    appName = appName,
                    isFocusModeBlock = true
                )
                return@launch
            }

            // 2. Active Schedule Hard Block
            if (BlockerEngineCoordinator.getInstance(appContext).isPackageBlockedByActiveSchedule(packageName)) {
                val appName = resolveAppDisplayName(appContext, packageName)
                if (isNewTransition) {
                    db.dailyUsageSnapshotDao().incrementBlockedAttempt(
                        LocalDate.now().toString(),
                        packageName
                    )
                }
                if (lastForegroundPackage != packageName) return@launch
                enforceWholeAppHardBlock(
                    context = appContext,
                    packageName = packageName,
                    appName = appName,
                    isFocusModeBlock = true,
                    titleOverride = "$appName is blocked by schedule",
                    subtitleOverride = "Active focus schedule in progress"
                )
                return@launch
            }

            // 3. Per-App Daily Limits & Mindful Pause (strict calendar-day reset)
            val rawLimit = db.appLimitDao().getByPackage(packageName)
            if (rawLimit == null || !rawLimit.isEnabled) {
                dismissOverlay(appContext)
                return@launch
            }

            val today = LocalDate.now()
            val todayKey = today.toString()
            if (hasActiveEmergencyPass(packageName, todayKey)) {
                dismissOverlay(appContext)
                return@launch
            }
            val limit = DailyLimitResetHelper.reconcileAppLimit(rawLimit, today)
            if (limit != rawLimit) {
                db.appLimitDao().upsert(limit)
                UserPreferencesRepository.create(appContext).resetAppLimitPoliciesForDayIfNeeded(todayKey)
            }

            val stitched = getTodayUsageCached(appContext, today, todayKey)
            val snapshot = db.dailyUsageSnapshotDao().getSnapshot(todayKey, packageName)
            val cacheKey = "$todayKey:$packageName"
            cachedRoomUsageMsByDayAndPkg[cacheKey] = snapshot?.foregroundMs ?: 0L
            cachedRoomFetchElapsedMs[cacheKey] = SystemClock.elapsedRealtime()
            val usedMs = maxOf(stitched[packageName]?.foregroundMs ?: 0L, snapshot?.foregroundMs ?: 0L)
            val appName = resolveAppDisplayName(appContext, packageName)
            val effectiveBudgetMs = DailyLimitResetHelper.effectiveDailyBudgetMs(limit, today)
            val policy = BlockerEngineCoordinator.getInstance(appContext)
                .snapshot.prefs.appLimitPolicies[packageName]
                ?.reconcileForDay(todayKey)

            if (lastForegroundPackage != packageName) return@launch

            if (usedMs >= effectiveBudgetMs) {
                if (isNewTransition) {
                    db.dailyUsageSnapshotDao().incrementBlockedAttempt(todayKey, packageName)
                }
                val isStrict = DailyLimitResetHelper.isStrictLockedForToday(limit, policy, today)
                val emergencyLeft = if (isStrict) 0 else (policy?.emergencyUsesRemaining(todayKey) ?: 0)
                enforceWholeAppHardBlock(
                    context = appContext,
                    packageName = packageName,
                    appName = appName,
                    isFocusModeBlock = false,
                    emergencyUsesRemaining = emergencyLeft
                )
                return@launch
            }

            val showRemindersBeforeLimit = policy?.showRemindersBeforeLimit ?: limit.mindfulPauseEnabled
            if (showRemindersBeforeLimit) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val passKey = "$todayKey:$packageName"
                val passUntil = mindfulPassUntilElapsedMs[passKey] ?: 0L
                if (isNewTransition && nowElapsed >= passUntil) {
                    val countKey = "$todayKey:$packageName"
                    val updatedLocal = (openCountLocalByDayAndPkg[countKey] ?: 0) + 1
                    openCountLocalByDayAndPkg[countKey] = updatedLocal
                    val openCount = maxOf(
                        updatedLocal,
                        stitched[packageName]?.launchCount ?: 0,
                        snapshot?.launchCount ?: 0
                    )
                    val remainingBudgetMs = (effectiveBudgetMs - usedMs).coerceAtLeast(0L)
                    pendingMindfulPausePackage = packageName
                    val token = mindfulPausePostSeq.incrementAndGet()
                    pendingMindfulPauseRunnable?.let { mainHandler.removeCallbacks(it) }
                    val runnable = Runnable {
                        pendingMindfulPauseRunnable = null
                        if (lastForegroundPackage != packageName ||
                            pendingMindfulPausePackage != packageName ||
                            mindfulPausePostSeq.get() != token
                        ) {
                            return@Runnable
                        }
                        pendingMindfulPausePackage = null
                        val ctrl = getOrCreateController(appContext)
                        if (!ctrl.isShowing && !canAddOverlayForPackage(appContext, packageName)) {
                            return@Runnable
                        }
                        ctrl.show(
                            BlockOverlayPayload.MindfulPause(
                                packageName = packageName,
                                appName = appName,
                                openCountToday = openCount,
                                remainingBudgetMs = remainingBudgetMs
                            )
                        )
                    }
                    pendingMindfulPauseRunnable = runnable
                    mainHandler.post(runnable)
                    return@launch
                } else if (pendingMindfulPausePackage == packageName ||
                    controller?.isShowingForPackage(packageName) == true ||
                    nowElapsed >= passUntil
                ) {
                    return@launch
                }
            }

            dismissOverlay(appContext)
        }
    }

    private fun getTodayUsageCached(
        context: Context,
        today: LocalDate,
        todayKey: String
    ): Map<String, StitchedPackageUsage> {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (cachedDayKey == todayKey && nowElapsed - cachedUsageElapsedMs < USAGE_CACHE_TTL_MS) {
            return cachedTodayUsage
        }
        val fresh = UsageStatsStitcher.queryAndStitchForDay(context, today)
        cachedDayKey = todayKey
        cachedUsageElapsedMs = nowElapsed
        cachedTodayUsage = fresh
        return fresh
    }

    private fun isLauncherPackage(context: Context, packageName: String): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = runCatching {
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())
        return packageName in resolved
    }
}
