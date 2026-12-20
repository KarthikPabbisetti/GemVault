package com.example.gemvault.ui.blocks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.data.local.entity.AppCategoryEntity
import com.example.gemvault.data.local.entity.DailyUsageSnapshotEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.focus.InstalledAppItem
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.resolveAppDisplayName
import com.example.gemvault.ui.theme.GemVaultTheme
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

internal data class DynamicAppLimitSuggestion(
    val packageName: String,
    val label: String,
    val subtitle: String,
    val initialMinutes: Int
)

internal fun computeSuggestedInitialMinutes(todayUsageMs: Long): Int {
    if (todayUsageMs < 15L * 60_000L) return 30
    val targetMinutes = (todayUsageMs.toDouble() / 60_000.0) * 0.75
    val roundedTo5 = ((targetMinutes / 5.0).roundToInt()) * 5
    return roundedTo5.coerceIn(15, 240)
}

internal fun buildDynamicAppLimitSuggestions(
    todayUsageSnapshots: List<DailyUsageSnapshotEntity>,
    recentUsageSnapshots: List<DailyUsageSnapshotEntity>,
    installedApps: List<InstalledAppItem>,
    appCategories: Map<String, AppCategoryEntity>
): List<DynamicAppLimitSuggestion> {
    if (installedApps.isEmpty()) return emptyList()

    val installedAppByPkg = installedApps.associateBy { it.packageName }
    val todayUsageByPkg = todayUsageSnapshots.associateBy(
        keySelector = { it.packageName },
        valueTransform = { it.foregroundMs.coerceAtLeast(0L) }
    )
    val recentUsageByPkg = LinkedHashMap<String, Long>()
    recentUsageSnapshots.forEach { snapshot ->
        val fg = snapshot.foregroundMs.coerceAtLeast(0L)
        if (fg > 0L) {
            recentUsageByPkg[snapshot.packageName] = (recentUsageByPkg[snapshot.packageName] ?: 0L) + fg
        }
    }

    val eligibleApps = installedAppByPkg.values.filter { app ->
        !AppCategoryClassifier.isAlwaysAllowed(app.packageName, appCategories[app.packageName])
    }
    if (eligibleApps.isEmpty()) return emptyList()

    val usageRanked = eligibleApps
        .mapNotNull { app ->
            val todayMs = todayUsageByPkg[app.packageName] ?: 0L
            val recentMs = recentUsageByPkg[app.packageName] ?: 0L
            if (todayMs <= 0L && recentMs <= 0L) {
                null
            } else {
                Triple(app, todayMs, recentMs)
            }
        }
        .sortedWith(
            compareByDescending<Triple<InstalledAppItem, Long, Long>> { it.second }
                .thenByDescending { it.third }
                .thenBy { it.first.label.lowercase(Locale.ROOT) }
        )
        .take(3)

    if (usageRanked.isNotEmpty()) {
        return usageRanked.map { (app, todayMs, recentMs) ->
            val subtitle = when {
                todayMs >= 60_000L -> "Used ${formatCompactDurationMs(todayMs)} today"
                recentMs > 0L -> "Most used recently"
                else -> "Tap + Add to set a daily limit"
            }
            DynamicAppLimitSuggestion(
                packageName = app.packageName,
                label = app.label,
                subtitle = subtitle,
                initialMinutes = computeSuggestedInitialMinutes(todayMs)
            )
        }
    }

    return eligibleApps
        .filter { app ->
            app.isCommonDistraction ||
                AppCategoryClassifier.resolveBucket(app.packageName, appCategories) == AppBucket.DISTRACTING
        }
        .sortedWith(
            compareByDescending<InstalledAppItem> { it.isCommonDistraction }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
        .take(2)
        .map { app ->
            DynamicAppLimitSuggestion(
                packageName = app.packageName,
                label = app.label,
                subtitle = "Tap + Add to set a daily limit",
                initialMinutes = 30
            )
        }
}

@Composable
fun BlocksScreen(
    uiState: GemVaultAppUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onSetDetoxStrictMode: (Platform, Boolean) -> Unit,
    onStartDetoxTimer: (Platform, Long) -> Unit,
    onCancelDetoxTimer: (Platform) -> Unit,
    onToggleShortFormRule: (ShortFormPlatform, Boolean) -> Unit,
    onSetShortFormBlockMode: (ShortFormPlatform, ShortFormBlockMode) -> Unit,
    onSaveAppLimitConfig: (
        packageName: String,
        dailyBudgetMinutes: Int,
        maxEmergencyUses: Int,
        showRemindersBeforeLimit: Boolean,
        strictMode: Boolean
    ) -> Unit,
    onDeleteAppLimit: (packageName: String) -> Unit,
    onToggleYoutubeStudyMode: (Boolean) -> Unit,
    onToggleYoutubeBlockHomeFeed: (Boolean) -> Unit,
    onAddWhitelistedChannel: (String) -> Unit,
    onRemoveWhitelistedChannel: (Long) -> Unit,
    onToggleBlockWebsites: (Boolean) -> Unit,
    onToggleBrowserStudyMode: (Boolean) -> Unit,
    onToggleAdultFilter: (Boolean) -> Unit,
    onAddWebsiteRule: (String, WebsiteRuleType) -> Unit,
    onRemoveWebsiteRule: (Long) -> Unit,
    onToggleStrictUninstall: (Boolean) -> Unit,
    onToggleStrictSplitScreen: (Boolean) -> Unit,
    onToggleStrictFloatingWindow: (Boolean) -> Unit,
    onToggleGuidedOverlay: (Boolean) -> Unit,
    onTurnOffServiceForBanking: () -> Boolean,
    onOpenServiceHealth: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val detox = uiState.detoxState
    val prefs = uiState.userPreferences

    var showSelectAppSheet by rememberSaveable { mutableStateOf(false) }
    var activeLimitTarget by rememberSaveable(stateSaver = AppLimitDraftTargetSaver) {
        mutableStateOf<AppLimitDraftTarget?>(null)
    }
    var activeShortFormPlatform by rememberSaveable { mutableStateOf<ShortFormPlatform?>(null) }
    var showChannelsSheet by rememberSaveable { mutableStateOf(false) }
    var showWebsiteRulesSheet by rememberSaveable { mutableStateOf(false) }
    var showYoutubeStudyPlayer by rememberSaveable { mutableStateOf(false) }
    var showHelpSheet by rememberSaveable { mutableStateOf(false) }
    var bankingMessage by rememberSaveable { mutableStateOf<String?>(null) }

    val today = remember(uiState.todayDayKey) {
        runCatching { LocalDate.parse(uiState.todayDayKey) }.getOrElse { LocalDate.now() }
    }
    val todayUsageByPkg = remember(uiState.todayUsageSnapshots) {
        uiState.todayUsageSnapshots.associateBy({ it.packageName }, { it.foregroundMs })
    }
    val starterSuggestions = if (uiState.appLimits.isEmpty()) {
        remember(
            uiState.todayUsageSnapshots,
            uiState.recentUsageSnapshots,
            uiState.installedApps,
            uiState.appCategories
        ) {
            buildDynamicAppLimitSuggestions(
                todayUsageSnapshots = uiState.todayUsageSnapshots,
                recentUsageSnapshots = uiState.recentUsageSnapshots,
                installedApps = uiState.installedApps,
                appCategories = uiState.appCategories
            )
        }
    } else {
        emptyList()
    }
    val shortRulesByPlatform = remember(uiState.shortFormRules) {
        uiState.shortFormRules.associateBy { it.platformKey }
    }
    val displayedShortPlatforms = remember {
        listOf(
            ShortFormPlatform.YT_SHORTS,
            ShortFormPlatform.IG_REELS,
            ShortFormPlatform.FB_REELS,
            ShortFormPlatform.SNAP_SPOTLIGHT
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Blocks",
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )

            Surface(
                onClick = { showHelpSheet = true },
                shape = RoundedCornerShape(100.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (detox.isAccessibilityEnabled) Color(0xFF7ED957)
                                else colors.warningAmber
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Help",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)
        ) {
            if (!detox.isAccessibilityEnabled) {
                item(key = "a11y_banner") {
                    Surface(
                        onClick = onOpenAccessibilitySettings,
                        shape = RoundedCornerShape(20.dp),
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.warningAmber.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = colors.warningAmber,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                            ) {
                                Text(
                                    text = "Enable Accessibility Service",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Required for App Limits, Shorts & Web blocking",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                shape = RoundedCornerShape(100.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.warningAmber,
                                    contentColor = Color(0xFF0A0B0A)
                                )
                            ) {
                                Text(
                                    text = "Enable",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // SECTION 1: APP LIMITS
            item(key = "section_app_limits_header") {
                AppLimitsHeaderRow(onAddClick = { showSelectAppSheet = true })
            }

            if (uiState.appLimits.isEmpty()) {
                if (starterSuggestions.isEmpty()) {
                    item(key = "starter_empty_prompt") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = "Tap + Add App above to set your first daily limit.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)
                            )
                        }
                    }
                } else {
                    items(starterSuggestions, key = { "starter_${it.packageName}" }) { starter ->
                        val openConfig = {
                            activeLimitTarget = AppLimitDraftTarget(
                                packageName = starter.packageName,
                                appName = starter.label,
                                initialMinutes = starter.initialMinutes,
                                isEditing = false
                            )
                        }
                        AppLimitSummaryCard(
                            packageName = starter.packageName,
                            appName = starter.label,
                            subtitle = starter.subtitle,
                            pillLabel = "+ Add",
                            onClick = openConfig
                        )
                    }
                }
            } else {
                items(uiState.appLimits, key = { it.packageName }) { rawLimit ->
                    val limit = DailyLimitResetHelper.reconcileAppLimit(rawLimit, today)
                    val appName = uiState.installedApps
                        .firstOrNull { it.packageName == limit.packageName }?.label
                        ?: resolveAppDisplayName(context, limit.packageName)
                    val budgetMins = (limit.dailyBudgetMs / 60_000L).toInt().coerceIn(5, 720)
                    val usedTodayMs = todayUsageByPkg[limit.packageName] ?: 0L
                    val policy = prefs.appLimitPolicies[limit.packageName]
                        ?.reconcileForDay(today.toString())
                    val isStrict = DailyLimitResetHelper.isStrictLockedForToday(limit, policy, today)

                    val subtitle = buildString {
                        append("${formatCompactMinutes(budgetMins)} Limit")
                        if (usedTodayMs >= 60_000L) {
                            append(" · ${formatCompactDurationMs(usedTodayMs)} used")
                        }
                        if (isStrict) {
                            append(" · Strict")
                        } else if (!limit.isEnabled) {
                            append(" · Paused")
                        }
                    }

                    val openEditor = {
                        activeLimitTarget = AppLimitDraftTarget(
                            packageName = limit.packageName,
                            appName = appName,
                            initialMinutes = budgetMins,
                            isEditing = true
                        )
                    }
                    AppLimitSummaryCard(
                        packageName = limit.packageName,
                        appName = appName,
                        subtitle = subtitle,
                        pillLabel = "Edit",
                        isStrictLocked = isStrict,
                        onClick = openEditor
                    )
                }
            }

            // SECTION 2: BLOCK SHORTS (NO PRO badge)
            item(key = "section_block_shorts_header") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Block Shorts",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }

            items(displayedShortPlatforms, key = { "short_${it.name}" }) { platform ->
                val rule = shortRulesByPlatform[platform]
                val isEnabled = rule?.isEnabled ?: false
                val modeLabel = if (rule?.blockMode == ShortFormBlockMode.PATTERN_BREAK) {
                    "Pattern Break"
                } else {
                    "Strict Block"
                }
                val subtitle = when {
                    !isEnabled -> null
                    platform == ShortFormPlatform.YT_SHORTS && prefs.youtubeStudyModeEnabled ->
                        "$modeLabel · Study Mode"
                    else -> modeLabel
                }

                ShortFormBlockCard(
                    platform = platform,
                    isEnabled = isEnabled,
                    subtitle = subtitle,
                    onCardClick = { activeShortFormPlatform = platform },
                    onPillClick = { onToggleShortFormRule(platform, !isEnabled) }
                )
            }

            // SECTION 2B: OTHER BLOCKS (NO PRO badge)
            item(key = "section_other_blocks_header") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Other blocks",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }

            item(key = "card_block_websites") {
                val blockedCount = uiState.websiteRules.count { it.ruleType == WebsiteRuleType.BLOCK }
                val hasActiveWebRules = prefs.blockWebsitesEnabled ||
                    prefs.adultContentFilterEnabled ||
                    prefs.browserStudyModeEnabled ||
                    blockedCount > 0
                val webSubtitle = buildList {
                    if (prefs.blockWebsitesEnabled && blockedCount > 0) add("$blockedCount blocked")
                    if (prefs.adultContentFilterEnabled) add("Adult filter")
                    if (prefs.browserStudyModeEnabled) add("Study Mode")
                }.joinToString(" · ").takeIf { it.isNotEmpty() }

                OtherBlockWebsiteCard(
                    subtitle = webSubtitle,
                    pillLabel = if (hasActiveWebRules) "Edit" else "+ Add",
                    isActive = hasActiveWebRules,
                    onClick = { showWebsiteRulesSheet = true }
                )
            }

            // SECTION 3: STRICT MODE PROTECTIONS (NO PRO badge)
            item(key = "section_strict_protections_header") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Strict mode protections",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
            }

            item(key = "strict_uninstall_card") {
                StrictProtectionToggleCard(
                    title = "Block GemVault app uninstall",
                    subtitle = "Cannot uninstall the GemVault app",
                    checked = prefs.strictBlockUninstall,
                    enabled = !(prefs.strictBlockUninstall && uiState.isStrictModeActiveNow),
                    onCheckedChange = onToggleStrictUninstall
                )
            }

            item(key = "strict_split_screen_card") {
                StrictProtectionToggleCard(
                    title = "Block split screen",
                    subtitle = "Cannot use blocked apps in split screen",
                    checked = prefs.strictBlockSplitScreen,
                    enabled = !(prefs.strictBlockSplitScreen && uiState.isStrictModeActiveNow),
                    onCheckedChange = onToggleStrictSplitScreen
                )
            }

            item(key = "strict_floating_window_card") {
                StrictProtectionToggleCard(
                    title = "Block floating window",
                    subtitle = "Cannot use blocked apps in floating window",
                    checked = prefs.strictBlockFloatingWindow,
                    enabled = !(prefs.strictBlockFloatingWindow && uiState.isStrictModeActiveNow),
                    onCheckedChange = onToggleStrictFloatingWindow
                )
            }
        }
    }

    if (showSelectAppSheet) {
        SelectAppForLimitSheet(
            uiState = uiState,
            onSelectApp = { target ->
                showSelectAppSheet = false
                activeLimitTarget = target
            },
            onDismiss = { showSelectAppSheet = false }
        )
    }

    activeLimitTarget?.let { target ->
        val existingLimit = uiState.appLimits.firstOrNull { it.packageName == target.packageName }
        val existingPolicy = prefs.appLimitPolicies[target.packageName]
        AppLimitConfigSheet(
            target = target,
            existingLimit = existingLimit,
            existingPolicy = existingPolicy,
            usedTodayMs = todayUsageByPkg[target.packageName] ?: 0L,
            onSave = onSaveAppLimitConfig,
            onDelete = if (existingLimit != null) {
                { onDeleteAppLimit(existingLimit.packageName) }
            } else {
                null
            },
            onDismiss = { activeLimitTarget = null }
        )
    }

    activeShortFormPlatform?.let { platform ->
        val detoxTimer = when (platform) {
            ShortFormPlatform.YT_SHORTS -> detox.ytState
            ShortFormPlatform.IG_REELS -> detox.igState
            else -> null
        }
        val detoxStrict = when (platform) {
            ShortFormPlatform.YT_SHORTS -> detox.ytStrictEnabled
            ShortFormPlatform.IG_REELS -> detox.igStrictEnabled
            else -> false
        }
        ShortFormConfigSheet(
            platform = platform,
            rule = shortRulesByPlatform[platform],
            prefs = prefs,
            isStrictModeActiveNow = uiState.isStrictModeActiveNow,
            whitelistedCount = uiState.ytWhitelistedChannels.size,
            detoxTimerState = detoxTimer,
            detoxStrictEnabled = detoxStrict,
            onToggleEnabled = { enabled -> onToggleShortFormRule(platform, enabled) },
            onModeChange = { mode -> onSetShortFormBlockMode(platform, mode) },
            onToggleYoutubeStudyMode = onToggleYoutubeStudyMode,
            onToggleYoutubeBlockHomeFeed = onToggleYoutubeBlockHomeFeed,
            onOpenApprovedChannels = { showChannelsSheet = true },
            onOpenStudyPlayer = { showYoutubeStudyPlayer = true },
            onSetDetoxStrictMode = onSetDetoxStrictMode,
            onStartDetoxTimer = onStartDetoxTimer,
            onCancelDetoxTimer = onCancelDetoxTimer,
            onDismiss = { activeShortFormPlatform = null }
        )
    }

    if (showChannelsSheet) {
        ApprovedChannelsSheet(
            channels = uiState.ytWhitelistedChannels,
            onAddChannel = onAddWhitelistedChannel,
            onDeleteChannel = onRemoveWhitelistedChannel,
            onDismiss = { showChannelsSheet = false }
        )
    }

    if (showWebsiteRulesSheet) {
        BlockWebsitesSheet(
            prefs = prefs,
            rules = uiState.websiteRules,
            isStrictModeActiveNow = uiState.isStrictModeActiveNow,
            onToggleBlockWebsites = onToggleBlockWebsites,
            onToggleAdultFilter = onToggleAdultFilter,
            onToggleBrowserStudyMode = onToggleBrowserStudyMode,
            onAddRule = onAddWebsiteRule,
            onDeleteRule = onRemoveWebsiteRule,
            onDismiss = { showWebsiteRulesSheet = false }
        )
    }

    if (showYoutubeStudyPlayer) {
        YouTubeStudyWebViewDialog(
            whitelistedChannels = uiState.ytWhitelistedChannels,
            blockHomeFeed = prefs.youtubeBlockHomeFeed,
            onDismiss = { showYoutubeStudyPlayer = false }
        )
    }

    if (showHelpSheet) {
        BlocksHelpSheet(
            detoxState = detox,
            prefs = prefs,
            isStrictModeActive = uiState.isStrictModeActiveNow,
            bankingDisabledMessage = bankingMessage,
            onOpenAccessibilitySettings = {
                bankingMessage = null
                onOpenAccessibilitySettings()
            },
            onOpenServiceHealth = onOpenServiceHealth,
            onToggleGuidedOverlay = onToggleGuidedOverlay,
            onTurnOffServiceForBanking = {
                val disabled = onTurnOffServiceForBanking()
                bankingMessage = if (disabled) {
                    "Service turned off for UPI/Banking. Restart phone once if GPay cached the warning."
                } else if (!detox.isAccessibilityEnabled) {
                    "Service is already turned off."
                } else {
                    "Disabled during active Strict Mode."
                }
            },
            onDismiss = { showHelpSheet = false }
        )
    }
}

@Composable
private fun ShortFormBlockCard(
    platform: ShortFormPlatform,
    isEnabled: Boolean,
    subtitle: String?,
    onCardClick: () -> Unit,
    onPillClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val label = when (platform) {
        ShortFormPlatform.YT_SHORTS -> "YouTube Shorts"
        ShortFormPlatform.IG_REELS -> "IG Reels"
        ShortFormPlatform.FB_REELS -> "Facebook Reels"
        ShortFormPlatform.SNAP_SPOTLIGHT -> "Snapchat Spotlight"
    }

    Surface(
        onClick = onCardClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShortFormPlatformIcon(platform = platform, size = 40.dp)
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primaryAccentBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            ActionPillButton(
                label = if (isEnabled) "Active" else "+ Add",
                isActive = isEnabled,
                onClick = onPillClick
            )
        }
    }
}

@Composable
private fun OtherBlockWebsiteCard(
    subtitle: String?,
    pillLabel: String,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.TravelExplore,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(34.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Block Websites",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primaryAccentBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            ActionPillButton(
                label = pillLabel,
                isActive = isActive,
                onClick = onClick
            )
        }
    }
}

private val AppLimitDraftTargetSaver = Saver<AppLimitDraftTarget?, Any>(
    save = { target ->
        target?.let {
            arrayListOf<Any>(it.packageName, it.appName, it.initialMinutes, it.isEditing)
        }
    },
    restore = { raw ->
        val list = raw as? List<*> ?: return@Saver null
        val pkg = list.getOrNull(0) as? String ?: return@Saver null
        val name = list.getOrNull(1) as? String ?: return@Saver null
        val mins = list.getOrNull(2) as? Int ?: return@Saver null
        val editing = list.getOrNull(3) as? Boolean ?: return@Saver null
        AppLimitDraftTarget(
            packageName = pkg,
            appName = name,
            initialMinutes = mins,
            isEditing = editing
        )
    }
)

@Composable
private fun StrictProtectionToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = { if (enabled) onCheckedChange(!checked) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 14.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
            LeafGreenConfigSwitch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
fun ShortFormPlatformIcon(
    platform: ShortFormPlatform,
    size: Dp = 40.dp
) {
    when (platform) {
        ShortFormPlatform.YT_SHORTS -> {
            Box(
                modifier = Modifier.size(size),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(size * 0.85f)) {
                    val w = this.size.width
                    val h = this.size.height
                    val body = Path().apply {
                        moveTo(w * 0.62f, h * 0.08f)
                        lineTo(w * 0.22f, h * 0.30f)
                        lineTo(w * 0.22f, h * 0.56f)
                        lineTo(w * 0.35f, h * 0.63f)
                        lineTo(w * 0.18f, h * 0.72f)
                        lineTo(w * 0.38f, h * 0.92f)
                        lineTo(w * 0.78f, h * 0.70f)
                        lineTo(w * 0.78f, h * 0.44f)
                        lineTo(w * 0.65f, h * 0.37f)
                        lineTo(w * 0.82f, h * 0.28f)
                        close()
                    }
                    drawPath(path = body, color = Color(0xFFFF0000))
                    val play = Path().apply {
                        moveTo(w * 0.43f, h * 0.38f)
                        lineTo(w * 0.43f, h * 0.62f)
                        lineTo(w * 0.64f, h * 0.50f)
                        close()
                    }
                    drawPath(path = play, color = Color.White)
                }
            }
        }

        ShortFormPlatform.IG_REELS -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFF58529),
                                Color(0xFFDD2A7B),
                                Color(0xFF8134AF)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(size * 0.68f)) {
                    val w = this.size.width
                    val h = this.size.height
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.08f, h * 0.08f),
                        size = Size(w * 0.84f, h * 0.84f),
                        cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
                        style = Stroke(width = w * 0.10f)
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(w * 0.10f, h * 0.36f),
                        end = Offset(w * 0.90f, h * 0.36f),
                        strokeWidth = w * 0.09f
                    )
                    val play = Path().apply {
                        moveTo(w * 0.42f, h * 0.48f)
                        lineTo(w * 0.42f, h * 0.74f)
                        lineTo(w * 0.66f, h * 0.61f)
                        close()
                    }
                    drawPath(path = play, color = Color.White)
                }
            }
        }

        ShortFormPlatform.FB_REELS,
        ShortFormPlatform.SNAP_SPOTLIGHT -> {
            val bgColor = if (platform == ShortFormPlatform.FB_REELS) {
                Color(0xFF1877F2)
            } else {
                Color(0xFFFFFC00)
            }
            val fgColor = if (platform == ShortFormPlatform.FB_REELS) Color.White else Color.Black
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(bgColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (platform == ShortFormPlatform.FB_REELS) "f" else "S",
                    color = fgColor,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}
