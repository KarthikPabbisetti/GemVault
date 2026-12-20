package com.example.gemvault.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.gemvault.MainActivity
import com.example.gemvault.R
import com.example.gemvault.data.local.UserPreferencesRepository
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.AmbientTrack
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionEngine
import com.example.gemvault.focus.PomodoroPhase
import com.example.gemvault.overlay.FloatingMiniTimerController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service (`specialUse`) owning the monotonic focus countdown loop, live notification
 * (with Android 16 `ProgressStyle` & `setShortCriticalText`), and the collapsible floating
 * mini-timer pill when GemVault moves to the background.
 */
class FocusEngineService : LifecycleService() {

    private lateinit var coordinator: FocusEngineCoordinator
    private lateinit var notificationManager: NotificationManager
    private lateinit var floatingController: FloatingMiniTimerController

    private var tickerJob: Job? = null
    private var lastNotificationSec: Long = -1L

    override fun onCreate() {
        super.onCreate()
        isRunning.set(true)
        coordinator = FocusEngineCoordinator.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        floatingController = FloatingMiniTimerController(
            context = this,
            onTogglePause = {
                lifecycleScope.launch { togglePauseAndSyncAudio() }
            },
            onOpenApp = {
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(openIntent)
            }
        )
        ensureChannel()
        observeOverlayVisibility()
    }

    private suspend fun togglePauseAndSyncAudio() {
        val updated = coordinator.togglePause() ?: return
        val prefs = runCatching {
            UserPreferencesRepository.create(applicationContext).userPreferences.first()
        }.getOrNull()
        val selectedTrack = prefs?.selectedAudioId ?: AmbientTrack.NONE.id
        if (AmbientTrack.fromId(selectedTrack) != AmbientTrack.NONE) {
            if (updated.isPaused || updated.isBreakActive) {
                AmbientAudioService.pause(this@FocusEngineService)
            } else {
                AmbientAudioService.playTrack(
                    this@FocusEngineService,
                    selectedTrack,
                    prefs?.ambientAudioVolume ?: 0.65f
                )
            }
        }
        updateNotification(updated)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val initialState = coordinator.runtimeState.value
        promoteForeground(initialState)

        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> {
                if (coordinator.runtimeState.value != null) {
                    startTickerLoop()
                    lifecycleScope.launch { togglePauseAndSyncAudio() }
                } else {
                    stopSelfSafely()
                }
            }
            ACTION_STOP_SESSION -> {
                lifecycleScope.launch {
                    coordinator.stopSession(completedNaturally = false)
                    if (coordinator.runtimeState.value == null) {
                        AmbientAudioService.stop(this@FocusEngineService)
                        stopSelfSafely()
                    }
                }
            }
            ACTION_SYNC -> {
                startTickerLoop()
            }
            else -> {
                if (initialState == null) {
                    stopSelfSafely()
                } else {
                    startTickerLoop()
                }
            }
        }
        return START_STICKY
    }

    private fun observeOverlayVisibility() {
        lifecycleScope.launch {
            combine(
                coordinator.runtimeState,
                coordinator.isAppInForeground
            ) { state, inForeground ->
                state to inForeground
            }.collect { (state, inForeground) ->
                if (state == null) {
                    floatingController.hide()
                } else if (!inForeground) {
                    floatingController.showOrUpdate(state)
                } else {
                    floatingController.hide()
                }
            }
        }
    }

    private fun startTickerLoop() {
        if (tickerJob?.isActive == true) return
        tickerJob = lifecycleScope.launch {
            var lastIsBreakActive: Boolean? = coordinator.runtimeState.value?.isBreakActive
            var lastIsPaused: Boolean? = null
            var lastModeLabel: String? = null
            var lastIsStrict: Boolean? = null
            while (true) {
                val state = coordinator.tick()
                if (state == null) {
                    AmbientAudioService.stop(this@FocusEngineService)
                    stopSelfSafely()
                    break
                }
                if (lastIsBreakActive != null && state.isBreakActive != lastIsBreakActive) {
                    val prefs = runCatching {
                        UserPreferencesRepository.create(applicationContext).userPreferences.first()
                    }.getOrNull()
                    val selectedTrack = prefs?.selectedAudioId ?: AmbientTrack.NONE.id
                    if (AmbientTrack.fromId(selectedTrack) != AmbientTrack.NONE) {
                        if (state.isBreakActive) {
                            AmbientAudioService.pause(this@FocusEngineService)
                        } else if (!state.isPaused) {
                            AmbientAudioService.playTrack(
                                this@FocusEngineService,
                                selectedTrack,
                                prefs?.ambientAudioVolume ?: 0.65f
                            )
                        }
                    }
                }
                lastIsBreakActive = state.isBreakActive
                val displayMs = if (state.config.mode == FocusMode.STOPWATCH && !state.isBreakActive) {
                    state.phaseElapsedMs
                } else {
                    state.remainingPhaseMs
                }
                val secBucket = (displayMs + 999L) / 1000L
                val isStrict = state.config.ultraFocus.strictMode
                if (secBucket != lastNotificationSec ||
                    state.isPaused != lastIsPaused ||
                    state.modeLabel != lastModeLabel ||
                    isStrict != lastIsStrict
                ) {
                    lastNotificationSec = secBucket
                    lastIsPaused = state.isPaused
                    lastModeLabel = state.modeLabel
                    lastIsStrict = isStrict
                    updateNotification(state)
                }
                if (!coordinator.isAppInForeground.value) {
                    floatingController.showOrUpdate(state)
                }
                delay(500L)
            }
        }
    }

    private fun promoteForeground(state: FocusRuntimeState?) {
        val notification = buildNotification(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: FocusRuntimeState) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: FocusRuntimeState?): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        if (state == null) {
            return NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("GemVault Focus")
                .setContentText("Preparing focus session…")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openIntent)
                .build()
        }

        val displayMs = if (state.config.mode == FocusMode.STOPWATCH && !state.isBreakActive) {
            state.phaseElapsedMs
        } else {
            state.remainingPhaseMs
        }
        val formattedTime = FocusSessionEngine.formatImmersionTimer(displayMs)
        val criticalShort = FocusSessionEngine.formatCompactCriticalText(displayMs)
        val statusSuffix = if (state.isPaused) " · Paused" else ""
        val title = "${state.modeLabel}$statusSuffix"
        val body = "${state.config.tagName} • $formattedTime"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openIntent)

        if (state.canPause) {
            val pauseIntent = PendingIntent.getForegroundService(
                this,
                11,
                Intent(this, FocusEngineService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(
                0,
                if (state.isPaused) "Resume" else "Pause",
                pauseIntent
            )
        }

        if (state.canQuitEarly) {
            val stopIntent = PendingIntent.getForegroundService(
                this,
                12,
                Intent(this, FocusEngineService::class.java).apply { action = ACTION_STOP_SESSION },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "Stop", stopIntent)
        }

        val progressPermille = (state.progressFraction * 1000f).toInt().coerceIn(0, 1000)

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(criticalShort)
            val progressStyle = buildAndroid16ProgressStyle(state, progressPermille)
            builder.setStyle(progressStyle)
        } else {
            if (state.config.mode != FocusMode.STOPWATCH || state.isBreakActive) {
                builder.setProgress(1000, progressPermille, false)
            }
        }

        return builder.build()
    }

    private fun buildAndroid16ProgressStyle(
        state: FocusRuntimeState,
        progressPermille: Int
    ): NotificationCompat.ProgressStyle {
        val style = NotificationCompat.ProgressStyle()
        if (state.config.mode == FocusMode.POMODORO) {
            val totalRounds = state.config.pomodoroTotalRounds.coerceAtLeast(1)
            val segLen = 100
            val segments = (1..totalRounds).map { round ->
                val segColor = when {
                    round < state.currentRound -> AndroidColor.parseColor("#7ED957")
                    round == state.currentRound && state.pomodoroPhase == PomodoroPhase.FOCUS ->
                        AndroidColor.parseColor("#8EE065")
                    round == state.currentRound -> AndroidColor.parseColor("#FFE033")
                    else -> AndroidColor.parseColor("#34472E")
                }
                NotificationCompat.ProgressStyle.Segment(segLen).setColor(segColor)
            }
            val points = (1 until totalRounds).map { round ->
                NotificationCompat.ProgressStyle.Point(round * segLen)
                    .setColor(AndroidColor.WHITE)
            }
            val totalScale = totalRounds * segLen
            val completedRoundsBase = (state.currentRound - 1).coerceAtLeast(0) * segLen
            val currentRoundProgress = ((progressPermille / 1000f) * segLen).toInt()
            style.setProgressSegments(segments)
            if (points.isNotEmpty()) {
                style.setProgressPoints(points)
            }
            style.setProgress((completedRoundsBase + currentRoundProgress).coerceIn(0, totalScale))
        } else {
            val segments = listOf(
                NotificationCompat.ProgressStyle.Segment(1000)
                    .setColor(
                        if (state.config.ultraFocus.strictMode) {
                            AndroidColor.parseColor("#FFE033")
                        } else {
                            AndroidColor.parseColor("#7ED957")
                        }
                    )
            )
            style.setProgressSegments(segments)
            style.setProgress(progressPermille)
        }
        return style
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Active Focus Timer",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Displays your live focus countdown and strict mode status."
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun stopSelfSafely() {
        tickerJob?.cancel()
        floatingController.hide()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isRunning.set(false)
        tickerJob?.cancel()
        floatingController.hide()
        super.onDestroy()
    }

    companion object {
        val isRunning = AtomicBoolean(false)
        private const val CHANNEL_ID = "gemvault_focus_live"
        private const val NOTIFICATION_ID = 4201

        const val ACTION_SYNC = "com.example.gemvault.action.FOCUS_SYNC"
        const val ACTION_TOGGLE_PAUSE = "com.example.gemvault.action.FOCUS_TOGGLE_PAUSE"
        const val ACTION_STOP_SESSION = "com.example.gemvault.action.FOCUS_STOP"

        fun startOrSync(context: Context) {
            val intent = Intent(context, FocusEngineService::class.java).apply {
                action = ACTION_SYNC
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, FocusEngineService::class.java))
            }
        }
    }
}
