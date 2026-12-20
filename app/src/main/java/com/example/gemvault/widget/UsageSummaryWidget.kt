package com.example.gemvault.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.gemvault.MainActivity
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.model.AppBucket
import com.example.gemvault.data.usage.AppCategoryClassifier
import com.example.gemvault.data.usage.UsageStatsStitcher
import com.example.gemvault.ui.common.formatCompactDurationMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Glance widget summarizing today's screen time with a Productive vs. Distracting ratio bar.
 */
class UsageSummaryWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val summary = withContext(Dispatchers.IO) {
            runCatching {
                val db = GemVaultDatabase.getInstance(context)
                val today = LocalDate.now()
                val live = if (UsageStatsStitcher.hasUsageAccess(context)) {
                    UsageStatsStitcher.queryAndStitchForDay(context, today)
                } else {
                    emptyMap()
                }
                if (live.isNotEmpty()) {
                    AppCategoryClassifier.ensureDefaultsSeeded(db.appCategoryDao())
                    val categories = db.appCategoryDao().observeAll().first().associateBy { it.packageName }
                    var prodMs = 0L
                    var distMs = 0L
                    var otherMs = 0L
                    for (entry in live.values) {
                        when (AppCategoryClassifier.resolveBucket(entry.packageName, categories, context)) {
                            AppBucket.PRODUCTIVE -> prodMs += entry.foregroundMs
                            AppBucket.DISTRACTING -> distMs += entry.foregroundMs
                            AppBucket.OTHERS -> otherMs += entry.foregroundMs
                        }
                    }
                    UsageWidgetSnapshot(
                        totalMs = prodMs + distMs + otherMs,
                        productiveMs = prodMs,
                        distractingMs = distMs,
                        othersMs = otherMs
                    )
                } else {
                    val snapshots = db.dailyUsageSnapshotDao().observeForDay(today.toString()).first()
                    if (snapshots.isNotEmpty()) {
                        UsageWidgetSnapshot(
                            totalMs = snapshots.sumOf { it.foregroundMs },
                            productiveMs = snapshots.filter { it.bucketSnapshot == AppBucket.PRODUCTIVE }
                                .sumOf { it.foregroundMs },
                            distractingMs = snapshots.filter { it.bucketSnapshot == AppBucket.DISTRACTING }
                                .sumOf { it.foregroundMs },
                            othersMs = snapshots.filter { it.bucketSnapshot == AppBucket.OTHERS }
                                .sumOf { it.foregroundMs }
                        )
                    } else {
                        UsageWidgetSnapshot(0L, 0L, 0L, 0L)
                    }
                }
            }.getOrElse { UsageWidgetSnapshot(0L, 0L, 0L, 0L) }
        }

        val ratioBitmap = drawStackedBarBitmap(
            productiveMs = summary.productiveMs,
            distractingMs = summary.distractingMs,
            othersMs = summary.othersMs
        )
        val openInsightsAction = actionStartActivity<MainActivity>(
            actionParametersOf(
                ActionParameters.Key<String>(MainActivity.EXTRA_OPEN_ROUTE) to "insights"
            )
        )

        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(ColorProvider(Color(0xFF0A0B0A)))
                    .cornerRadius(20.dp)
                    .padding(14.dp)
                    .clickable(openInsightsAction),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Horizontal.Start,
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Text(
                        text = "SCREEN TIME TODAY",
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF9DA89D)),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Spacer(modifier = GlanceModifier.height(4.dp))

                Text(
                    text = formatCompactDurationMs(summary.totalMs),
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFF3F6F2)),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                )

                Spacer(modifier = GlanceModifier.height(10.dp))

                Image(
                    provider = ImageProvider(ratioBitmap),
                    contentDescription = "Productive versus distracting usage bar",
                    modifier = GlanceModifier.fillMaxWidth().height(12.dp)
                )

                Spacer(modifier = GlanceModifier.height(8.dp))

                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Horizontal.Start
                ) {
                    Text(
                        text = "● Prod ${formatCompactDurationMs(summary.productiveMs)}   ",
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF22C55E)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = "● Dist ${formatCompactDurationMs(summary.distractingMs)}",
                        style = TextStyle(
                            color = ColorProvider(Color(0xFFFF8C24)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
        }
    }

    private fun drawStackedBarBitmap(
        productiveMs: Long,
        distractingMs: Long,
        othersMs: Long
    ): Bitmap {
        val width = 480
        val height = 24
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val total = (productiveMs + distractingMs + othersMs).coerceAtLeast(1L)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#232723")
        }
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 12f, 12f, bgPaint)

        if (productiveMs + distractingMs + othersMs <= 0L) return bitmap

        var x = 0f
        val segments = listOf(
            productiveMs to "#22C55E",
            distractingMs to "#FF8C24",
            othersMs to "#64748B"
        )
        segments.forEach { (value, hex) ->
            if (value > 0L) {
                val segW = (value.toFloat() / total.toFloat()) * width.toFloat()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.parseColor(hex)
                }
                canvas.drawRect(x, 0f, (x + segW).coerceAtMost(width.toFloat()), height.toFloat(), paint)
                x += segW
            }
        }
        return bitmap
    }

    private data class UsageWidgetSnapshot(
        val totalMs: Long,
        val productiveMs: Long,
        val distractingMs: Long,
        val othersMs: Long
    )
}

class UsageSummaryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UsageSummaryWidget()
}
