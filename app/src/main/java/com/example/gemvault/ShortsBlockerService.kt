package com.example.gemvault

import android.accessibilityservice.AccessibilityService
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.blocker.AntiTripleTapStateMachine
import com.example.gemvault.blocker.BlockerEngineCoordinator
import com.example.gemvault.blocker.BlockerRulesSnapshot
import com.example.gemvault.blocker.BrowserBlockDecision
import com.example.gemvault.blocker.BrowserBlockReason
import com.example.gemvault.blocker.BrowserBlockerEngine
import com.example.gemvault.blocker.EscalationAction
import com.example.gemvault.blocker.MultiWindowCooldownTracker
import com.example.gemvault.blocker.MultiWindowDetector
import com.example.gemvault.blocker.MultiWindowGuard
import com.example.gemvault.blocker.PatternBreakDecision
import com.example.gemvault.blocker.PatternBreakTracker
import com.example.gemvault.blocker.YouTubeScreenAnalysis
import com.example.gemvault.blocker.YouTubeStudyDecision
import com.example.gemvault.blocker.YouTubeStudyModeEngine
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.model.ScheduleStatus
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.overlay.AccessibilityOverlayBridge
import com.example.gemvault.overlay.AppBlockerInterceptor
import com.example.gemvault.overlay.BlockOverlayController
import com.example.gemvault.overlay.GuidedPermissionOverlay
import com.example.gemvault.overlay.TransientShieldOverlay
import com.example.gemvault.receiver.BootPersistenceReceiver
import com.example.gemvault.scheduler.ScheduleAlarmManager
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import com.example.gemvault.ui.common.resolveAppDisplayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Low-latency AccessibilityService enforcing whole-app blocks (Focus Session, Schedules,
 * Daily Limits), Short-Form blocks (YT Shorts, IG Reels, FB Reels, Snap Spotlight),
 * Anti-Triple-Tap verification escalation, Pattern-Break mode, YouTube Study Mode,
 * Multi-Browser website & web-mirror blocking, Split-Screen/Floating window guards,
 * and Strict/Banking safe self-disabling.
 */
class ShortsBlockerService : AccessibilityService() {

    private val storage by lazy {
        DetoxTimerManager.SharedPrefsStorage(
            applicationContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        )
    }

    private val dpm by lazy {
        applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    }

    private val adminComponent by lazy {
        ComponentName(applicationContext, AppDeviceAdminReceiver::class.java)
    }

    private val coordinator by lazy {
        BlockerEngineCoordinator.getInstance(applicationContext)
    }

    private val antiTripleTap = AntiTripleTapStateMachine()
    private val patternBreakTracker = PatternBreakTracker()
    private val multiWindowCooldown = MultiWindowCooldownTracker()

    private var workerThread: HandlerThread? = null
    private lateinit var workerHandler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentForegroundPackage: String = ""

    @Volatile
    private var pendingEventPackage: String? = null

    @Volatile
    private var pendingVerticalScroll: Boolean = false

    @Volatile
    private var pendingWindowsChanged: Boolean = false

    @Volatile
    private var showingPart4OverlayPackage: String? = null

    @Volatile
    private var lastInspectionStartMs: Long = 0L

    @Volatile
    private var lastHighFreqNonDeepCheckMs: Long = 0L

    private var lastHomePressTime = 0L
    private var lastBackPressTime = 0L
    private var lastHomeBounceTime = 0L
    private val cacheLock = Any()
    private var cachedLauncherPackages: Set<String> = emptySet()
    private var launcherCacheTimestampMs: Long = 0L
    private var cachedImePackages: Set<String> = emptySet()
    private var imeCacheTimestampMs: Long = 0L

    @Volatile
    private var lastPausedStudySurfaceKey: String? = null

    private var softBackRecheckRunnable: Runnable? = null

    private val verificationRunnables = ConcurrentHashMap<ShortFormPlatform, Runnable>()
    private val lastScrollYByPackage = ConcurrentHashMap<String, Int>()
    private val scheduleReconcileInFlight = AtomicBoolean(false)
    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var packageReceiverRegistered = false

    private val packageAddedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_PACKAGE_ADDED) return
            val pkg = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
            val userManager = getSystemService(Context.USER_SERVICE) as? UserManager
            if (userManager?.isUserUnlocked != false) {
                BootPersistenceReceiver.enqueueReconciliationWork(applicationContext, reinstalledPackage = pkg)
            }
        }
    }

    private val coalescedInspectRunnable = Runnable {
        if (!::workerHandler.isInitialized) return@Runnable
        val pkg = pendingEventPackage
        pendingEventPackage = null
        val scrolled = pendingVerticalScroll
        val winChanged = pendingWindowsChanged
        pendingVerticalScroll = false
        pendingWindowsChanged = false
        lastInspectionStartMs = SystemClock.elapsedRealtime()
        runInspection(pkg, scrolled, winChanged)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isServiceConnected.value = true
        serviceScope.cancel()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AccessibilityOverlayBridge.attach(this)
        GuidedPermissionOverlay.dismiss()
        coordinator.reloadExternalRulesFromAssets()

        val thread = HandlerThread("GemVaultA11yWorker").apply { start() }
        workerThread = thread
        workerHandler = Handler(thread.looper)

        if (!packageReceiverRegistered) {
            val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
                addDataScheme("package")
            }
            runCatching {
                ContextCompat.registerReceiver(
                    this,
                    packageAddedReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                packageReceiverRegistered = true
            }
        }
    }

    override fun onDestroy() {
        _isServiceConnected.value = false
        cleanupLifecycle()
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isServiceConnected.value = false
        cleanupLifecycle()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        clearWorkerCallbacks()
    }

    private fun cleanupLifecycle() {
        if (packageReceiverRegistered) {
            packageReceiverRegistered = false
            runCatching { unregisterReceiver(packageAddedReceiver) }
        }
        AccessibilityOverlayBridge.detach(this)
        TransientShieldOverlay.dismiss()
        clearWorkerCallbacks()
        serviceScope.cancel()
        workerThread?.quitSafely()
        workerThread = null
    }

    private fun clearWorkerCallbacks() {
        if (::workerHandler.isInitialized) {
            workerHandler.removeCallbacks(coalescedInspectRunnable)
            verificationRunnables.values.forEach { workerHandler.removeCallbacks(it) }
            softBackRecheckRunnable?.let { workerHandler.removeCallbacks(it) }
        }
        softBackRecheckRunnable = null
        verificationRunnables.clear()
        antiTripleTap.reset()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun cancelSoftBackRecheck() {
        softBackRecheckRunnable?.let {
            if (::workerHandler.isInitialized) {
                workerHandler.removeCallbacks(it)
            }
        }
        softBackRecheckRunnable = null
    }

    private fun scheduleSoftBackRecheck(targetPackage: String, delayMs: Long) {
        if (!::workerHandler.isInitialized) return
        cancelSoftBackRecheck()
        val runnable = Runnable {
            softBackRecheckRunnable = null
            if (currentForegroundPackage == targetPackage) {
                runInspection(targetPackage, isVerticalScroll = false, windowsChanged = false)
            }
        }
        softBackRecheckRunnable = runnable
        workerHandler.postDelayed(runnable, delayMs.coerceAtLeast(50L))
    }

    private fun resetAntiTripleTapPlatform(platform: ShortFormPlatform) {
        antiTripleTap.reset(platform)
        verificationRunnables.remove(platform)?.let {
            if (::workerHandler.isInitialized) {
                workerHandler.removeCallbacks(it)
            }
        }
    }

    private fun handleShortFormNonMatch(platform: ShortFormPlatform, nowElapsedMs: Long) {
        if (!antiTripleTap.isAwaitingVerificationOrActiveShield(platform, nowElapsedMs)) {
            resetAntiTripleTapPlatform(platform)
        }
        patternBreakTracker.resetIfSustainedNonMatch(platform, nowElapsedMs)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::workerHandler.isInitialized) return
        val rules = coordinator.externalRules
        val eventType = event.eventType
        val eventPkg = event.packageName?.toString().orEmpty()
        val isNoise = isNoisePackage(eventPkg)

        // Never let SystemUI, GemVault overlays/pill, IMEs, or transient popups cancel or
        // overwrite an in-flight inspection of a real foreground app.
        if (isNoise) {
            if (eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                return
            }
            pendingEventPackage = null
            pendingWindowsChanged = true
            workerHandler.removeCallbacks(coalescedInspectRunnable)
            workerHandler.postDelayed(coalescedInspectRunnable, 40L)
            return
        }

        val isHighFreqEvent = eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
        if (isHighFreqEvent) {
            val isProtectedTamperSurface =
                ShortsDetectionRules.isSettingsPackage(eventPkg, rules) ||
                    ShortsDetectionRules.isSettingsPackage(currentForegroundPackage, rules) ||
                    ShortsDetectionRules.isPackageInstaller(eventPkg) ||
                    ShortsDetectionRules.isPackageInstaller(currentForegroundPackage)
            if (currentForegroundPackage.isBlank() && eventPkg in rules.allDeepInspectionPackages) {
                currentForegroundPackage = eventPkg
            }
            if (!isProtectedTamperSurface &&
                currentForegroundPackage !in rules.allDeepInspectionPackages &&
                eventPkg !in rules.allDeepInspectionPackages
            ) {
                val targetLimitPkg = currentForegroundPackage.ifBlank { eventPkg }
                val hasActiveLimit = coordinator.snapshot.appLimitsByPackage[targetLimitPkg]?.isEnabled == true
                if (!hasActiveLimit) {
                    return
                }
                val nowElapsed = SystemClock.elapsedRealtime()
                if (nowElapsed - lastHighFreqNonDeepCheckMs < NON_DEEP_LIMIT_RECHECK_MS) {
                    return
                }
                lastHighFreqNonDeepCheckMs = nowElapsed
            }
        }

        // O(1) drop of high-frequency seekbar chatter before scheduling HandlerThread tree work.
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val source = event.source
            if (source != null) {
                val viewId = try {
                    source.viewIdResourceName.orEmpty()
                } finally {
                    @Suppress("DEPRECATION")
                    source.recycle()
                }
                if (ShortsDetectionRules.isNoisySeekbarId(viewId, rules)) {
                    return
                }
            }
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (eventPkg != currentForegroundPackage) {
                onPackageChanged(eventPkg, rules)
            }
            pendingEventPackage = eventPkg
        } else if (pendingEventPackage.isNullOrBlank()) {
            pendingEventPackage = currentForegroundPackage.ifBlank { eventPkg }
        }

        val hasScrollDelta = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dy = event.scrollDeltaY
            val dx = event.scrollDeltaX
            dy != 0 && kotlin.math.abs(dy) > kotlin.math.abs(dx)
        } else {
            val prevY = lastScrollYByPackage.put(eventPkg, event.scrollY)
            prevY != null && event.scrollY != prevY
        }
        if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && hasScrollDelta) {
            pendingVerticalScroll = true
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            pendingWindowsChanged = true
        }

        workerHandler.removeCallbacks(coalescedInspectRunnable)
        val elapsedSinceLast = SystemClock.elapsedRealtime() - lastInspectionStartMs
        val delayMs = when {
            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED -> 40L
            elapsedSinceLast >= COALESCE_WINDOW_MS -> 0L
            else -> COALESCE_WINDOW_MS
        }
        workerHandler.postDelayed(coalescedInspectRunnable, delayMs)
    }

    private fun onPackageChanged(newPkg: String, rules: ExternalDetectionRules) {
        val oldPkg = currentForegroundPackage
        currentForegroundPackage = newPkg

        if (oldPkg != newPkg) {
            if (oldPkg.isNotBlank()) {
                lastScrollYByPackage.remove(oldPkg)
            }
            if (oldPkg in rules.youtubePackages && newPkg !in rules.youtubePackages) {
                YouTubeStudyModeEngine.resetWatchSession()
                lastPausedStudySurfaceKey = null
                cancelSoftBackRecheck()
                AppBlockerInterceptor.resetStudySoftBackState()
            }
            patternBreakForPackage(oldPkg)?.let {
                patternBreakTracker.reset(it)
                resetAntiTripleTapPlatform(it)
            }
            if (showingPart4OverlayPackage != null && showingPart4OverlayPackage != newPkg) {
                showingPart4OverlayPackage = null
                AppBlockerInterceptor.dismissOverlay(applicationContext)
            }
        }
    }

    private fun runInspection(
        eventPackageName: String?,
        isVerticalScroll: Boolean,
        windowsChanged: Boolean
    ) {
        val rules = coordinator.externalRules
        val currentElapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(this)

        val userManager = getSystemService(Context.USER_SERVICE) as? UserManager
        val isUnlocked = userManager?.isUserUnlocked != false

        val ytState: DetoxTimerManager.TimerState
        val igState: DetoxTimerManager.TimerState
        if (isUnlocked) {
            ytState = DetoxTimerManager.reconcileTimer(
                storage = storage,
                platform = Platform.YOUTUBE,
                currentElapsed = currentElapsed,
                bootCount = bootCount,
                persistCheckpoint = true
            )
            igState = DetoxTimerManager.reconcileTimer(
                storage = storage,
                platform = Platform.INSTAGRAM,
                currentElapsed = currentElapsed,
                bootCount = bootCount,
                persistCheckpoint = true
            )
            if (!com.example.gemvault.service.FocusEngineService.isRunning.get()) {
                FocusEngineCoordinator.getInstance(applicationContext).reconcileExpirationIfNeeded()
            }
            coordinator.ensureUnlockedRulesStarted()
        } else {
            ytState = DetoxTimerManager.TimerState(isActive = false, remainingMillis = 0L, justExpired = false)
            igState = DetoxTimerManager.TimerState(isActive = false, remainingMillis = 0L, justExpired = false)
        }
        val useWarmCoordinator = isUnlocked && coordinator.snapshot.isInitialized

        val isYtDetoxStrict = isUnlocked && ytState.isActive &&
            DetoxTimerManager.isStrictModeEnabled(storage, Platform.YOUTUBE) &&
            !FocusEngineCoordinator.isFocusOwnedYoutubeDetox(applicationContext)
        val isIgDetoxStrict = isUnlocked && igState.isActive &&
            DetoxTimerManager.isStrictModeEnabled(storage, Platform.INSTAGRAM)
        val directBootStrictActive = if (!useWarmCoordinator) {
            DirectBootLockStore.reconcileAll(this)
                .any { it.blockSplitScreen || it.blockFloatingWindow }
        } else {
            false
        }
        val directBootUninstall = if (!useWarmCoordinator) {
            DirectBootLockStore.isUninstallProtectedInDirectBoot(this)
        } else {
            false
        }
        val isAnyStrictMode = (if (useWarmCoordinator) coordinator.isStrictModeActive(ytState, igState, storage) else false) ||
            directBootStrictActive || isYtDetoxStrict || isIgDetoxStrict
        val isUninstallProtected = (if (useWarmCoordinator) coordinator.isUninstallProtectedNow(isYtDetoxStrict, isIgDetoxStrict) else false) ||
            directBootUninstall

        // 0. Multi-window split-screen / floating-window guard
        val blockSplit = coordinator.isSplitScreenBlockedNow()
        val blockFloat = coordinator.isFloatingWindowBlockedNow()
        if ((windowsChanged && isUnlocked) || blockSplit || blockFloat) {
            if (blockSplit || blockFloat) {
                val ownPkg = applicationContext.packageName
                val isGemVaultFocused = MultiWindowGuard.isPackageActiveOrFocused(this, ownPkg)
                val hasVisibleIme = runCatching { windows }.getOrNull()
                    ?.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == true
                val appWindows = MultiWindowGuard.readApplicationWindows(this, setOf("com.android.systemui"))
                val screenBounds = MultiWindowGuard.getScreenBounds(this)
                val violation = MultiWindowDetector.detectViolation(
                    windows = appWindows,
                    screenBounds = screenBounds,
                    blockSplitScreen = blockSplit,
                    blockFloatingWindow = blockFloat && !hasVisibleIme && !isGemVaultFocused,
                    excludedPackages = setOf(ownPkg),
                    isPackageRestricted = { pkg ->
                        pkg != ownPkg &&
                            !isLauncherPackage(pkg) &&
                            !AppCategoryClassifier.isAlwaysAllowed(
                                pkg,
                                coordinator.snapshot.categoriesByPackage[pkg]
                            ) && isUnlocked && coordinator.isPackageBlockedByFocusOrLimitOrRules(pkg)
                    }
                )
                if (violation != null) {
                    val offendingPkg = violation.offendingWindow.packageName
                    val shieldKey = MultiWindowGuard.buildShieldKey(offendingPkg, violation.mode)
                    val isSmallFloatingOrPip = MultiWindowGuard.isSmallFloatingOrPipWindow(
                        bounds = violation.offendingWindow.bounds,
                        screenBounds = screenBounds
                    )
                    val inCooldown = multiWindowCooldown.isInCooldown(offendingPkg, currentElapsed)

                    if (!inCooldown || TransientShieldOverlay.isShowingFor(shieldKey)) {
                        val appName = resolveAppDisplayName(applicationContext, offendingPkg)
                        if (isSmallFloatingOrPip) {
                            TransientShieldOverlay.showFullScreenShield(
                                context = applicationContext,
                                title = "$appName blocked",
                                subtitle = "$appName cannot be used in a floating or PiP window during focus",
                                durationMs = PIP_SHIELD_DURATION_MS,
                                shieldKey = shieldKey,
                                actionLabel = "Close & Return to Focus",
                                onAction = {
                                    multiWindowCooldown.recordCooldown(offendingPkg, SystemClock.elapsedRealtime())
                                    returnToFocusOrHome()
                                },
                                onAutoDismiss = {
                                    multiWindowCooldown.recordCooldown(offendingPkg, SystemClock.elapsedRealtime())
                                    returnToFocusOrHome()
                                }
                            )
                            return
                        } else {
                            val alreadyShowing = TransientShieldOverlay.isShowingFor(shieldKey)
                            TransientShieldOverlay.showBoundsMatchedPaneShield(
                                context = applicationContext,
                                bounds = violation.offendingWindow.bounds,
                                title = "$appName blocked",
                                subtitle = "$appName cannot be used in split screen during focus",
                                durationMs = 2_000L,
                                shieldKey = shieldKey
                            )
                            if (!alreadyShowing) {
                                performHomeDebounced()
                            }
                            return
                        }
                    }
                }
            }
        }

        val activePackage = resolveForegroundApplicationPackage(eventPackageName, windowsChanged) ?: return
        if (activePackage != currentForegroundPackage) {
            onPackageChanged(activePackage, rules)
        }

        val snapshot = coordinator.snapshot

        if (isUnlocked && snapshot.isInitialized) {
            val nowDt = LocalDateTime.now()
            val needsScheduleSync = snapshot.schedules.any { s ->
                val expectedActive = isScheduleWindowActiveNow(s, nowDt)
                val currentActive = s.status == ScheduleStatus.ACTIVE
                expectedActive != currentActive
            }
            if (needsScheduleSync && scheduleReconcileInFlight.compareAndSet(false, true)) {
                serviceScope.launch {
                    try {
                        ScheduleAlarmManager.reconcileActiveScheduleStatuses(applicationContext)
                    } finally {
                        scheduleReconcileInFlight.set(false)
                    }
                }
            }
        }

        // 1. Always-Allowed: Never block UPI/Banking/Emergency/Dialer/Clock apps under any condition.
        if (AppCategoryClassifier.isAlwaysAllowed(activePackage, snapshot.categoriesByPackage[activePackage])) {
            if (showingPart4OverlayPackage != null || AppBlockerInterceptor.isOverlayShowing()) {
                showingPart4OverlayPackage = null
                AppBlockerInterceptor.dismissOverlay(applicationContext)
            }
            return
        }

        // 2. Global Strict & Uninstall Defense (Package Installer + Settings App Info / A11y + Block Home Screen)
        val isHideHomeActive = if (useWarmCoordinator) {
            coordinator.isHideHomeScreenActive()
        } else {
            DirectBootLockStore.isHideHomeScreenActiveInDirectBoot(this)
        }
        if (isHideHomeActive && isLauncherPackage(activePackage)) {
            bounceBackToActiveFocusScreen()
            return
        }

        if (isAnyStrictMode) {
            if (ShortsDetectionRules.isPackageInstaller(activePackage)) {
                if (isHideHomeActive) bounceBackToActiveFocusScreen() else performHomeDebounced()
                return
            }
            if (ShortsDetectionRules.isSettingsPackage(activePackage, rules) && isGemVaultVisibleInSettings(rules)) {
                performBackDebounced()
                return
            }
        } else if (isUninstallProtected) {
            if (ShortsDetectionRules.isPackageInstaller(activePackage) &&
                isGemVaultVisibleInPackage(activePackage)
            ) {
                performHomeDebounced()
                return
            }
            if (ShortsDetectionRules.isSettingsPackage(activePackage, rules) &&
                isGemVaultTamperSettingsVisible(rules)
            ) {
                performBackDebounced()
                return
            }
        }

        if (isLauncherPackage(activePackage)) {
            if (showingPart4OverlayPackage != null || AppBlockerInterceptor.isOverlayShowing()) {
                showingPart4OverlayPackage = null
                AppBlockerInterceptor.dismissOverlay(applicationContext)
            }
            return
        }

        // While credential-encrypted storage is locked (Direct Boot), only DE-backed protections apply.
        if (!isUnlocked) {
            return
        }

        // 3. Whole-App Blocking FIRST (Detox Strict, Focus Session, Active Schedule, Daily App Limit)
        val activeFocus = coordinator.getActiveFocusState()
        val nowLocal = LocalDateTime.now()
        val activeScheduleBlockedPackages = if (snapshot.isInitialized) {
            buildSet {
                for (schedule in snapshot.schedules) {
                    if (isScheduleWindowActiveNow(schedule, nowLocal)) {
                        val pkgs = snapshot.scheduleBlockedPackagesById[schedule.id]
                            ?: BlockerEngineCoordinator.parseBlockedPackagesJson(schedule.blockedPackagesJson)
                        addAll(pkgs)
                    }
                }
            }
        } else {
            emptySet()
        }

        if ((isYtDetoxStrict && activePackage in rules.youtubePackages) ||
            (isIgDetoxStrict && activePackage in rules.instagramPackages)
        ) {
            AppBlockerInterceptor.enforceWholeAppHardBlock(
                context = applicationContext,
                packageName = activePackage,
                isFocusModeBlock = true
            )
            performHomeDebounced()
            return
        }

        val isAlwaysAllowedPkg = AppCategoryClassifier.isAlwaysAllowed(
            activePackage,
            snapshot.categoriesByPackage[activePackage]
        )
        if (FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = activeFocus,
                packageName = activePackage,
                isAlwaysAllowed = isAlwaysAllowedPkg,
                rules = rules
            )
        ) {
            AppBlockerInterceptor.enforceWholeAppHardBlock(
                context = applicationContext,
                packageName = activePackage,
                isFocusModeBlock = true
            )
            return
        }

        if (activePackage in activeScheduleBlockedPackages) {
            val appName = resolveAppDisplayName(applicationContext, activePackage)
            AppBlockerInterceptor.enforceWholeAppHardBlock(
                context = applicationContext,
                packageName = activePackage,
                appName = appName,
                isFocusModeBlock = true,
                titleOverride = "$appName is blocked by schedule",
                subtitleOverride = "Active focus schedule in progress"
            )
            return
        }

        val dailyLimit = snapshot.appLimitsByPackage[activePackage]
        if (dailyLimit != null && dailyLimit.isEnabled &&
            AppBlockerInterceptor.isDailyLimitExhausted(applicationContext, activePackage, dailyLimit)
        ) {
            AppBlockerInterceptor.enforceWholeAppHardBlock(
                context = applicationContext,
                packageName = activePackage,
                isFocusModeBlock = false,
                emergencyUsesRemaining = AppBlockerInterceptor.remainingEmergencyUsesForLimit(
                    applicationContext,
                    activePackage,
                    dailyLimit
                )
            )
            return
        }

        // 4. Platform Short-Form Blocking & YouTube Study Mode
        // 4a. YouTube Shorts & Study Mode
        if (activePackage in rules.youtubePackages) {
            val ytShortRule = snapshot.shortFormRules[ShortFormPlatform.YT_SHORTS]
            val studyModeEnabled = coordinator.isYouTubeStudyModeActive()
            val blockYtShorts = ytState.isActive || (ytShortRule?.isEnabled == true) || studyModeEnabled

            if (blockYtShorts && scanPackageWindowsWithBounds(activePackage) { node, winBounds ->
                    matchesNodeTree(node, 0, winBounds) { viewId, desc, text, selected, bounds, wb ->
                        ShortsDetectionRules.matchesShortsNode(viewId, desc, text, selected, bounds, wb, rules)
                    }
                }
            ) {
                val effectiveMode = if (ytState.isActive || studyModeEnabled) {
                    ShortFormBlockMode.STRICT_BLOCK
                } else {
                    ytShortRule?.blockMode ?: ShortFormBlockMode.STRICT_BLOCK
                }
                val isStudyModeSoftShortBlock = studyModeEnabled && !isYtDetoxStrict
                if (isStudyModeSoftShortBlock) {
                    YouTubeStudyModeEngine.resetWatchSession()
                }
                handleShortFormHit(
                    platform = ShortFormPlatform.YT_SHORTS,
                    targetPackage = activePackage,
                    mode = effectiveMode,
                    isVerticalScroll = isVerticalScroll,
                    rules = rules,
                    pauseMediaOnBack = isStudyModeSoftShortBlock
                )
                return
            } else {
                handleShortFormNonMatch(ShortFormPlatform.YT_SHORTS, currentElapsed)
            }

            if (studyModeEnabled) {
                val analysis = inspectYouTubeStudyAcrossWindows(activePackage, rules)
                if (analysis != null) {
                    when (val decision = YouTubeStudyModeEngine.evaluateScreen(
                        analysis = analysis,
                        studyModeEnabled = true,
                        blockHomeFeed = snapshot.prefs.youtubeBlockHomeFeed,
                        whitelistedNormalizedKeys = snapshot.ytWhitelistedKeys,
                        nowElapsedMs = currentElapsed
                    )) {
                        is YouTubeStudyDecision.BlockedNonStudyChannel -> {
                            val surfaceKey = YouTubeStudyModeEngine.surfaceKeyFor(activePackage, decision)
                            val graceLeftMs = AppBlockerInterceptor.remainingStudySoftBackGraceMs(
                                surfaceKey = surfaceKey,
                                nowElapsedMs = currentElapsed
                            )
                            if (graceLeftMs > 0L) {
                                if (showingPart4OverlayPackage == activePackage) {
                                    showingPart4OverlayPackage = null
                                }
                                scheduleSoftBackRecheck(activePackage, graceLeftMs)
                                return
                            }
                            if (lastPausedStudySurfaceKey != surfaceKey) {
                                lastPausedStudySurfaceKey = surfaceKey
                                BlockOverlayController.pauseMediaPlayback(applicationContext)
                            }
                            showingPart4OverlayPackage = activePackage
                            AppBlockerInterceptor.showCustomCalmHardBlock(
                                context = applicationContext,
                                packageName = activePackage,
                                appName = "YouTube",
                                titleOverride = "YouTube is blocked during focus",
                                subtitleOverride = "\"${decision.channelName}\" is not in Approved Study Channels",
                                showYouTubeStudyPrompt = true,
                                softBackExit = !isYtDetoxStrict,
                                softBackSurfaceKey = surfaceKey,
                                softBackPauseMedia = true,
                                stayActionLabel = if (!isYtDetoxStrict) "Go Back" else null
                            )
                            return
                        }
                        YouTubeStudyDecision.BlockedHomeFeed -> {
                            val surfaceKey = YouTubeStudyModeEngine.surfaceKeyFor(activePackage, decision)
                            val graceLeftMs = AppBlockerInterceptor.remainingStudySoftBackGraceMs(
                                surfaceKey = surfaceKey,
                                nowElapsedMs = currentElapsed
                            )
                            if (graceLeftMs > 0L) {
                                if (showingPart4OverlayPackage == activePackage) {
                                    showingPart4OverlayPackage = null
                                }
                                scheduleSoftBackRecheck(activePackage, graceLeftMs)
                                return
                            }
                            lastPausedStudySurfaceKey = null
                            showingPart4OverlayPackage = activePackage
                            AppBlockerInterceptor.showCustomCalmHardBlock(
                                context = applicationContext,
                                packageName = activePackage,
                                appName = "YouTube",
                                titleOverride = "YouTube Home feed is blocked",
                                subtitleOverride = "Use Search or watch an Approved Study Channel",
                                showYouTubeStudyPrompt = true,
                                softBackExit = !isYtDetoxStrict,
                                softBackSurfaceKey = surfaceKey,
                                softBackPauseMedia = false,
                                stayActionLabel = if (!isYtDetoxStrict) "Go Back" else null
                            )
                            return
                        }
                        YouTubeStudyDecision.Allowed -> {
                            cancelSoftBackRecheck()
                            lastPausedStudySurfaceKey = null
                            AppBlockerInterceptor.resetStudySoftBackState()
                            if (showingPart4OverlayPackage == activePackage) {
                                showingPart4OverlayPackage = null
                                AppBlockerInterceptor.dismissOverlay(applicationContext)
                            }
                        }
                    }
                } else {
                    cancelSoftBackRecheck()
                    lastPausedStudySurfaceKey = null
                    YouTubeStudyModeEngine.resetWatchSession()
                    if (showingPart4OverlayPackage == activePackage) {
                        showingPart4OverlayPackage = null
                        AppBlockerInterceptor.dismissOverlay(applicationContext)
                    }
                }
            } else {
                cancelSoftBackRecheck()
                lastPausedStudySurfaceKey = null
                YouTubeStudyModeEngine.resetWatchSession()
                AppBlockerInterceptor.resetStudySoftBackState()
                if (showingPart4OverlayPackage == activePackage) {
                    showingPart4OverlayPackage = null
                    AppBlockerInterceptor.dismissOverlay(applicationContext)
                }
            }
        }

        // 4b. Instagram Reels (Regular + Lite; Stories `reel_viewer_root` safely excluded)
        if (activePackage in rules.instagramPackages) {
            val igRule = snapshot.shortFormRules[ShortFormPlatform.IG_REELS]
            if ((igState.isActive || igRule?.isEnabled == true) &&
                scanPackageWindowsWithBounds(activePackage) { node, winBounds ->
                    matchesNodeTree(node, 0, winBounds) { viewId, desc, text, selected, bounds, wb ->
                        ShortsDetectionRules.matchesReelsNode(viewId, desc, text, selected, bounds, wb, rules)
                    }
                }
            ) {
                val mode = if (igState.isActive) ShortFormBlockMode.STRICT_BLOCK else igRule?.blockMode ?: ShortFormBlockMode.STRICT_BLOCK
                handleShortFormHit(ShortFormPlatform.IG_REELS, activePackage, mode, isVerticalScroll, rules)
                return
            } else {
                handleShortFormNonMatch(ShortFormPlatform.IG_REELS, currentElapsed)
            }
        }

        // 4c. Facebook Reels (Regular + Lite)
        if (activePackage in rules.facebookPackages) {
            val fbRule = snapshot.shortFormRules[ShortFormPlatform.FB_REELS]
            if (fbRule?.isEnabled == true &&
                scanPackageWindowsWithBounds(activePackage) { node, winBounds ->
                    matchesNodeTree(node, 0, winBounds) { viewId, desc, text, selected, bounds, wb ->
                        ShortsDetectionRules.matchesFacebookReelsNode(viewId, desc, text, selected, bounds, wb, rules)
                    }
                }
            ) {
                handleShortFormHit(ShortFormPlatform.FB_REELS, activePackage, fbRule.blockMode, isVerticalScroll, rules)
                return
            } else {
                handleShortFormNonMatch(ShortFormPlatform.FB_REELS, currentElapsed)
            }
        }

        // 4d. Snapchat Spotlight
        if (activePackage in rules.snapchatPackages) {
            val snapRule = snapshot.shortFormRules[ShortFormPlatform.SNAP_SPOTLIGHT]
            if (snapRule?.isEnabled == true &&
                scanPackageWindowsWithBounds(activePackage) { node, winBounds ->
                    matchesNodeTree(node, 0, winBounds) { viewId, desc, text, selected, bounds, wb ->
                        ShortsDetectionRules.matchesSnapchatSpotlightNode(viewId, desc, text, selected, bounds, wb, rules)
                    }
                }
            ) {
                handleShortFormHit(ShortFormPlatform.SNAP_SPOTLIGHT, activePackage, snapRule.blockMode, isVerticalScroll, rules)
                return
            } else {
                handleShortFormNonMatch(ShortFormPlatform.SNAP_SPOTLIGHT, currentElapsed)
            }
        }

        // 5. Multi-Browser Website Blocker & Web-Mirror Anti-Bypass (scans ALL visible browser windows)
        if (activePackage in rules.browserUrlBarIds.keys) {
            val activeShortFormPlatforms = buildSet {
                if (ytState.isActive ||
                    coordinator.isYouTubeStudyModeActive() ||
                    snapshot.shortFormRules[ShortFormPlatform.YT_SHORTS]?.isEnabled == true
                ) {
                    add(ShortFormPlatform.YT_SHORTS)
                }
                if (igState.isActive ||
                    snapshot.shortFormRules[ShortFormPlatform.IG_REELS]?.isEnabled == true
                ) {
                    add(ShortFormPlatform.IG_REELS)
                }
                if (snapshot.shortFormRules[ShortFormPlatform.FB_REELS]?.isEnabled == true) {
                    add(ShortFormPlatform.FB_REELS)
                }
                if (snapshot.shortFormRules[ShortFormPlatform.SNAP_SPOTLIGHT]?.isEnabled == true) {
                    add(ShortFormPlatform.SNAP_SPOTLIGHT)
                }
            }

            val blockedMirrorPackages = computeBlockedMirrorPackages(
                activeFocus = activeFocus,
                activeScheduleBlockedPackages = activeScheduleBlockedPackages,
                snapshot = snapshot,
                isYtDetoxStrict = isYtDetoxStrict,
                isIgDetoxStrict = isIgDetoxStrict,
                rules = rules
            )

            val shouldInspectBrowser = activeShortFormPlatforms.isNotEmpty() ||
                snapshot.prefs.blockWebsitesEnabled ||
                snapshot.prefs.adultContentFilterEnabled ||
                snapshot.prefs.browserStudyModeEnabled ||
                blockedMirrorPackages.isNotEmpty()

            if (shouldInspectBrowser) {
                val extractedUrl = extractBrowserUrlAcrossWindows(activePackage, rules)
                if (extractedUrl != null) {
                    val decision = BrowserBlockerEngine.evaluateUrl(
                        rawUrl = extractedUrl,
                        activeShortFormPlatforms = activeShortFormPlatforms,
                        blockWebsitesEnabled = snapshot.prefs.blockWebsitesEnabled,
                        browserStudyModeEnabled = snapshot.prefs.browserStudyModeEnabled,
                        adultFilterEnabled = snapshot.prefs.adultContentFilterEnabled,
                        rules = snapshot.websiteRules,
                        blockedMirrorPackages = blockedMirrorPackages
                    )
                    if (decision is BrowserBlockDecision.Blocked) {
                        val (title, subtitle) = when (decision.reason) {
                            BrowserBlockReason.APP_WEB_MIRROR ->
                                "${decision.displayDomain} is blocked" to "Web access blocked while the app is restricted"
                            BrowserBlockReason.WEB_SHORT_FORM ->
                                "Web Shorts blocked" to "${decision.displayDomain} short-form feed is blocked"
                            BrowserBlockReason.ADULT_CONTENT ->
                                "Adult site blocked" to "Blocked by GemVault Adult Content Filter"
                            BrowserBlockReason.CUSTOM_BLOCKED_SITE ->
                                "${decision.displayDomain} is blocked" to "Blocked by your Website Blocklist"
                            BrowserBlockReason.NOT_IN_STUDY_WHITELIST ->
                                "${decision.displayDomain} is blocked" to "Browser Study Mode allows only whitelisted sites"
                        }
                        showingPart4OverlayPackage = activePackage
                        AppBlockerInterceptor.showCustomCalmHardBlock(
                            context = applicationContext,
                            packageName = activePackage,
                            appName = decision.displayDomain,
                            titleOverride = title,
                            subtitleOverride = subtitle,
                            showYouTubeStudyPrompt = false
                        )
                        return
                    }
                    if (showingPart4OverlayPackage == activePackage) {
                        showingPart4OverlayPackage = null
                        AppBlockerInterceptor.dismissOverlay(applicationContext)
                    }
                }
            } else if (showingPart4OverlayPackage == activePackage) {
                showingPart4OverlayPackage = null
                AppBlockerInterceptor.dismissOverlay(applicationContext)
            }
        }

        // 6. Mindful Pause & foreground tracking / cleanup for non-blocked apps
        if (showingPart4OverlayPackage != activePackage) {
            AppBlockerInterceptor.onForegroundPackage(applicationContext, activePackage)
        }
    }

    private fun handleShortFormHit(
        platform: ShortFormPlatform,
        targetPackage: String,
        mode: ShortFormBlockMode,
        isVerticalScroll: Boolean,
        rules: ExternalDetectionRules,
        pauseMediaOnBack: Boolean = false
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (mode == ShortFormBlockMode.PATTERN_BREAK) {
            val signature = readShortFormSignature(targetPackage)
            val pbDecision = patternBreakTracker.onShortFormFrame(
                platform = platform,
                signature = signature,
                isVerticalScrollEvent = isVerticalScroll,
                nowElapsedMs = nowElapsed
            )
            if (pbDecision == PatternBreakDecision.ALLOW_FIRST_VIDEO) {
                return
            }
            // Show brief pattern-break prompt right after exiting the swiped next video.
            if (pauseMediaOnBack) {
                BlockOverlayController.pauseMediaPlayback(applicationContext)
            }
            performGlobalAction(GLOBAL_ACTION_BACK)
            TransientShieldOverlay.showFullScreenShield(
                context = applicationContext,
                title = "Pattern-Break pause",
                subtitle = "1st ${platform.displayName} allowed • Avoid the endless scroll loop",
                durationMs = 1_500L,
                shieldKey = "$targetPackage:${platform.name}:PATTERN_BREAK"
            )
            return
        }

        val decision = antiTripleTap.onShortsDetected(platform, nowElapsed)
        executeEscalationDecision(platform, targetPackage, decision, rules, pauseMediaOnBack)
    }

    private fun executeEscalationDecision(
        platform: ShortFormPlatform,
        targetPackage: String,
        decision: com.example.gemvault.blocker.EscalationDecision,
        rules: ExternalDetectionRules,
        pauseMediaOnBack: Boolean = false
    ) {
        when (decision.action) {
            EscalationAction.DO_NOTHING -> Unit
            EscalationAction.DISPATCH_BACK_AND_SCHEDULE_CHECK -> {
                if (pauseMediaOnBack) {
                    BlockOverlayController.pauseMediaPlayback(applicationContext)
                }
                performGlobalAction(GLOBAL_ACTION_BACK)
                scheduleVerificationCheck(
                    platform,
                    targetPackage,
                    decision.verificationDelayMs,
                    rules,
                    pauseMediaOnBack
                )
            }
            EscalationAction.ESCALATE_SHIELD_AND_HOME -> {
                if (pauseMediaOnBack) {
                    BlockOverlayController.pauseMediaPlayback(applicationContext)
                }
                TransientShieldOverlay.showFullScreenShield(
                    context = applicationContext,
                    title = "${platform.displayName} blocked",
                    subtitle = "Returning you to safety",
                    durationMs = decision.shieldDurationMs,
                    shieldKey = "$targetPackage:${platform.name}:ESCALATE"
                )
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        }
    }

    private fun scheduleVerificationCheck(
        platform: ShortFormPlatform,
        targetPackage: String,
        delayMs: Long,
        rules: ExternalDetectionRules,
        pauseMediaOnBack: Boolean = false
    ) {
        verificationRunnables.remove(platform)?.let { workerHandler.removeCallbacks(it) }
        val runnable = Runnable {
            verificationRunnables.remove(platform)
            val stillInside = scanPackageWindowsWithBounds(targetPackage) { node, winBounds ->
                matchesNodeTree(node, 0, winBounds) { viewId, desc, text, selected, nodeBounds, wb ->
                    matchesPlatformRule(platform, viewId, desc, text, selected, nodeBounds, wb, rules)
                }
            }

            val nextDecision = antiTripleTap.onVerificationCheck(
                platform = platform,
                stillDetected = stillInside,
                nowElapsedMs = SystemClock.elapsedRealtime()
            )
            executeEscalationDecision(platform, targetPackage, nextDecision, rules, pauseMediaOnBack)
        }
        verificationRunnables[platform] = runnable
        workerHandler.postDelayed(runnable, delayMs)
    }

    private fun matchesPlatformRule(
        platform: ShortFormPlatform,
        viewId: String,
        desc: String,
        text: String,
        selected: Boolean,
        nodeBounds: RectBounds?,
        windowBounds: RectBounds?,
        rules: ExternalDetectionRules
    ): Boolean = when (platform) {
        ShortFormPlatform.YT_SHORTS ->
            ShortsDetectionRules.matchesShortsNode(viewId, desc, text, selected, nodeBounds, windowBounds, rules)
        ShortFormPlatform.IG_REELS ->
            ShortsDetectionRules.matchesReelsNode(viewId, desc, text, selected, nodeBounds, windowBounds, rules)
        ShortFormPlatform.FB_REELS ->
            ShortsDetectionRules.matchesFacebookReelsNode(viewId, desc, text, selected, nodeBounds, windowBounds, rules)
        ShortFormPlatform.SNAP_SPOTLIGHT ->
            ShortsDetectionRules.matchesSnapchatSpotlightNode(viewId, desc, text, selected, nodeBounds, windowBounds, rules)
    }

    private fun readShortFormSignature(targetPackage: String): String {
        val root = rootInActiveWindow ?: return ""
        return try {
            if (root.packageName?.toString() != targetPackage) return ""
            val sb = StringBuilder()
            collectSignatureText(root, 0, sb)
            if (sb.isEmpty()) "" else "$targetPackage:${sb.toString().hashCode()}"
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun collectSignatureText(node: AccessibilityNodeInfo, depth: Int, out: StringBuilder) {
        if (depth > 12 || out.length >= 160) return
        val txt = node.text?.toString()?.trim().orEmpty()
        if (txt.length in 3..80 && !isVolatileCounterOrTimer(txt)) {
            out.append(txt).append('|')
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectSignatureText(child, depth + 1, out)
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
        }
    }

    private fun isVolatileCounterOrTimer(txt: String): Boolean {
        if (VOLATILE_TIME_OR_COUNT_REGEX.matches(txt)) return true
        return false
    }

    private fun patternBreakForPackage(pkg: String): ShortFormPlatform? = when (pkg) {
        ShortsDetectionRules.YOUTUBE_PACKAGE -> ShortFormPlatform.YT_SHORTS
        ShortsDetectionRules.INSTAGRAM_PACKAGE,
        ShortsDetectionRules.INSTAGRAM_LITE_PACKAGE -> ShortFormPlatform.IG_REELS
        ShortsDetectionRules.FACEBOOK_PACKAGE,
        ShortsDetectionRules.FACEBOOK_LITE_PACKAGE -> ShortFormPlatform.FB_REELS
        ShortsDetectionRules.SNAPCHAT_PACKAGE -> ShortFormPlatform.SNAP_SPOTLIGHT
        else -> null
    }

    private fun isLauncherPackage(packageName: String): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - launcherCacheTimestampMs > 60_000L || cachedLauncherPackages.isEmpty()) {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = runCatching {
                packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                    .mapNotNull { it.activityInfo?.packageName }
                    .toSet()
            }.getOrDefault(emptySet())
            if (resolved.isNotEmpty()) {
                cachedLauncherPackages = resolved
            }
            launcherCacheTimestampMs = now
        }
        packageName in cachedLauncherPackages
    }

    private fun computeBlockedMirrorPackages(
        activeFocus: FocusRuntimeState?,
        activeScheduleBlockedPackages: Set<String>,
        snapshot: BlockerRulesSnapshot,
        isYtDetoxStrict: Boolean,
        isIgDetoxStrict: Boolean,
        rules: ExternalDetectionRules
    ): Set<String> = buildSet {
        for (pkg in BrowserBlockerEngine.WEB_MIRROR_DOMAINS_BY_PACKAGE.keys) {
            val isAlwaysAllowed = AppCategoryClassifier.isAlwaysAllowed(
                pkg,
                snapshot.categoriesByPackage[pkg]
            )
            val blockedByFocus = FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                runtime = activeFocus,
                packageName = pkg,
                isAlwaysAllowed = isAlwaysAllowed,
                rules = rules
            )
            val blockedBySchedule = pkg in activeScheduleBlockedPackages
            val blockedByDetox = (isYtDetoxStrict && pkg in rules.youtubePackages) ||
                (isIgDetoxStrict && pkg in rules.instagramPackages)
            val limit = snapshot.appLimitsByPackage[pkg]
            val blockedByLimit = limit != null && limit.isEnabled &&
                AppBlockerInterceptor.isDailyLimitExhausted(applicationContext, pkg, limit)
            if (blockedByFocus || blockedBySchedule || blockedByDetox || blockedByLimit) {
                add(pkg)
            }
        }
    }

    private fun extractBrowserUrlAcrossWindows(
        targetPackage: String,
        rules: ExternalDetectionRules
    ): String? {
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            val url = try {
                if (rootNode.packageName?.toString() == targetPackage) {
                    BrowserBlockerEngine.extractBrowserUrl(rootNode, targetPackage, rules)
                } else {
                    null
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
            if (url != null) return url
        }
        val activeRoot = rootInActiveWindow ?: return null
        return try {
            if (activeRoot.packageName?.toString() == targetPackage) {
                BrowserBlockerEngine.extractBrowserUrl(activeRoot, targetPackage, rules)
            } else {
                null
            }
        } finally {
            @Suppress("DEPRECATION")
            activeRoot.recycle()
        }
    }

    private fun inspectYouTubeStudyAcrossWindows(
        targetPackage: String,
        rules: ExternalDetectionRules
    ): YouTubeScreenAnalysis? {
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        val rect = Rect()
        val windowAnalyses = ArrayList<Pair<Long, YouTubeScreenAnalysis>>(windowsList.size)
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            val analysis = try {
                if (rootNode.packageName?.toString() == targetPackage) {
                    YouTubeStudyModeEngine.inspectYouTubeTree(rootNode, rules)
                } else {
                    null
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
            if (analysis != null) {
                window.getBoundsInScreen(rect)
                val area = rect.width().toLong().coerceAtLeast(0L) * rect.height().toLong().coerceAtLeast(0L)
                windowAnalyses.add(area to analysis)
            }
        }
        if (windowAnalyses.isNotEmpty()) {
            val primary = windowAnalyses.maxBy { it.first }.second
            return YouTubeScreenAnalysis(
                isWatchPage = windowAnalyses.any { it.second.isWatchPage },
                isHomeTabSelected = primary.isHomeTabSelected || windowAnalyses.any { it.second.isHomeTabSelected },
                isSearchActive = windowAnalyses.any { it.second.isSearchActive },
                detectedChannelName = primary.detectedChannelName
                    ?: windowAnalyses.firstNotNullOfOrNull { it.second.detectedChannelName }
            )
        }
        val activeRoot = rootInActiveWindow ?: return null
        return try {
            if (activeRoot.packageName?.toString() == targetPackage) {
                YouTubeStudyModeEngine.inspectYouTubeTree(activeRoot, rules)
            } else {
                null
            }
        } finally {
            @Suppress("DEPRECATION")
            activeRoot.recycle()
        }
    }

    private fun isNoisePackage(packageName: String): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == applicationContext.packageName) return true
        if (packageName in NOISE_SYSTEM_PACKAGES) return true
        if (packageName in getImePackages()) return true
        return false
    }

    private fun getImePackages(): Set<String> = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - imeCacheTimestampMs > 60_000L || cachedImePackages.isEmpty()) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            val resolved = runCatching {
                imm?.enabledInputMethodList?.mapNotNull { it.packageName }?.toSet().orEmpty()
            }.getOrDefault(emptySet())
            cachedImePackages = resolved
            imeCacheTimestampMs = now
        }
        cachedImePackages
    }

    private fun resolveForegroundApplicationPackage(
        eventPackageName: String?,
        windowsChanged: Boolean
    ): String? {
        if (!windowsChanged && !eventPackageName.isNullOrBlank() && !isNoisePackage(eventPackageName)) {
            return eventPackageName
        }
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        var fallbackPkg: String? = null
        for (window in windowsList) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = try {
                root.packageName?.toString().orEmpty()
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
            if (pkg.isBlank()) continue
            if (pkg == applicationContext.packageName && (window.isActive || window.isFocused)) {
                return null
            }
            if (isNoisePackage(pkg)) continue
            if (window.isActive || window.isFocused) return pkg
            if (fallbackPkg == null) fallbackPkg = pkg
        }
        if (fallbackPkg != null) return fallbackPkg
        if (!eventPackageName.isNullOrBlank() && !isNoisePackage(eventPackageName)) {
            return eventPackageName
        }
        return getActiveWindowPackageName()?.takeIf { !isNoisePackage(it) }
    }

    private fun returnToFocusOrHome() {
        if (coordinator.getActiveFocusState() != null) {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(BlockOverlayController.EXTRA_OPEN_TAB, "focus")
            }
            val launched = runCatching { startActivity(intent) }.isSuccess
            if (!launched) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun bounceBackToActiveFocusScreen() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHomeBounceTime < HOME_DEBOUNCE_MS) return
        lastHomeBounceTime = now
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra(com.example.gemvault.overlay.BlockOverlayController.EXTRA_OPEN_TAB, "focus")
        }
        runCatching { startActivity(intent) }
    }

    private fun performBackDebounced() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackPressTime >= BACK_DEBOUNCE_MS) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            lastBackPressTime = now
        }
    }

    private fun performHomeDebounced() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHomePressTime >= HOME_DEBOUNCE_MS) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            lastHomePressTime = now
        }
    }

    private fun getActiveWindowPackageName(): String? {
        val root = rootInActiveWindow ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun isGemVaultVisibleInPackage(targetPackage: String): Boolean {
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            val rect = Rect()
            window.getBoundsInScreen(rect)
            val winBounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
            val found = try {
                val pkg = rootNode.packageName?.toString().orEmpty()
                if (pkg == targetPackage) {
                    matchesNodeTree(rootNode, 0, winBounds) { _, contentDesc, text, _, _, _ ->
                        text.lowercase(Locale.ROOT).contains(APP_NAME_LOWER) ||
                            contentDesc.lowercase(Locale.ROOT).contains(APP_NAME_LOWER)
                    }
                } else {
                    false
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
            if (found) return true
        }
        val activeRoot = rootInActiveWindow ?: return false
        return try {
            if (activeRoot.packageName?.toString() != targetPackage) return false
            val rect = Rect()
            activeRoot.getBoundsInScreen(rect)
            val winBounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
            matchesNodeTree(activeRoot, 0, winBounds) { _, contentDesc, text, _, _, _ ->
                text.lowercase(Locale.ROOT).contains(APP_NAME_LOWER) ||
                    contentDesc.lowercase(Locale.ROOT).contains(APP_NAME_LOWER)
            }
        } finally {
            @Suppress("DEPRECATION")
            activeRoot.recycle()
        }
    }

    private fun isGemVaultTamperSettingsVisible(rules: ExternalDetectionRules): Boolean {
        val collectedTexts = ArrayList<String>(48)
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            try {
                val pkg = rootNode.packageName?.toString().orEmpty()
                if (ShortsDetectionRules.isSettingsPackage(pkg, rules)) {
                    collectNodeTexts(rootNode, 0, collectedTexts)
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
        }
        if (collectedTexts.isEmpty()) {
            val activeRoot = rootInActiveWindow
            if (activeRoot != null) {
                try {
                    val pkg = activeRoot.packageName?.toString().orEmpty()
                    if (ShortsDetectionRules.isSettingsPackage(pkg, rules)) {
                        collectNodeTexts(activeRoot, 0, collectedTexts)
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    activeRoot.recycle()
                }
            }
        }
        return ShortsDetectionRules.isSettingsTamperScreen(collectedTexts)
    }

    private fun collectNodeTexts(node: AccessibilityNodeInfo, depth: Int, out: MutableList<String>) {
        if (depth > MAX_TREE_DEPTH || out.size >= 160) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectNodeTexts(child, depth + 1, out)
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
        }
    }

    private fun isGemVaultVisibleInSettings(rules: ExternalDetectionRules): Boolean {
        val collectedTexts = ArrayList<String>(48)
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        var sawGemVault = false
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            val rect = Rect()
            window.getBoundsInScreen(rect)
            val winBounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
            try {
                val pkg = rootNode.packageName?.toString().orEmpty()
                if (ShortsDetectionRules.isSettingsPackage(pkg, rules)) {
                    collectNodeTexts(rootNode, 0, collectedTexts)
                    if (!sawGemVault && matchesNodeTree(rootNode, 0, winBounds) { _, contentDesc, text, _, _, _ ->
                            text.lowercase(Locale.ROOT).contains(APP_NAME_LOWER) ||
                                contentDesc.lowercase(Locale.ROOT).contains(APP_NAME_LOWER)
                        }
                    ) {
                        sawGemVault = true
                    }
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
        }
        if (collectedTexts.isEmpty() && !sawGemVault) {
            val activeRoot = rootInActiveWindow
            if (activeRoot != null) {
                try {
                    val rect = Rect()
                    activeRoot.getBoundsInScreen(rect)
                    val winBounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
                    collectNodeTexts(activeRoot, 0, collectedTexts)
                    sawGemVault = matchesNodeTree(activeRoot, 0, winBounds) { _, contentDesc, text, _, _, _ ->
                        text.lowercase(Locale.ROOT).contains(APP_NAME_LOWER) ||
                            contentDesc.lowercase(Locale.ROOT).contains(APP_NAME_LOWER)
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    activeRoot.recycle()
                }
            }
        }
        if (ShortsDetectionRules.isDeviceAdminActivationScreen(collectedTexts)) {
            return false
        }
        return sawGemVault
    }

    private fun scanPackageWindowsWithBounds(
        targetPackage: String,
        predicate: (AccessibilityNodeInfo, RectBounds) -> Boolean
    ): Boolean {
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        val rect = Rect()
        for (window in windowsList) {
            val rootNode = runCatching { window.root }.getOrNull() ?: continue
            window.getBoundsInScreen(rect)
            val winBounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
            val detected = try {
                if (rootNode.packageName?.toString() == targetPackage) {
                    predicate(rootNode, winBounds)
                } else {
                    false
                }
            } finally {
                @Suppress("DEPRECATION")
                rootNode.recycle()
            }
            if (detected) return true
        }
        val activeRoot = rootInActiveWindow ?: return false
        return try {
            if (activeRoot.packageName?.toString() == targetPackage) {
                activeRoot.getBoundsInScreen(rect)
                predicate(activeRoot, RectBounds(rect.left, rect.top, rect.right, rect.bottom))
            } else {
                false
            }
        } finally {
            @Suppress("DEPRECATION")
            activeRoot.recycle()
        }
    }

    private fun matchesNodeTree(
        node: AccessibilityNodeInfo,
        depth: Int,
        windowBounds: RectBounds,
        matcher: (
            viewId: String,
            contentDesc: String,
            text: String,
            isSelected: Boolean,
            nodeBounds: RectBounds,
            windowBounds: RectBounds
        ) -> Boolean
    ): Boolean {
        if (depth > MAX_TREE_DEPTH) return false

        val viewId = node.viewIdResourceName.orEmpty()
        val contentDesc = node.contentDescription?.toString().orEmpty()
        val text = node.text?.toString().orEmpty()
        val nodeRect = Rect()
        node.getBoundsInScreen(nodeRect)
        val nodeBounds = RectBounds(nodeRect.left, nodeRect.top, nodeRect.right, nodeRect.bottom)

        if (matcher(viewId, contentDesc, text, node.isSelected, nodeBounds, windowBounds)) {
            return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val matched = try {
                matchesNodeTree(child, depth + 1, windowBounds, matcher)
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
            if (matched) return true
        }
        return false
    }

    companion object {
        private const val BACK_DEBOUNCE_MS = 700L
        private const val HOME_DEBOUNCE_MS = 500L
        private const val PIP_SHIELD_DURATION_MS = 4_000L
        private const val COALESCE_WINDOW_MS = 200L
        private const val NON_DEEP_LIMIT_RECHECK_MS = 2_500L
        private const val MAX_TREE_DEPTH = 32
        private const val APP_NAME_LOWER = "gemvault"
        private val VOLATILE_TIME_OR_COUNT_REGEX =
            Regex("""^\d+(?:[.,:]\d+)*(?:\s*[kmbKMB])?(?:\s+(?:views?|likes?|comments?|watching))?$""")

        private val NOISE_SYSTEM_PACKAGES = setOf(
            "com.android.systemui",
            "android",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller"
        )

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        fun isServiceActive(): Boolean = AccessibilityOverlayBridge.getService() != null

        fun requestSelfDisable(): Boolean {
            val service = AccessibilityOverlayBridge.getService() ?: return false
            service.disableSelf()
            return true
        }
    }
}
