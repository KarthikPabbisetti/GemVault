package com.example.gemvault.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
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
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.gemvault.MainActivity
import com.example.gemvault.data.local.GemVaultDatabase
import com.example.gemvault.data.local.StreakCalculator
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.ui.common.formatCompactMinutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Glance widget showing today's focus progress ring, streak flame count,
 * and a 1-tap `Start Focus` action launching [MainActivity].
 */
class FocusStreakWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = withContext(Dispatchers.IO) {
            runCatching {
                val db = GemVaultDatabase.getInstance(context)
                val todayDate = LocalDate.now()
                val today = todayDate.toString()
                val focusedMs = db.focusSessionDao().getTotalFocusedMsForDay(today)
                val prefs = UserPreferencesRepository.create(context).userPreferences.first()
                val streakDao = db.streakRecordDao()
                val recent = streakDao.observeRecent(2).first().associateBy { it.dayKey }
                val latest = streakDao.observeLatest().first()
                val streak = StreakCalculator.computeEffectiveDisplayStreak(
                    recordsByDay = recent,
                    latestRecord = latest,
                    today = todayDate
                )
                FocusWidgetSnapshot(
                    focusedMinutes = (focusedMs / 60_000L).toInt(),
                    goalMinutes = prefs.dailyFocusGoalMinutes.coerceAtLeast(15),
                    streakDays = streak
                )
            }.getOrElse { FocusWidgetSnapshot(0, 480, 0) }
        }

        val progress = (data.focusedMinutes.toFloat() / data.goalMinutes.toFloat()).coerceIn(0f, 1f)
        val ringBitmap = drawProgressRingBitmap(progress)
        val startFocusParams = actionParametersOf(
            ActionParameters.Key<Boolean>(EXTRA_START_FOCUS) to true
        )
        val openHomeAction = actionStartActivity<MainActivity>()
        val startFocusAction = actionStartActivity<MainActivity>(startFocusParams)

        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(ColorProvider(Color(0xFF0A0B0A)))
                    .cornerRadius(20.dp)
                    .padding(14.dp)
                    .clickable(openHomeAction),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Image(
                        provider = ImageProvider(ringBitmap),
                        contentDescription = "Focus progress ring",
                        modifier = GlanceModifier.size(62.dp)
                    )
                    Spacer(modifier = GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = "🔥 ${data.streakDays}d streak",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFFFF8C24)),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(modifier = GlanceModifier.height(3.dp))
                        Text(
                            text = "${formatCompactMinutes(data.focusedMinutes)} focused",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFFF3F6F2)),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "Goal ${formatCompactMinutes(data.goalMinutes)}",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF9DA89D)),
                                fontSize = 12.sp
                            )
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.height(10.dp))

                Button(
                    text = "▶ Start Focus",
                    onClick = startFocusAction,
                    modifier = GlanceModifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = ColorProvider(Color(0xFF7ED957)),
                        contentColor = ColorProvider(Color(0xFF0A0B0A))
                    )
                )
            }
        }
    }

    private fun drawProgressRingBitmap(progress: Float): Bitmap {
        val size = 144
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = 14f
        val pad = stroke / 2f + 4f
        val rect = RectF(pad, pad, size - pad, size - pad)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#34472E")
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)

        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#8EE065")
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        val sweep = (progress * 360f).coerceAtLeast(if (progress > 0f) 10f else 0f)
        canvas.drawArc(rect, -90f, sweep, false, arcPaint)

        val pct = "${(progress * 100f).roundToInt()}%"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val yPos = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(pct, size / 2f, yPos, textPaint)
        return bitmap
    }

    private data class FocusWidgetSnapshot(
        val focusedMinutes: Int,
        val goalMinutes: Int,
        val streakDays: Int
    )

    companion object {
        const val EXTRA_START_FOCUS = "extra_start_focus"
    }
}

class FocusStreakWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FocusStreakWidget()
}
