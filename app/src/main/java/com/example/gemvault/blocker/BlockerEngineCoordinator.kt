package com.example.gemvault.blocker

import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import com.example.gemvault.DetoxTimerManager
import com.example.gemvault.ExternalDetectionRules
import com.example.gemvault.data.local.DirectBootLockMath
import com.example.gemvault.data.local.DirectBootLockSnapshot
import com.example.gemvault.data.local.DirectBootLockStore
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.entity.ScheduleEntity
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.StrictLockStateEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.overlay.AppBlockerInterceptor
import com.example.gemvault.ui.common.isScheduleWindowActiveNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class BlockerRulesSnapshot(
    val isInitialized: Boolean = false,
    val prefs: UserPreferences = UserPreferences(),
    val shortFormRules: Map<ShortFormPlatform, ShortFormRuleEntity> = emptyMap(),
    val ytWhitelistedKeys: Set<String> = emptySet(),
    val websiteRules: List<WebsiteRuleEntity> = emptyList(),
    val appLimitsByPackage: Map<String, AppLimitEntity> = emptyMap(),
    val categoriesByPackage: Map<String, AppCategoryEntity> = emptyMap(),
    val strictLocks: List<StrictLockStateEntity> = emptyList(),
    val schedules: List<ScheduleEntity> = emptyList(),
    val scheduleBlockedPackagesById: Map<Long, Set<String>> = emptyMap()
)

/**
 * Maintains an always-warm, non-blocking in-memory snapshot of Room blocking rules,
 * UserPreferences, and [ExternalDetectionRules] for low-latency evaluation inside
 * [com.example.gemvault.ShortsBlockerService].
 */
class BlockerEngineCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val db by lazy { GemVaultDatabase.getInstance(appContext) }
    private val prefsRepo by lazy { UserPreferencesRepository.create(appContext) }
    private val focusCoordinator = FocusEngineCoordinator.getInstance(appContext)
    private val isCollectingStarted = AtomicBoolean(false)

    @Volatile
    var externalRules: ExternalDetectionRules = ExternalDetectionRules.loadFromAssets(appContext)
        private set

    @Volatile
    var snapshot: BlockerRulesSnapshot = BlockerRulesSnapshot()
        private set

    init {
        startCollectingRules()
    }

    fun reloadExternalRulesFromAssets() {
        externalRules = ExternalDetectionRules.loadFromAssets(appContext)
    }

    private fun startCollectingRules() {
        val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            // Credential-encrypted Room/DataStore cannot open during Direct Boot before user unlock.
            return
        }
        focusCoordinator.ensureUnlockedRestored()
        if (!isCollectingStarted.compareAndSet(false, true)) {
            return
        }
        // Refresh OEM intent resolution after unlock; Direct Boot may initially return no handlers.
        reloadExternalRulesFromAssets()
        scope.launch {
            runCatching {
                val baseRulesFlow = combine(
                    prefsRepo.userPreferences,
                    db.shortFormRuleDao().observeAll(),
                    db.ytChannelWhitelistDao().observeAll(),
                    db.websiteRuleDao().observeAll(),
                    db.appLimitDao().observeAll()
                ) { prefs, shortRules, ytWhitelist, websiteRules, appLimits ->
                    PartialRules(
                        prefs = prefs,
                        shortFormRules = shortRules.associateBy { it.platformKey },
                        ytWhitelistedKeys = ytWhitelist.mapNotNull { entry ->
                            YouTubeStudyModeEngine.normalizeChannelKey(entry.normalizedKey.ifBlank { entry.displayName })
                                .takeIf { it.isNotEmpty() }
                        }.toSet(),
                        websiteRules = websiteRules,
                        appLimitsByPackage = appLimits.associateBy { it.packageName }
                    )
                }

                combine(
                    baseRulesFlow,
                    db.appCategoryDao().observeAll(),
                    db.strictLockStateDao().observeAllActive(),
                    db.scheduleDao().observeAll()
                ) { partial, categories, strictLocks, schedules ->
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val nowWall = System.currentTimeMillis()
                    val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
                    val reconciledDirectBoot = DirectBootLockStore.reconcileAll(
                        appContext,
                        currentElapsedMs = nowElapsed,
                        nowWallMs = nowWall,
                        currentBootCount = bootCount
                    ).associateBy { it.lockId }

                    val activeLocks = ArrayList<StrictLockStateEntity>(strictLocks.size)
                    val expiredIds = ArrayList<String>()
                    for (entity in strictLocks) {
                        val dbSnap = reconciledDirectBoot[entity.lockId]
                        val candidateSnap = if (dbSnap != null &&
                            dbSnap.startWallMs == entity.startWallMs &&
                            dbSnap.bootCountAtStart >= entity.bootCountAtStart
                        ) {
                            dbSnap
                        } else {
                            entity.toDirectBootSnapshot()
                        }
                        if (DirectBootLockMath.reconcile(candidateSnap, nowElapsed, nowWall, bootCount).isActive) {
                            activeLocks.add(entity)
                        } else {
                            expiredIds.add(entity.lockId)
                        }
                    }

                    if (expiredIds.isNotEmpty()) {
                        scope.launch {
                            for (expiredId in expiredIds) {
                                runCatching { db.strictLockStateDao().deleteById(expiredId) }
                            }
                        }
                    }

                    DirectBootLockStore.replaceAllFromEntities(appContext, activeLocks, nowElapsed, nowWall)
                    BlockerRulesSnapshot(
                        isInitialized = true,
                        prefs = partial.prefs,
                        shortFormRules = partial.shortFormRules,
                        ytWhitelistedKeys = partial.ytWhitelistedKeys,
                        websiteRules = partial.websiteRules,
                        appLimitsByPackage = partial.appLimitsByPackage,
                        categoriesByPackage = categories.associateBy { it.packageName },
                        strictLocks = activeLocks,
                        schedules = schedules,
                        scheduleBlockedPackagesById = schedules.associate { schedule ->
                            schedule.id to parseBlockedPackagesJson(schedule.blockedPackagesJson)
                        }
                    )
                }.collect { updated ->
                    snapshot = updated
                }
            }.onFailure {
                isCollectingStarted.set(false)
            }
        }
    }

    fun ensureUnlockedRulesStarted() {
        // startCollectingRules performs the unlock check and CAS; an initialized snapshot must
        // not prevent restart after the collector's onFailure branch clears isCollectingStarted.
        startCollectingRules()
    }

    fun getActiveFocusState(): FocusRuntimeState? = focusCoordinator.runtimeState.value

    fun consumeFocusJustExpired(): Boolean = focusCoordinator.consumeFocusJustExpired()

    fun isAnyScheduleActiveNow(now: LocalDateTime = LocalDateTime.now()): Boolean =
        snapshot.schedules.any { isScheduleWindowActiveNow(it, now) }

    fun getActiveScheduleBlockedPackages(now: LocalDateTime = LocalDateTime.now()): Set<String> {
        val current = snapshot
        return resolveActiveScheduleBlockedPackages(
            schedules = current.schedules,
            now = now,
            parsedByScheduleId = current.scheduleBlockedPackagesById
        )
    }

    fun isPackageBlockedByActiveSchedule(
        packageName: String,
        now: LocalDateTime = LocalDateTime.now()
    ): Boolean = packageName in getActiveScheduleBlockedPackages(now)

    private fun StrictLockStateEntity.toDirectBootSnapshot(): DirectBootLockSnapshot =
        DirectBootLockSnapshot(
            lockId = lockId,
            sourceType = sourceType,
            sourceId = sourceId,
            startWallMs = startWallMs,
            startElapsedRealtimeMs = startElapsedRealtimeMs,
            lastKnownElapsedRealtimeMs = startElapsedRealtimeMs,
            lastKnownWallMs = startWallMs,
            durationMs = durationMs,
            bootCountAtStart = bootCountAtStart,
            accumulatedPreRebootMs = accumulatedPreRebootMs,
            hideHomeScreen = hideHomeScreen,
            blockSplitScreen = blockSplitScreen,
            blockFloatingWindow = blockFloatingWindow,
            uninstallProtected = uninstallProtected
        )

    private fun activeStrictLocks(): List<StrictLockStateEntity> {
        val currentLocks = snapshot.strictLocks
        if (currentLocks.isEmpty()) return emptyList()
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        val directBootById = DirectBootLockStore.loadAll(appContext).associateBy { it.lockId }
        val active = ArrayList<StrictLockStateEntity>(currentLocks.size)
        val expiredIds = ArrayList<String>()
        for (entity in currentLocks) {
            val dbSnap = directBootById[entity.lockId]
            val candidateSnap = if (dbSnap != null &&
                dbSnap.startWallMs == entity.startWallMs &&
                dbSnap.bootCountAtStart >= entity.bootCountAtStart
            ) {
                dbSnap
            } else {
                entity.toDirectBootSnapshot()
            }
            if (DirectBootLockMath.reconcile(candidateSnap, nowElapsed, nowWall, bootCount).isActive) {
                active.add(entity)
            } else {
                expiredIds.add(entity.lockId)
            }
        }
        if (expiredIds.isNotEmpty()) {
            scope.launch {
                for (expiredId in expiredIds) {
                    runCatching { db.strictLockStateDao().deleteById(expiredId) }
                }
            }
        }
        return active
    }

    fun isStrictModeActive(
        ytDetoxState: DetoxTimerManager.TimerState,
        igDetoxState: DetoxTimerManager.TimerState,
        storage: DetoxTimerManager.TimerStorage
    ): Boolean {
        val ytStrict = ytDetoxState.isActive &&
            DetoxTimerManager.isStrictModeEnabled(storage, DetoxTimerManager.Platform.YOUTUBE) &&
            !FocusEngineCoordinator.isFocusOwnedYoutubeDetox(appContext)
        val igStrict = igDetoxState.isActive &&
            DetoxTimerManager.isStrictModeEnabled(storage, DetoxTimerManager.Platform.INSTAGRAM)
        if (ytStrict || igStrict) return true

        val activeFocus = getActiveFocusState()
        if (activeFocus?.config?.ultraFocus?.strictMode == true) {
            return true
        }

        if (activeStrictLocks().any { it.blockSplitScreen || it.blockFloatingWindow }) return true

        val now = LocalDateTime.now()
        return snapshot.schedules.any {
            it.isStrict && isScheduleWindowActiveNow(it, now)
        }
    }

    fun isUninstallProtectedNow(
        ytDetoxStrict: Boolean,
        igDetoxStrict: Boolean
    ): Boolean {
        if (ytDetoxStrict || igDetoxStrict) return true
        if (snapshot.prefs.strictBlockUninstall) return true
        val activeFocus = getActiveFocusState()
        if (activeFocus?.config?.ultraFocus?.uninstallProtection == true ||
            activeFocus?.config?.ultraFocus?.strictMode == true
        ) {
            return true
        }
        return activeStrictLocks().any { it.uninstallProtected }
    }

    fun isSplitScreenBlockedNow(): Boolean {
        if (!snapshot.isInitialized) {
            return DirectBootLockStore.reconcileAll(appContext).any { it.blockSplitScreen } ||
                getActiveFocusState()?.config?.ultraFocus?.strictMode == true
        }
        if (snapshot.prefs.strictBlockSplitScreen) return true
        if (activeStrictLocks().any { it.blockSplitScreen }) return true
        return getActiveFocusState()?.config?.ultraFocus?.strictMode == true
    }

    fun isFloatingWindowBlockedNow(): Boolean {
        if (!snapshot.isInitialized) {
            return DirectBootLockStore.reconcileAll(appContext).any { it.blockFloatingWindow } ||
                getActiveFocusState()?.config?.ultraFocus?.strictMode == true
        }
        if (snapshot.prefs.strictBlockFloatingWindow) return true
        if (activeStrictLocks().any { it.blockFloatingWindow }) return true
        return getActiveFocusState()?.config?.ultraFocus?.strictMode == true
    }

    fun isYouTubeStudyModeActive(): Boolean {
        if (snapshot.prefs.youtubeStudyModeEnabled) return true
        return getActiveFocusState()?.config?.ultraFocus?.youtubeStudyMode == true
    }

    fun isHideHomeScreenActive(): Boolean {
        val activeFocus = getActiveFocusState()
        val locks = if (snapshot.isInitialized) {
            activeStrictLocks()
        } else {
            return (activeFocus != null && !activeFocus.isBreakActive && activeFocus.config.ultraFocus.blockHomeScreen) ||
                DirectBootLockStore.reconcileAll(appContext).any { it.hideHomeScreen }
        }
        if (activeFocus != null) {
            if (!activeFocus.isBreakActive && activeFocus.config.ultraFocus.blockHomeScreen) {
                return true
            }
            return locks.any { it.sourceType != "FOCUS_SESSION" && it.hideHomeScreen }
        }
        return locks.any { it.hideHomeScreen }
    }

    /**
     * Returns `true` when at least one active timer, schedule, app limit, short-form rule,
     * YouTube Study rule, website/adult rule, or always-on strict rule requires the
     * AccessibilityService to stay active; returns `false` so [com.example.gemvault.ShortsBlockerService]
     * can cleanly call `disableSelf()` for banking/UPI & battery hygiene when idle.
     */
    fun shouldKeepServiceRunning(
        ytDetoxActive: Boolean,
        igDetoxActive: Boolean
    ): Boolean {
        val current = snapshot
        if (!current.isInitialized) return true
        if (DirectBootLockStore.hasActiveStrictLock(appContext)) return true
        if (ytDetoxActive || igDetoxActive) return true
        if (getActiveFocusState() != null) return true
        if (current.strictLocks.isNotEmpty()) return true
        if (current.shortFormRules.values.any { it.isEnabled }) return true
        if (current.appLimitsByPackage.values.any { it.isEnabled }) return true
        if (current.schedules.any { it.isEnabled } || isAnyScheduleActiveNow()) return true

        val p = current.prefs
        if (p.youtubeStudyModeEnabled ||
            p.browserStudyModeEnabled ||
            p.adultContentFilterEnabled ||
            p.strictBlockUninstall ||
            p.strictBlockSplitScreen ||
            p.strictBlockFloatingWindow
        ) {
            return true
        }
        if (p.blockWebsitesEnabled && current.websiteRules.any { it.ruleType == WebsiteRuleType.BLOCK }) {
            return true
        }

        return false
    }

    fun isPackageBlockedByFocusOrLimitOrRules(
        packageName: String,
        now: LocalDateTime = LocalDateTime.now()
    ): Boolean {
        val activeFocus = getActiveFocusState()
        val isAlwaysAllowed = AppCategoryClassifier.isAlwaysAllowed(
            packageName,
            snapshot.categoriesByPackage[packageName]
        )
        if (FocusEngineCoordinator.isPackageBlockedByActiveFocus(
                activeFocus,
                packageName,
                isAlwaysAllowed,
                rules = externalRules
            )
        ) {
            return true
        }
        if (isPackageBlockedByActiveSchedule(packageName, now)) {
            return true
        }

        val lower = packageName.lowercase(Locale.ROOT)
        val rules = externalRules
        val detoxPrefs = appContext.getSharedPreferences(DetoxTimerManager.PREFS_NAME, Context.MODE_PRIVATE)
        val detoxStorage = DetoxTimerManager.SharedPrefsStorage(detoxPrefs)
        val elapsed = SystemClock.elapsedRealtime()
        val bootCount = DetoxTimerManager.getCurrentBootCount(appContext)
        if (lower in rules.youtubePackages &&
            DetoxTimerManager.isStrictModeEnabled(detoxStorage, DetoxTimerManager.Platform.YOUTUBE) &&
            !FocusEngineCoordinator.isFocusOwnedYoutubeDetox(appContext) &&
            DetoxTimerManager.reconcileTimer(
                detoxStorage, DetoxTimerManager.Platform.YOUTUBE, elapsed, bootCount, persistCheckpoint = false
            ).isActive
        ) {
            return true
        }
        if (lower in rules.instagramPackages &&
            DetoxTimerManager.isStrictModeEnabled(detoxStorage, DetoxTimerManager.Platform.INSTAGRAM) &&
            DetoxTimerManager.reconcileTimer(
                detoxStorage, DetoxTimerManager.Platform.INSTAGRAM, elapsed, bootCount, persistCheckpoint = false
            ).isActive
        ) {
            return true
        }

        val limit = snapshot.appLimitsByPackage[packageName]
        if (limit != null && limit.isEnabled &&
            AppBlockerInterceptor.isDailyLimitExhausted(appContext, packageName, limit)
        ) {
            return true
        }

        return false
    }

    private data class PartialRules(
        val prefs: UserPreferences,
        val shortFormRules: Map<ShortFormPlatform, ShortFormRuleEntity>,
        val ytWhitelistedKeys: Set<String>,
        val websiteRules: List<WebsiteRuleEntity>,
        val appLimitsByPackage: Map<String, AppLimitEntity>
    )

    companion object {
        @Volatile
        private var INSTANCE: BlockerEngineCoordinator? = null

        fun parseBlockedPackagesJson(json: String): Set<String> {
            val trimmed = json.trim()
            if (trimmed.isEmpty() || trimmed == "[]") return emptySet()
            return runCatching {
                val array = JSONArray(trimmed)
                buildSet {
                    for (i in 0 until array.length()) {
                        val pkg = array.optString(i).trim()
                        if (pkg.isNotEmpty()) {
                            add(pkg)
                        }
                    }
                }
            }.getOrDefault(emptySet())
        }

        fun resolveActiveScheduleBlockedPackages(
            schedules: List<ScheduleEntity>,
            now: LocalDateTime = LocalDateTime.now(),
            parsedByScheduleId: Map<Long, Set<String>> = emptyMap()
        ): Set<String> {
            if (schedules.isEmpty()) return emptySet()
            return buildSet {
                for (schedule in schedules) {
                    if (isScheduleWindowActiveNow(schedule, now)) {
                        val pkgs = parsedByScheduleId[schedule.id]
                            ?: parseBlockedPackagesJson(schedule.blockedPackagesJson)
                        addAll(pkgs)
                    }
                }
            }
        }

        fun getInstance(context: Context): BlockerEngineCoordinator {
            val appCtx = context.applicationContext
            val existing = INSTANCE
            if (existing != null && existing.appContext === appCtx) {
                return existing
            }
            return synchronized(this) {
                val locked = INSTANCE
                if (locked != null && locked.appContext === appCtx) {
                    locked
                } else {
                    if (locked != null && locked.appContext !== appCtx) {
                        runCatching { locked.scope.cancel() }
                    }
                    BlockerEngineCoordinator(appCtx).also { INSTANCE = it }
                }
            }
        }

        internal fun resetForTest() {
            synchronized(this) {
                runCatching { INSTANCE?.scope?.cancel() }
                INSTANCE = null
            }
        }
    }
}
