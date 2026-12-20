package com.example.gemvault.ui.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.gemvault.data.local.entity.StreakRecordEntity
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.common.formatCompactMinutes
import com.example.gemvault.ui.theme.GemVaultCard
import com.example.gemvault.ui.theme.GemVaultNumericStyles
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultSegmentedPillRow
import com.example.gemvault.ui.theme.GemVaultTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val FreezeSkyBlue = Color(0xFF38BDF8)
private val RepairedPurple = Color(0xFFA855F7)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreakCalendarView(
    uiState: GemVaultAppUiState,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    var periodIdx by rememberSaveable { mutableIntStateOf(1) } // 0=Day, 1=Week
    var metricIdx by rememberSaveable { mutableIntStateOf(1) } // 0=Goal, 1=Streak
    val activePeriodIdx = periodIdx.coerceIn(0, 1)

    val today = remember(uiState.todayDayKey) {
        runCatching { LocalDate.parse(uiState.todayDayKey) }.getOrElse { LocalDate.now() }
    }
    val todayRecord = remember(uiState.allStreaks, today) {
        uiState.allStreaks.firstOrNull { it.dayKey == today.toString() }
    }
    val recordMap = remember(uiState.allStreaks) {
        uiState.allStreaks.associateBy { it.dayKey }
    }

    val bestStreak = remember(uiState.allStreaks, uiState.currentStreakCount) {
        maxOf(
            uiState.currentStreakCount,
            uiState.allStreaks.maxOfOrNull { it.currentStreakCount } ?: 0
        )
    }

    val weekStart = remember(today) { today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    val freezesUsedThisWeek = remember(uiState.allStreaks, weekStart) {
        (0..6).count { offset ->
            recordMap[weekStart.plusDays(offset.toLong()).toString()]?.freezeUsed == true
        }
    }
    val freezesRemaining = (2 - freezesUsedThisWeek).coerceIn(0, 2)

    val goalMin = uiState.userPreferences.dailyFocusGoalMinutes.coerceAtLeast(1)
    val focusedTodayMin = (uiState.focusedTodayMs / 60_000L).toInt()
    val remainingMin = (goalMin - focusedTodayMin).coerceAtLeast(0)
    val goalReachedToday = todayRecord?.goalMet == true
    val todayStatusLine = when {
        goalReachedToday -> "Goal reached today! Streak locked in"
        focusedTodayMin > 0 -> "${formatCompactMinutes(focusedTodayMin)} logged · ${formatCompactMinutes(remainingMin)} left for daily goal"
        else -> "Not yet today · ${formatCompactMinutes(goalMin)} needed for daily goal"
    }

    // Tag distribution filtered by Day / Week
    val periodStartKey = if (activePeriodIdx == 0) today.toString() else weekStart.toString()
    val periodEndKey = if (activePeriodIdx == 0) today.toString() else weekStart.plusDays(6).toString()

    val tagBreakdown = remember(uiState.completedSessionsHistory, uiState.tags, periodStartKey, periodEndKey) {
        val filtered = uiState.completedSessionsHistory.filter {
            it.dayKey in periodStartKey..periodEndKey
        }
        val totalsByTagId = filtered.groupBy { it.tagId }
            .mapValues { (_, sessions) -> sessions.sumOf { it.actualDurationMs } }
        val grandTotal = totalsByTagId.values.sum().coerceAtLeast(1L)
        totalsByTagId.entries
            .sortedByDescending { it.value }
            .map { (tagId, ms) ->
                val tag = uiState.tags.firstOrNull { it.id == tagId }
                Triple(
                    tag?.name ?: "Untagged",
                    parseHexColorOrDefault(tag?.colorHex, GemVaultPalette.LeafGreen),
                    ms to (ms.toFloat() / grandTotal.toFloat())
                )
            }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // Segmented tabs: Day | Week + sub-toggle Goal | Streak
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GemVaultSegmentedPillRow(
                    options = listOf("Day", "Week"),
                    selectedIndex = activePeriodIdx,
                    onSelected = { periodIdx = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    GemVaultSegmentedPillRow(
                        options = listOf("Goal", "Streak"),
                        selectedIndex = metricIdx,
                        onSelected = { metricIdx = it },
                        modifier = Modifier.width(190.dp)
                    )
                }
            }
        }

        // Streak Summary Card
        item {
            GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = colors.distractingOrange,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${uiState.currentStreakCount} day streak",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = colors.segmentedSelectedFill
                    ) {
                        Text(
                            text = "Best $bestStreak days",
                            style = GemVaultNumericStyles.BadgeCount,
                            color = colors.segmentedSelectedText,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AcUnit,
                        contentDescription = null,
                        tint = FreezeSkyBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "$freezesRemaining of 2 freezes this week · Resets Monday",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = todayStatusLine,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (goalReachedToday) {
                        colors.primaryAccentBright
                    } else {
                        colors.warningAmber
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Day / Week Calendar & Legend
        item {
            GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                if (activePeriodIdx == 0) {
                    val pct = ((focusedTodayMin * 100) / goalMin).coerceIn(0, 100)
                    Text(
                        text = "Today · ${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { (focusedTodayMin.toFloat() / goalMin.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(100.dp)),
                        color = colors.primaryAccent,
                        trackColor = colors.ringTrack,
                        strokeCap = StrokeCap.Round
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (metricIdx == 0) {
                            "${formatCompactMinutes(focusedTodayMin)} / ${formatCompactMinutes(goalMin)} ($pct%)"
                        } else {
                            if (todayRecord?.goalMet == true) "Streak day completed" else "Streak pending today"
                        },
                        style = GemVaultNumericStyles.BadgeCount,
                        color = colors.primaryAccentBright,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "This Week",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (0..6).forEach { offset ->
                            val date = weekStart.plusDays(offset.toLong())
                            CalendarDayCell(
                                date = date,
                                today = today,
                                record = recordMap[date.toString()],
                                showGoalMetric = metricIdx == 0,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Color-coded Legend
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LegendChip("Streak day", colors.productiveGreen)
                    LegendChip("Freeze used", FreezeSkyBlue)
                    LegendChip("Repaired", RepairedPurple)
                    LegendChip("Missed", colors.strictCrimson)
                }
            }
        }

        // Focus Tag Time Distribution Breakdown
        item {
            GemVaultCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Focus Tag Distribution",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (activePeriodIdx == 0) "Today" else "This week",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(14.dp))

                if (tagBreakdown.isEmpty()) {
                    Text(
                        text = "Complete a focus session (> 60s) to see subject tag hours here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        tagBreakdown.forEach { (name, tint, msAndFraction) ->
                            val (durationMs, fraction) = msAndFraction
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 10.dp)
                                    )
                                    Text(
                                        text = formatCompactDurationMs(durationMs),
                                        style = GemVaultNumericStyles.BadgeCount,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { fraction.coerceIn(0.03f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(100.dp)),
                                    color = tint,
                                    trackColor = colors.elevatedSheet,
                                    strokeCap = StrokeCap.Round
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayCell(
    date: LocalDate,
    today: LocalDate,
    record: StreakRecordEntity?,
    showGoalMetric: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    val isToday = date == today
    val isPast = date.isBefore(today)

    val (bgColor, borderColor, textColor) = when {
        record?.repaired == true -> Triple(
            RepairedPurple.copy(alpha = 0.25f),
            RepairedPurple,
            colors.textPrimary
        )
        record?.freezeUsed == true -> Triple(
            FreezeSkyBlue.copy(alpha = 0.25f),
            FreezeSkyBlue,
            colors.textPrimary
        )
        record?.goalMet == true -> Triple(
            colors.segmentedSelectedFill,
            colors.productiveGreen,
            colors.segmentedSelectedText
        )
        showGoalMetric && (record?.focusMinutesLogged ?: 0) >= 5 -> Triple(
            colors.productiveGreen.copy(alpha = 0.16f),
            colors.productiveGreen.copy(alpha = 0.6f),
            colors.textPrimary
        )
        isPast && record != null && !record.goalMet -> Triple(
            colors.strictCrimson.copy(alpha = 0.16f),
            colors.strictCrimson.copy(alpha = 0.6f),
            colors.textPrimary
        )
        else -> Triple(
            colors.elevatedSheet,
            if (isToday) colors.primaryAccentBright else Color.Transparent,
            if (date.isAfter(today)) colors.textMuted else colors.textPrimary
        )
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(bgColor)
            .border(if (isToday) 1.5.dp else 1.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = date.dayOfMonth.toString(),
            style = GemVaultNumericStyles.BadgeCount,
            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun LegendChip(label: String, tint: Color) {
    val colors = GemVaultTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(tint)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun parseHexColorOrDefault(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}
