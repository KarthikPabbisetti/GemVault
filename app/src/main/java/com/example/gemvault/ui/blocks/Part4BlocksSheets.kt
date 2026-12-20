package com.example.gemvault.ui.blocks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gemvault.DetoxShieldUiState
import com.example.gemvault.DetoxTimerManager.Platform
import com.example.gemvault.DetoxTimerManager.TimerState
import com.example.gemvault.data.local.UserPreferences
import com.example.gemvault.data.local.entity.ShortFormRuleEntity
import com.example.gemvault.data.local.entity.WebsiteRuleEntity
import com.example.gemvault.data.local.entity.YtChannelWhitelistEntity
import com.example.gemvault.data.local.model.ShortFormBlockMode
import com.example.gemvault.data.local.model.ShortFormPlatform
import com.example.gemvault.data.local.model.WebsiteRuleType
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.formatHmsTimer
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultModalBottomSheet
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultSegmentedPillRow
import com.example.gemvault.ui.theme.GemVaultSwitch
import com.example.gemvault.ui.theme.GemVaultTheme

private val SUGGESTED_STUDY_CHANNELS = listOf(
    "Physics Wallah" to "@PhysicsWallah",
    "Khan Academy" to "@khanacademy",
    "Unacademy JEE" to "@UnacademyJEE",
    "3Blue1Brown" to "@3blue1brown",
    "MIT OpenCourseWare" to "@mitocw"
)

private val SUGGESTED_BLOCKED_WEBSITES = listOf(
    "reddit.com",
    "x.com",
    "shorts",
    "gambling"
)

private val SUGGESTED_STUDY_WEBSITES = listOf(
    "khanacademy.org",
    "ncert.nic.in",
    "ocw.mit.edu"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlocksHelpSheet(
    detoxState: DetoxShieldUiState,
    prefs: UserPreferences,
    isStrictModeActive: Boolean,
    bankingDisabledMessage: String?,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenServiceHealth: () -> Unit,
    onToggleGuidedOverlay: (Boolean) -> Unit,
    onTurnOffServiceForBanking: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "GemVault Shield & Help",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            // Accessibility & Service Health card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (detoxState.isAccessibilityEnabled) {
                                GemVaultPalette.LeafGreen
                            } else {
                                colors.warningAmber
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (detoxState.isAccessibilityEnabled) {
                                    "Protection Service Active"
                                } else {
                                    "Accessibility Service Off"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Daily limits reset at midnight local time. Dialer, Emergency, System UI, and UPI/Banking apps stay always accessible.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!detoxState.isAccessibilityEnabled) {
                            Button(
                                onClick = {
                                    onDismiss()
                                    onOpenAccessibilitySettings()
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(100.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GemVaultPalette.LeafGreen,
                                    contentColor = Color(0xFF0A0B0A)
                                )
                            ) {
                                Text(
                                    text = "Enable Service",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onOpenServiceHealth()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(100.dp),
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = "Service Health",
                                color = colors.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // Guided settings overlay toggle
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Guided Settings Overlay",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Show quick 2-step guide when opening Accessibility Settings",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    LeafGreenConfigSwitch(
                        checked = prefs.guidedOverlayEnabled,
                        onCheckedChange = onToggleGuidedOverlay
                    )
                }
            }

            BankingSafetyServiceCard(
                isAccessibilityEnabled = detoxState.isAccessibilityEnabled,
                isStrictModeActive = isStrictModeActive,
                bankingDisabledMessage = bankingDisabledMessage,
                onTurnOffServiceForBanking = onTurnOffServiceForBanking,
                onReEnableService = {
                    onDismiss()
                    onOpenAccessibilitySettings()
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortFormConfigSheet(
    platform: ShortFormPlatform,
    rule: ShortFormRuleEntity?,
    prefs: UserPreferences,
    isStrictModeActiveNow: Boolean = false,
    whitelistedCount: Int,
    detoxTimerState: TimerState?,
    detoxStrictEnabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onModeChange: (ShortFormBlockMode) -> Unit,
    onToggleYoutubeStudyMode: (Boolean) -> Unit,
    onToggleYoutubeBlockHomeFeed: (Boolean) -> Unit,
    onOpenApprovedChannels: () -> Unit,
    onOpenStudyPlayer: () -> Unit,
    onSetDetoxStrictMode: (Platform, Boolean) -> Unit,
    onStartDetoxTimer: (Platform, Long) -> Unit,
    onCancelDetoxTimer: (Platform) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val enabled = rule?.isEnabled ?: false
    val blockMode = rule?.blockMode ?: ShortFormBlockMode.STRICT_BLOCK
    val modeIndex = if (blockMode == ShortFormBlockMode.PATTERN_BREAK) 1 else 0
    val detoxPlatform = when (platform) {
        ShortFormPlatform.YT_SHORTS -> Platform.YOUTUBE
        ShortFormPlatform.IG_REELS -> Platform.INSTAGRAM
        else -> null
    }
    val durationPresetsMinutes = listOf(15, 30, 60, 120)
    var selectedPresetIdx by rememberSaveable(platform.name) { mutableIntStateOf(1) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShortFormPlatformIcon(platform = platform, size = 40.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = platform.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Accessibility feed guard",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            // Enable toggle card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text(
                                text = "Block ${platform.displayName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Detects and blocks short-form reels automatically",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        LeafGreenConfigSwitch(
                            checked = enabled,
                            enabled = !(enabled && isStrictModeActiveNow),
                            onCheckedChange = onToggleEnabled
                        )
                    }

                    if (enabled) {
                        HorizontalDivider(color = colors.cardBorder)
                        Text(
                            text = "Blocking behavior",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary
                        )
                        GemVaultSegmentedPillRow(
                            options = listOf("Strict Block", "Pattern Break"),
                            selectedIndex = modeIndex,
                            onSelected = { idx ->
                                onModeChange(
                                    if (idx == 1) ShortFormBlockMode.PATTERN_BREAK
                                    else ShortFormBlockMode.STRICT_BLOCK
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (platform == ShortFormPlatform.YT_SHORTS) {
                YouTubeStudyModeSectionCard(
                    prefs = prefs,
                    isStrictModeActiveNow = isStrictModeActiveNow,
                    whitelistedCount = whitelistedCount,
                    onToggleYoutubeStudyMode = onToggleYoutubeStudyMode,
                    onToggleBlockHomeFeed = onToggleYoutubeBlockHomeFeed,
                    onOpenApprovedChannels = onOpenApprovedChannels,
                    onOpenStudyPlayer = {
                        onDismiss()
                        onOpenStudyPlayer()
                    }
                )
            }

            if (detoxPlatform != null && detoxTimerState != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Quick Detox Timer",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(100.dp),
                                color = if (detoxTimerState.isActive) {
                                    colors.segmentedSelectedFill
                                } else {
                                    colors.elevatedSheet
                                }
                            ) {
                                Text(
                                    text = if (detoxTimerState.isActive) {
                                        formatHmsTimer(detoxTimerState.remainingMillis)
                                    } else {
                                        "Inactive"
                                    },
                                    style = GemVaultNumericStyles.BadgeCount,
                                    color = if (detoxTimerState.isActive) {
                                        colors.primaryAccentBright
                                    } else {
                                        colors.textMuted
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (!detoxTimerState.isActive) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                durationPresetsMinutes.forEachIndexed { idx, mins ->
                                    val selected = selectedPresetIdx == idx
                                    Surface(
                                        onClick = { selectedPresetIdx = idx },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) colors.segmentedSelectedFill else colors.elevatedSheet,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.primaryAccent else colors.cardBorder
                                        )
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = formatCompactMinutes(mins),
                                                style = GemVaultNumericStyles.BadgeCount,
                                                color = if (selected) {
                                                    GemVaultPalette.AuroraGreen
                                                } else {
                                                    colors.textSecondary
                                                },
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = "Strict full-app detox",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (detoxPlatform == Platform.YOUTUBE) {
                                        "Blocks the entire YouTube app until timer ends"
                                    } else {
                                        "Blocks the entire Instagram app until timer ends"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            LeafGreenConfigSwitch(
                                checked = detoxStrictEnabled,
                                onCheckedChange = { onSetDetoxStrictMode(detoxPlatform, it) },
                                enabled = !detoxTimerState.isActive
                            )
                        }

                        if (detoxTimerState.isActive) {
                            OutlinedButton(
                                onClick = { onCancelDetoxTimer(detoxPlatform) },
                                enabled = !detoxStrictEnabled,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(100.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (detoxStrictEnabled) colors.cardBorder else colors.strictCrimson.copy(alpha = 0.6f)
                                )
                            ) {
                                Text(
                                    text = if (detoxStrictEnabled) "Locked by Strict Mode" else "Cancel Detox Timer",
                                    color = if (detoxStrictEnabled) colors.textMuted else colors.strictCrimson,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        } else {
                            Button(
                                onClick = {
                                    val millis = durationPresetsMinutes[selectedPresetIdx] * 60_000L
                                    onStartDetoxTimer(detoxPlatform, millis)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(100.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primaryCtaFill,
                                    contentColor = colors.primaryCtaText
                                )
                            ) {
                                Text(
                                    text = "Start ${formatCompactMinutes(durationPresetsMinutes[selectedPresetIdx])} Detox",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BlockWebsitesSheet(
    prefs: UserPreferences,
    rules: List<WebsiteRuleEntity>,
    isStrictModeActiveNow: Boolean = false,
    onToggleBlockWebsites: (Boolean) -> Unit,
    onToggleAdultFilter: (Boolean) -> Unit,
    onToggleBrowserStudyMode: (Boolean) -> Unit,
    onAddRule: (pattern: String, ruleType: WebsiteRuleType) -> Unit,
    onDeleteRule: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var input by rememberSaveable { mutableStateOf("") }

    val activeType = if (selectedTab == 0) WebsiteRuleType.BLOCK else WebsiteRuleType.STUDY_WHITELIST
    val filteredRules = remember(rules, activeType) {
        rules.filter { it.ruleType == activeType }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.elevatedSheet,
        contentColor = colors.textPrimary,
        dragHandle = { SheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Block Websites",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Domains & keywords across browsers · Study tools like Google Gemini stay preserved",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            // Protection toggles
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SheetToggleRow(
                        title = "Block Websites & Keywords",
                        subtitle = "Blocks listed domains and keywords in Chrome, Brave, Firefox & more",
                        checked = prefs.blockWebsitesEnabled,
                        enabled = !(prefs.blockWebsitesEnabled && isStrictModeActiveNow),
                        onCheckedChange = onToggleBlockWebsites
                    )
                    HorizontalDivider(color = colors.cardBorder)
                    SheetToggleRow(
                        title = "Adult Content Blocker",
                        subtitle = "Offline curated adult domain & keyword filter",
                        checked = prefs.adultContentFilterEnabled,
                        enabled = !(prefs.adultContentFilterEnabled && isStrictModeActiveNow),
                        onCheckedChange = onToggleAdultFilter
                    )
                    HorizontalDivider(color = colors.cardBorder)
                    SheetToggleRow(
                        title = "Browser Study Mode",
                        subtitle = "Blocks distracting websites while preserving Google Gemini & Study Whitelist",
                        checked = prefs.browserStudyModeEnabled,
                        enabled = !(prefs.browserStudyModeEnabled && isStrictModeActiveNow),
                        onCheckedChange = onToggleBrowserStudyMode
                    )
                }
            }

            GemVaultSegmentedPillRow(
                options = listOf("Blocked Sites", "Study Whitelist"),
                selectedIndex = selectedTab,
                onSelected = { selectedTab = it },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            text = if (selectedTab == 0) {
                                "Domain or keyword (e.g. reddit.com, gambling)"
                            } else {
                                "Allowed domain (e.g. khanacademy.org)"
                            },
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.cardSurface,
                        unfocusedContainerColor = colors.cardSurface,
                        focusedBorderColor = colors.primaryAccent,
                        unfocusedBorderColor = colors.cardBorder,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    )
                )
                Button(
                    onClick = {
                        if (input.isNotBlank()) {
                            onAddRule(input, activeType)
                            if (activeType == WebsiteRuleType.BLOCK && !prefs.blockWebsitesEnabled) {
                                onToggleBlockWebsites(true)
                            }
                            input = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GemVaultPalette.LeafGreen,
                        contentColor = Color(0xFF0A0B0A)
                    )
                ) {
                    Icon(imageVector = Icons.Rounded.Add, contentDescription = "Add rule")
                }
            }

            // Quick suggestions
            val suggestions = if (selectedTab == 0) SUGGESTED_BLOCKED_WEBSITES else SUGGESTED_STUDY_WEBSITES
            val existingPatterns = remember(filteredRules) { filteredRules.map { it.pattern }.toSet() }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                suggestions.filter { it !in existingPatterns }.forEach { suggestion ->
                    Surface(
                        onClick = {
                            onAddRule(suggestion, activeType)
                            if (activeType == WebsiteRuleType.BLOCK && !prefs.blockWebsitesEnabled) {
                                onToggleBlockWebsites(true)
                            }
                        },
                        shape = RoundedCornerShape(100.dp),
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Text(
                            text = "+ $suggestion",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (selectedTab == 1) {
                Text(
                    text = "Always preserved: gemini.google.com, aistudio.google.com",
                    style = MaterialTheme.typography.bodySmall,
                    color = GemVaultPalette.LeafGreen
                )
            }

            HorizontalDivider(color = colors.cardBorder)

            if (filteredRules.isEmpty()) {
                Text(
                    text = if (selectedTab == 0) {
                        "No blocked domains or keywords yet."
                    } else {
                        "No extra whitelisted study sites yet."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredRules.forEach { rule ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = rule.pattern,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )
                                if (rule.isStrictLocked) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Strict locked",
                                        tint = colors.strictCrimson,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    IconButton(onClick = { onDeleteRule(rule.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete rule",
                                            tint = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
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

@Composable
fun BankingSafetyServiceCard(
    isAccessibilityEnabled: Boolean,
    isStrictModeActive: Boolean,
    bankingDisabledMessage: String?,
    onTurnOffServiceForBanking: () -> Unit,
    onReEnableService: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.AccountBalance,
                contentDescription = null,
                tint = GemVaultPalette.LeafGreen,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "UPI & Banking Safety (SBI / GPay)",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isAccessibilityEnabled) {
                        "Need to open YONO SBI or Google Pay cleanly? Pause Accessibility in one tap via disableSelf()."
                    } else {
                        "Accessibility service is OFF. YONO SBI & GPay will run with zero Accessibility interference."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }

        if (bankingDisabledMessage != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.segmentedSelectedFill,
                border = BorderStroke(1.dp, GemVaultPalette.LeafGreen)
            ) {
                Text(
                    text = bankingDisabledMessage,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.segmentedSelectedText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isAccessibilityEnabled) {
            Button(
                onClick = onTurnOffServiceForBanking,
                enabled = !isStrictModeActive,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(100.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isStrictModeActive) colors.elevatedSheet else colors.warningAmber,
                    contentColor = if (isStrictModeActive) colors.textMuted else colors.ultraFocusOnCard
                )
            ) {
                if (isStrictModeActive) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Disabled during active Strict Mode",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "Turn Off Service (For SBI / GPay)",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            OutlinedButton(
                onClick = onReEnableService,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(100.dp),
                border = BorderStroke(1.dp, GemVaultPalette.LeafGreen)
            ) {
                Text(
                    text = "Re-enable Protection Service",
                    color = GemVaultPalette.AuroraGreen,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun YouTubeStudyModeSectionCard(
    prefs: UserPreferences,
    isStrictModeActiveNow: Boolean = false,
    whitelistedCount: Int,
    onToggleYoutubeStudyMode: (Boolean) -> Unit,
    onToggleBlockHomeFeed: (Boolean) -> Unit,
    onOpenApprovedChannels: () -> Unit,
    onOpenStudyPlayer: () -> Unit
) {
    val colors = GemVaultTheme.colors
    GemVaultCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayCircle,
                    contentDescription = null,
                    tint = GemVaultPalette.LeafGreen,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "YouTube Study Mode",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Blocks Shorts always & allows only approved study channels",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }
            LeafGreenConfigSwitch(
                checked = prefs.youtubeStudyModeEnabled,
                enabled = !(prefs.youtubeStudyModeEnabled && isStrictModeActiveNow),
                onCheckedChange = onToggleYoutubeStudyMode
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = colors.cardBorder)
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Block Home Feed & Recommendations",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Keeps YouTube Search & whitelisted lectures usable",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
            LeafGreenConfigSwitch(
                checked = prefs.youtubeBlockHomeFeed,
                enabled = !(prefs.youtubeBlockHomeFeed && isStrictModeActiveNow),
                onCheckedChange = onToggleBlockHomeFeed
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = colors.cardBorder)
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenApprovedChannels)
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Approved Study Channels",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Whitelist channels by name or @handle",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = colors.elevatedSheet,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Text(
                        text = "$whitelistedCount channels",
                        style = GemVaultNumericStyles.BadgeCount,
                        color = GemVaultPalette.AuroraGreen,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = onOpenStudyPlayer,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(100.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.segmentedSelectedFill,
                contentColor = colors.segmentedSelectedText
            )
        ) {
            Text(
                text = "Open In-App YouTube Study Player",
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ApprovedChannelsSheet(
    channels: List<YtChannelWhitelistEntity>,
    onAddChannel: (String) -> Unit,
    onDeleteChannel: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var input by rememberSaveable { mutableStateOf("") }

    GemVaultModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Approved YouTube Study Channels",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
            Text(
                text = "Only videos from these channels are allowed when YouTube Study Mode is ON.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Channel name or @handle") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GemVaultPalette.LeafGreen,
                        unfocusedBorderColor = colors.cardBorder,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    )
                )
                Button(
                    onClick = {
                        if (input.isNotBlank()) {
                            onAddChannel(input)
                            input = ""
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GemVaultPalette.LeafGreen,
                        contentColor = Color(0xFF0A0B0A)
                    )
                ) {
                    Icon(imageVector = Icons.Rounded.Add, contentDescription = "Add channel")
                }
            }

            val existingChannelKeys = remember(channels) {
                channels.flatMap { ch ->
                    listOf(
                        com.example.gemvault.blocker.YouTubeStudyModeEngine.normalizeChannelKey(ch.normalizedKey),
                        com.example.gemvault.blocker.YouTubeStudyModeEngine.normalizeChannelKey(ch.displayName),
                        com.example.gemvault.blocker.YouTubeStudyModeEngine.normalizeChannelKey(ch.channelHandle)
                    )
                }.filter { it.isNotBlank() }.toSet()
            }
            val remainingSuggestions = remember(existingChannelKeys) {
                SUGGESTED_STUDY_CHANNELS.filter { (name, handle) ->
                    com.example.gemvault.blocker.YouTubeStudyModeEngine.normalizeChannelKey(name) !in existingChannelKeys &&
                        com.example.gemvault.blocker.YouTubeStudyModeEngine.normalizeChannelKey(handle) !in existingChannelKeys
                }
            }

            if (remainingSuggestions.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    remainingSuggestions.forEach { (name, handle) ->
                        Surface(
                            onClick = { onAddChannel(name) },
                            shape = RoundedCornerShape(100.dp),
                            color = colors.elevatedSheet,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = "+ $name ($handle)",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.cardBorder)

            if (channels.isEmpty()) {
                Text(
                    text = "No channels approved yet. Add one above or tap a quick suggestion.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(channels, key = { it.id }) { channel ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.cardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = GemVaultPalette.LeafGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = channel.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = channel.channelHandle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteChannel(channel.id) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Remove channel",
                                        tint = colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
