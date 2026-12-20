package com.example.gemvault.ui.blocks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.data.local.entity.AppLimitEntity
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.local.model.AppLimitPolicy
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.DailyLimitResetHelper
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.common.AppIconBadge
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.common.resolveAppDisplayName
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultTheme
import java.time.LocalDate
import java.util.Locale

data class AppLimitDraftTarget(
    val packageName: String,
    val appName: String,
    val initialMinutes: Int,
    val isEditing: Boolean
)

@Composable
fun AppLimitsHeaderRow(
    onAddClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "App Limits",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )

        Surface(
            onClick = onAddClick,
            shape = RoundedCornerShape(100.dp),
            color = Color.Transparent
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = GemVaultPalette.LeafGreen,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Add App",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = GemVaultPalette.LeafGreen,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun AppLimitSummaryCard(
    packageName: String,
    appName: String,
    subtitle: String,
    pillLabel: String,
    isStrictLocked: Boolean = false,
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
            AppIconBadge(
                packageName = packageName,
                fallbackLabel = appName,
                size = 42.dp
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isStrictLocked) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Strict mode",
                            tint = GemVaultPalette.LeafGreen,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            ActionPillButton(
                label = pillLabel,
                onClick = onClick
            )
        }
    }
}

@Composable
fun ActionPillButton(
    label: String,
    onClick: () -> Unit,
    isActive: Boolean = false
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(100.dp),
        color = if (isActive) colors.segmentedSelectedFill else colors.elevatedSheet,
        border = BorderStroke(
            1.dp,
            if (isActive) colors.primaryAccent.copy(alpha = 0.65f) else colors.cardBorder
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (isActive) colors.segmentedSelectedText else colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

private data class LimitCandidateApp(
    val packageName: String,
    val label: String,
    val bucket: AppBucket,
    val todayUsageMs: Long,
    val existingLimit: AppLimitEntity?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectAppForLimitSheet(
    uiState: GemVaultAppUiState,
    onSelectApp: (AppLimitDraftTarget) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }

    val limitsByPkg = remember(uiState.appLimits) {
        uiState.appLimits.associateBy { it.packageName }
    }
    val todayUsageByPkg = remember(uiState.todayUsageSnapshots) {
        uiState.todayUsageSnapshots.associateBy({ it.packageName }, { it.foregroundMs })
    }

    val candidates = remember(
        uiState.installedApps,
        uiState.todayUsageSnapshots,
        uiState.appCategories,
        limitsByPkg,
        query
    ) {
        val allPkgs = LinkedHashSet<String>()
        uiState.todayUsageSnapshots.forEach { allPkgs.add(it.packageName) }
        uiState.installedApps.forEach { allPkgs.add(it.packageName) }
        val q = query.trim().lowercase(Locale.ROOT)

        allPkgs.mapNotNull { pkg ->
            val cat = uiState.appCategories[pkg]
            if (AppCategoryClassifier.isAlwaysAllowed(pkg, cat)) return@mapNotNull null
            val label = uiState.installedApps.firstOrNull { it.packageName == pkg }?.label
                ?: resolveAppDisplayName(context, pkg)
            val bucket = AppCategoryClassifier.resolveBucket(pkg, uiState.appCategories, context)
            if (q.isNotEmpty() &&
                !label.lowercase(Locale.ROOT).contains(q) &&
                !pkg.lowercase(Locale.ROOT).contains(q)
            ) {
                return@mapNotNull null
            }
            LimitCandidateApp(
                packageName = pkg,
                label = label,
                bucket = bucket,
                todayUsageMs = todayUsageByPkg[pkg] ?: 0L,
                existingLimit = limitsByPkg[pkg]
            )
        }.sortedWith(
            compareBy<LimitCandidateApp> {
                when (it.bucket) {
                    AppBucket.DISTRACTING -> 0
                    AppBucket.OTHERS -> 1
                    AppBucket.PRODUCTIVE -> 2
                }
            }
                .thenByDescending { it.todayUsageMs }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Add App Limit",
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

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps", color = colors.textMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.textMuted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.cardSurface,
                    unfocusedContainerColor = colors.cardSurface,
                    focusedBorderColor = GemVaultPalette.LeafGreen,
                    unfocusedBorderColor = colors.cardBorder,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                )
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(candidates, key = { it.packageName }) { item ->
                    val existing = item.existingLimit
                    val initialMins = existing?.let {
                        (it.dailyBudgetMs / 60_000L).toInt().coerceIn(5, 720)
                    } ?: 40
                    val selectAction = {
                        onSelectApp(
                            AppLimitDraftTarget(
                                packageName = item.packageName,
                                appName = item.label,
                                initialMinutes = initialMins,
                                isEditing = existing != null
                            )
                        )
                    }
                    Surface(
                        onClick = selectAction,
                        shape = RoundedCornerShape(16.dp),
                        color = colors.cardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconBadge(
                                packageName = item.packageName,
                                fallbackLabel = item.label,
                                size = 38.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        if (existing != null) {
                                            append("${formatCompactMinutes(initialMins)} Limit")
                                        } else {
                                            append(
                                                when (item.bucket) {
                                                    AppBucket.DISTRACTING -> "Distracting"
                                                    AppBucket.PRODUCTIVE -> "Productive"
                                                    AppBucket.OTHERS -> "Others"
                                                }
                                            )
                                        }
                                        if (item.todayUsageMs > 0L) {
                                            append(" · ${formatCompactDurationMs(item.todayUsageMs)} today")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (existing != null) {
                                        GemVaultPalette.LeafGreen
                                    } else if (item.bucket == AppBucket.DISTRACTING) {
                                        colors.distractingOrange
                                    } else {
                                        colors.textSecondary
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            ActionPillButton(
                                label = if (existing != null) "Edit" else "+ Add",
                                onClick = selectAction
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppLimitConfigSheet(
    target: AppLimitDraftTarget,
    existingLimit: AppLimitEntity?,
    existingPolicy: AppLimitPolicy?,
    usedTodayMs: Long = 0L,
    onSave: (
        packageName: String,
        dailyBudgetMinutes: Int,
        maxEmergencyUses: Int,
        showRemindersBeforeLimit: Boolean,
        strictMode: Boolean
    ) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val colors = GemVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = remember { LocalDate.now() }
    val todayKey = today.toString()
    val reconciledLimit = remember(existingLimit, todayKey) {
        existingLimit?.let { DailyLimitResetHelper.reconcileAppLimit(it, today) }
    }
    val reconciledPolicy = remember(existingPolicy, todayKey) {
        existingPolicy?.reconcileForDay(todayKey)
    }

    val isStrictLockedToday = remember(reconciledLimit, reconciledPolicy, usedTodayMs) {
        reconciledLimit != null &&
            DailyLimitResetHelper.isLimitModificationLockedToday(
                limit = reconciledLimit,
                policy = reconciledPolicy,
                usedTodayMs = usedTodayMs,
                today = today
            )
    }

    val initialTotalMinutes = remember(target, reconciledLimit) {
        reconciledLimit?.let { (it.dailyBudgetMs / 60_000L).toInt().coerceIn(5, 720) }
            ?: target.initialMinutes.coerceIn(5, 720)
    }
    var hours by rememberSaveable(target.packageName) {
        mutableIntStateOf((initialTotalMinutes / 60).coerceIn(0, 12))
    }
    var mins by rememberSaveable(target.packageName) {
        mutableIntStateOf((initialTotalMinutes % 60).coerceIn(0, 55))
    }
    var emergencyUses by rememberSaveable(target.packageName) {
        mutableIntStateOf((reconciledPolicy?.maxEmergencyUses ?: 0).coerceIn(0, 5))
    }
    var showRemindersBeforeLimit by rememberSaveable(target.packageName) {
        mutableStateOf(
            reconciledPolicy?.showRemindersBeforeLimit
                ?: reconciledLimit?.mindfulPauseEnabled
                ?: true
        )
    }
    var strictMode by rememberSaveable(target.packageName) {
        mutableStateOf(
            isStrictLockedToday || (reconciledPolicy?.strictMode ?: false)
        )
    }

    val totalMinutes = (hours * 60 + mins).coerceIn(5, 720)
    val usedEmergencyToday = reconciledPolicy?.emergencyUsesUsedToday ?: 0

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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top bar: App icon + App name + Delete (if editable) + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIconBadge(
                    packageName = target.packageName,
                    fallbackLabel = target.appName,
                    size = 40.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = target.appName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isStrictLockedToday) {
                            "Locked in Strict Mode until midnight"
                        } else {
                            "Resets daily at midnight"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isStrictLockedToday) GemVaultPalette.LeafGreen else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (target.isEditing && onDelete != null && !isStrictLockedToday) {
                    IconButton(onClick = {
                        onDelete()
                        onDismiss()
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove app limit",
                            tint = colors.textSecondary
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            // 1. Limit: Duration picker (hours and mins)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Limit",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = formatCompactMinutes(totalMinutes),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = GemVaultPalette.LeafGreen
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DurationUnitStepper(
                                label = "hours",
                                value = hours,
                                canDecrease = !isStrictLockedToday && hours > 0,
                                canIncrease = !isStrictLockedToday && hours < 12,
                                onDecrease = {
                                    if (hours > 0) {
                                        hours -= 1
                                        if (hours == 0 && mins < 5) mins = 5
                                    }
                                },
                                onIncrease = {
                                    if (hours < 12) {
                                        hours += 1
                                        if (hours == 12) mins = 0
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )

                            DurationUnitStepper(
                                label = "mins",
                                value = mins,
                                canDecrease = !isStrictLockedToday && (hours * 60 + (mins - 5) >= 5),
                                canIncrease = !isStrictLockedToday && hours < 12,
                                onDecrease = {
                                    if (mins >= 5) {
                                        val next = mins - 5
                                        if (hours == 0 && next < 5) return@DurationUnitStepper
                                        mins = next
                                    } else if (hours > 0) {
                                        hours -= 1
                                        mins = 55
                                    }
                                },
                                onIncrease = {
                                    if (hours == 12) return@DurationUnitStepper
                                    if (mins < 55) {
                                        mins += 5
                                    } else if (hours < 12) {
                                        hours += 1
                                        mins = 0
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!isStrictLockedToday) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(15, 30, 40, 60, 120, 240).forEach { preset ->
                                    val selected = totalMinutes == preset
                                    Surface(
                                        onClick = {
                                            hours = preset / 60
                                            mins = preset % 60
                                        },
                                        shape = RoundedCornerShape(100.dp),
                                        color = if (selected) colors.segmentedSelectedFill else colors.elevatedSheet,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.primaryAccent else colors.cardBorder
                                        )
                                    ) {
                                        Text(
                                            text = formatCompactMinutes(preset),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFeatureSettings = "tnum"
                                            ),
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) {
                                                GemVaultPalette.AuroraGreen
                                            } else {
                                                colors.textSecondary
                                            },
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. No. of emergency use (0..5)
            Surface(
                shape = RoundedCornerShape(18.dp),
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
                            text = "No. of emergency use",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = when {
                                strictMode -> "Disabled in Strict mode"
                                usedEmergencyToday > 0 -> "$usedEmergencyToday of $emergencyUses used today (+5m each)"
                                else -> "Up to 5 daily emergency unlocks (+5m each)"
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.textSecondary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val effectiveEmergency = if (strictMode) 0 else emergencyUses
                        CircularStepperButton(
                            icon = Icons.Rounded.Remove,
                            contentDescription = "Decrease emergency uses",
                            enabled = !strictMode && !isStrictLockedToday && effectiveEmergency > 0,
                            onClick = { emergencyUses = (emergencyUses - 1).coerceIn(0, 5) }
                        )
                        Text(
                            text = "$effectiveEmergency",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        CircularStepperButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = "Increase emergency uses",
                            enabled = !strictMode && !isStrictLockedToday && effectiveEmergency < 5,
                            onClick = { emergencyUses = (emergencyUses + 1).coerceIn(0, 5) }
                        )
                    }
                }
            }

            // 3. Show reminders before limit (Yes / No)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Show reminders before limit",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ReminderChoiceCard(
                        title = "Yes",
                        subtitle = "You will see reminder always",
                        selected = showRemindersBeforeLimit,
                        onClick = { showRemindersBeforeLimit = true },
                        modifier = Modifier.weight(1f)
                    )
                    ReminderChoiceCard(
                        title = "No",
                        subtitle = "You'll see reminders only after limit",
                        selected = !showRemindersBeforeLimit,
                        onClick = { showRemindersBeforeLimit = false },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 4. Strict mode (#7ED957 toggle)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.cardSurface,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isStrictLockedToday) {
                            strictMode = !strictMode
                        }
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
                            text = "Strict mode",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "You cannot use the app once the limit is reached",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    LeafGreenConfigSwitch(
                        checked = strictMode,
                        enabled = !isStrictLockedToday,
                        onCheckedChange = { strictMode = it }
                    )
                }
            }

            // 5. Full-width white "Add" / "Save" capsule button
            Button(
                onClick = {
                    onSave(
                        target.packageName,
                        totalMinutes,
                        if (strictMode) 0 else emergencyUses.coerceIn(0, 5),
                        showRemindersBeforeLimit,
                        strictMode
                    )
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(100.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primaryCtaFill,
                    contentColor = colors.primaryCtaText
                )
            ) {
                Text(
                    text = if (target.isEditing) "Save" else "Add",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun DurationUnitStepper(
    label: String,
    value: Int,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = colors.elevatedSheet,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularStepperButton(
                    icon = Icons.Rounded.Remove,
                    contentDescription = "Decrease $label",
                    enabled = canDecrease,
                    onClick = onDecrease
                )
                Text(
                    text = String.format(Locale.US, "%02d", value),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFeatureSettings = "tnum",
                        fontSize = 22.sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                CircularStepperButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "Increase $label",
                    enabled = canIncrease,
                    onClick = onIncrease
                )
            }
        }
    }
}

@Composable
private fun CircularStepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(34.dp),
        shape = CircleShape,
        color = if (enabled) colors.elevatedSheet else colors.ringTrack.copy(alpha = 0.45f),
        border = BorderStroke(
            1.dp,
            colors.cardBorder
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ReminderChoiceCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.segmentedSelectedFill.copy(alpha = 0.55f) else colors.cardSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) colors.primaryAccent else colors.cardBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (selected) colors.primaryAccentBright else colors.textPrimary,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                minLines = 2
            )
        }
    }
}

@Composable
fun LeafGreenConfigSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = GemVaultTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color(0xFF0A0B0A),
            checkedTrackColor = GemVaultPalette.LeafGreen,
            uncheckedThumbColor = colors.textSecondary,
            uncheckedTrackColor = colors.ringTrack,
            uncheckedBorderColor = colors.cardBorder,
            disabledCheckedThumbColor = Color(0xFF0A0B0A),
            disabledCheckedTrackColor = GemVaultPalette.LeafGreen.copy(alpha = 0.5f)
        )
    )
}

@Composable
fun SheetDragHandle() {
    Box(
        modifier = Modifier
            .padding(top = 12.dp, bottom = 6.dp)
            .size(width = 36.dp, height = 4.dp)
            .clip(RoundedCornerShape(100.dp))
            .background(Color(0xFF6E776E).copy(alpha = 0.5f))
    )
}
