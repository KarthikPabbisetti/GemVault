package com.example.gemvault.ui.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.ui.GemVaultAppUiState
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultTheme

@Composable
fun InsightsScreen(
    uiState: GemVaultAppUiState,
    onRequestUsageAccess: () -> Unit,
    onRefreshUsage: () -> Unit,
    onUpdateAppCategory: (packageName: String, bucket: AppBucket, isAlwaysAllowed: Boolean) -> Unit,
    onSaveAppLimit: (packageName: String, dailyBudgetMinutes: Int, mindfulPauseEnabled: Boolean) -> Unit,
    openProgressTrigger: Int = 0,
    showBackArrow: Boolean = false,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = GemVaultTheme.colors
    var topSectionIdx by rememberSaveable { mutableIntStateOf(0) } // 0 = Usage Stats, 1 = Streak Calendar
    var lastHandledTrigger by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(openProgressTrigger) {
        if (openProgressTrigger > 0 && openProgressTrigger != lastHandledTrigger) {
            lastHandledTrigger = openProgressTrigger
            topSectionIdx = 1
        }
    }

    if (showBackArrow || topSectionIdx == 0) {
        UsageStatsView(
            uiState = uiState,
            onRequestUsageAccess = onRequestUsageAccess,
            onRefreshUsage = onRefreshUsage,
            onUpdateAppCategory = onUpdateAppCategory,
            onSaveAppLimit = onSaveAppLimit,
            showBackArrow = showBackArrow,
            onBack = onBack,
            onOpenStreakTab = if (showBackArrow) null else ({ topSectionIdx = 1 }),
            modifier = modifier
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(colors.canvas)
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = { topSectionIdx = 0 },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Usage Stats",
                            tint = colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Focus Streak",
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    onClick = { topSectionIdx = 0 },
                    shape = RoundedCornerShape(100.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = null,
                            tint = colors.primaryAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Usage Stats",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            StreakCalendarView(
                uiState = uiState,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
