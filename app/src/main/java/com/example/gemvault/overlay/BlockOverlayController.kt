package com.example.gemvault.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.MainActivity
import com.example.gemvault.R
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.blocker.StudyModeExitAction
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusEngineCoordinator
import com.example.gemvault.focus.FocusSessionEngine
import com.example.gemvault.ui.common.formatCompactDurationMs
import com.example.gemvault.ui.theme.GemVaultPalette
import com.example.gemvault.ui.theme.GemVaultTheme
import com.example.gemvault.ui.theme.TABULAR_NUMBERS_FEATURE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong

/**
 * Holds a weak reference to the active AccessibilityService so [BlockOverlayController]
 * can render `TYPE_ACCESSIBILITY_OVERLAY` without requiring `SYSTEM_ALERT_WINDOW`.
 */
object AccessibilityOverlayBridge {
    @Volatile
    private var serviceRef: WeakReference<AccessibilityService>? = null

    fun attach(service: AccessibilityService) {
        serviceRef = WeakReference(service)
    }

    fun detach(service: AccessibilityService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
        }
    }

    fun getService(): AccessibilityService? = serviceRef?.get()
}

sealed interface BlockOverlayPayload {
    val packageName: String
    val appName: String

    data class CalmHardBlock(
        override val packageName: String,
        override val appName: String,
        val isFocusModeBlock: Boolean,
        val titleOverride: String? = null,
        val subtitleOverride: String? = null,
        val showYouTubeStudyPrompt: Boolean = true,
        val emergencyUsesRemaining: Int = 0,
        val softBackExit: Boolean = false,
        val softBackSurfaceKey: String = packageName,
        val softBackPauseMedia: Boolean = true,
        val stayActionLabel: String? = null
    ) : BlockOverlayPayload

    data class MindfulPause(
        override val packageName: String,
        override val appName: String,
        val openCountToday: Int,
        val remainingBudgetMs: Long
    ) : BlockOverlayPayload
}

/**
 * Hosts full-screen Compose blocking & Mindful Pause breathing overlays inside [WindowManager]
 * using a dedicated [OverlayComposeLifecycleOwner]. Prefers `TYPE_ACCESSIBILITY_OVERLAY` and
 * falls back automatically to `TYPE_APPLICATION_OVERLAY` when `Settings.canDrawOverlays` is true.
 */
class BlockOverlayController(
    private val context: Context,
    private val onStayInFocus: (packageName: String) -> Unit,
    private val onContinueMindfulPass: (packageName: String) -> Unit,
    private val onOpenYouTubeStudySettings: () -> Unit,
    private val onUseEmergencyPass: (packageName: String) -> Unit = {},
    private val onSoftBackExit: (payload: BlockOverlayPayload.CalmHardBlock) -> Unit = {
        navigateHome(context.applicationContext)
    },
    private val beforeShowCheck: (packageName: String) -> Boolean = { true }
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentWindowManager: WindowManager? = null
    private var overlayRootView: View? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayComposeLifecycleOwner? = null
    private var activePayload by mutableStateOf<BlockOverlayPayload?>(null)
    @Volatile
    private var showingPayload: BlockOverlayPayload? = null
    private val showGeneration = AtomicLong(0L)
    @Volatile
    private var pendingShowRunnable: Runnable? = null

    val isShowing: Boolean get() = showingPayload != null

    fun isShowingForPackage(packageName: String): Boolean =
        showingPayload?.packageName == packageName

    fun isShowingHardBlockForPackage(packageName: String): Boolean {
        val current = showingPayload
        return current is BlockOverlayPayload.CalmHardBlock &&
            current.packageName == packageName &&
            !current.softBackExit
    }

    fun cancelPendingShow() {
        showGeneration.incrementAndGet()
        pendingShowRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingShowRunnable = null
    }

    fun show(payload: BlockOverlayPayload) {
        val gen = showGeneration.incrementAndGet()
        pendingShowRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingShowRunnable = null
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val runnable = Runnable {
                pendingShowRunnable = null
                if (showGeneration.get() != gen) return@Runnable
                if (overlayRootView == null && !beforeShowCheck(payload.packageName)) return@Runnable
                showInternal(payload)
            }
            pendingShowRunnable = runnable
            mainHandler.post(runnable)
        } else {
            if (overlayRootView == null && !beforeShowCheck(payload.packageName)) return
            showInternal(payload)
        }
    }

    private fun showInternal(payload: BlockOverlayPayload) {
        if (overlayRootView != null) {
            showingPayload = payload
            activePayload = payload
            return
        }

        val accessibilityService = AccessibilityOverlayBridge.getService()
        val attachCandidates = buildList {
            if (accessibilityService != null) {
                add(accessibilityService to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
            }
            if (Settings.canDrawOverlays(appContext)) {
                add(appContext to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
        }
        if (attachCandidates.isEmpty()) {
            handleAttachFailure(payload)
            return
        }

        showingPayload = payload
        activePayload = payload

        for ((hostContext, windowType) in attachCandidates) {
            val themedContext = ContextThemeWrapper(hostContext, R.style.Theme_GemVault)
            val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            val owner = OverlayComposeLifecycleOwner()
            val container = object : FrameLayout(themedContext) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                            val current = showingPayload
                            dismissInternal()
                            if (current is BlockOverlayPayload.CalmHardBlock && current.softBackExit) {
                                onSoftBackExit(current)
                            } else {
                                navigateHome(appContext)
                            }
                        }
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }.apply {
                isFocusable = true
                isFocusableInTouchMode = true
            }

            val view = ComposeView(themedContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    GemVaultTheme(darkTheme = true) {
                        when (val item = activePayload) {
                            is BlockOverlayPayload.CalmHardBlock -> {
                                CalmLockOverlayContent(
                                    payload = item,
                                    onStayInFocus = {
                                        cancelPendingShow()
                                        dismissInternal()
                                        dispatchExitForPayload(item)
                                    },
                                    onOpenYouTubeStudy = {
                                        cancelPendingShow()
                                        dismissInternal()
                                        onOpenYouTubeStudySettings()
                                    },
                                    onUseEmergencyPass = {
                                        cancelPendingShow()
                                        dismissInternal()
                                        onUseEmergencyPass(item.packageName)
                                    }
                                )
                            }
                            is BlockOverlayPayload.MindfulPause -> {
                                key(item) {
                                    MindfulPauseOverlayContent(
                                        payload = item,
                                        onCloseAndStayFocused = {
                                            cancelPendingShow()
                                            dismissInternal()
                                            onStayInFocus(item.packageName)
                                        },
                                        onContinuePass = {
                                            cancelPendingShow()
                                            dismissInternal()
                                            onContinueMindfulPass(item.packageName)
                                        }
                                    )
                                }
                            }
                            null -> Unit
                        }
                    }
                }
            }

            owner.attachTo(view)
            container.setViewTreeLifecycleOwner(owner)
            container.setViewTreeViewModelStoreOwner(owner)
            container.setViewTreeSavedStateRegistryOwner(owner)
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            val added = runCatching {
                wm.addView(container, params)
            }.isSuccess

            if (added) {
                currentWindowManager = wm
                overlayRootView = container
                composeView = view
                lifecycleOwner = owner
                container.requestFocus()
                return
            } else {
                owner.detach()
            }
        }

        // Zero silent failures: if no overlay could attach, route soft-back or physically kick out via HOME.
        showingPayload = null
        activePayload = null
        handleAttachFailure(payload)
    }

    private fun handleAttachFailure(payload: BlockOverlayPayload) {
        if (payload is BlockOverlayPayload.CalmHardBlock && payload.softBackExit) {
            onSoftBackExit(payload)
        } else {
            navigateHome(appContext)
        }
    }

    internal fun dispatchExitForPayload(payload: BlockOverlayPayload) {
        if (payload is BlockOverlayPayload.CalmHardBlock && payload.softBackExit) {
            onSoftBackExit(payload)
        } else {
            onStayInFocus(payload.packageName)
        }
    }

    fun dismiss() {
        cancelPendingShow()
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismissInternal() }
        } else {
            dismissInternal()
        }
    }

    private fun dismissInternal() {
        cancelPendingShow()
        val root = overlayRootView
        val cView = composeView
        val owner = lifecycleOwner
        val wm = currentWindowManager
        overlayRootView = null
        composeView = null
        lifecycleOwner = null
        currentWindowManager = null
        showingPayload = null
        activePayload = null
        cView?.let {
            it.animate().cancel()
            it.clearAnimation()
        }
        root?.let {
            it.animate().cancel()
            it.clearAnimation()
        }
        if (root != null && wm != null) {
            runCatching { wm.removeViewImmediate(root) }
        }
        owner?.detach()
    }

    companion object {
        fun pauseMediaPlayback(context: Context) {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val eventTime = SystemClock.uptimeMillis()
            runCatching {
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0)
                )
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0)
                )
            }
        }

        fun performSoftBackOrHome(
            context: Context,
            action: StudyModeExitAction,
            pauseMedia: Boolean = true,
            performPause: () -> Unit = { pauseMediaPlayback(context) },
            performBack: () -> Boolean = {
                val service = AccessibilityOverlayBridge.getService()
                service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
            },
            performHome: () -> Unit = { navigateHome(context) }
        ): StudyModeExitAction {
            if (action == StudyModeExitAction.BACK_AND_PAUSE) {
                if (pauseMedia) {
                    performPause()
                }
                if (performBack()) {
                    return StudyModeExitAction.BACK_AND_PAUSE
                }
            }
            performHome()
            return StudyModeExitAction.FALLBACK_HOME
        }

        fun navigateHome(context: Context) {
            val activeFocus = FocusEngineCoordinator.getInstance(context).runtimeState.value
            if (activeFocus != null &&
                !activeFocus.isBreakActive &&
                activeFocus.config.ultraFocus.blockHomeScreen
            ) {
                val focusIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    putExtra(EXTRA_OPEN_TAB, "focus")
                }
                if (runCatching { context.startActivity(focusIntent) }.isSuccess) {
                    return
                }
            }
            val service = AccessibilityOverlayBridge.getService()
            if (service != null) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            } else {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                runCatching { context.startActivity(homeIntent) }
            }
        }

        fun openGemVaultBlocks(context: Context) {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_TAB, "blocks")
            }
            runCatching { context.startActivity(intent) }
        }

        const val EXTRA_OPEN_TAB = "extra_open_tab"
    }
}

@Composable
private fun CalmLockOverlayContent(
    payload: BlockOverlayPayload.CalmHardBlock,
    onStayInFocus: () -> Unit,
    onOpenYouTubeStudy: () -> Unit,
    onUseEmergencyPass: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val coordinator = remember(context) { FocusEngineCoordinator.getInstance(context) }
    var countdownText by remember { mutableStateOf("00:00") }

    LaunchedEffect(payload) {
        while (true) {
            val runtime = coordinator.runtimeState.value
            countdownText = if (payload.isFocusModeBlock && runtime != null) {
                val ms = if (runtime.config.mode == FocusMode.STOPWATCH && !runtime.isBreakActive) {
                    runtime.phaseElapsedMs
                } else {
                    runtime.remainingPhaseMs
                }
                FocusSessionEngine.formatImmersionTimer(ms)
            } else {
                val now = LocalDateTime.now()
                val midnight = LocalDate.now().plusDays(1).atStartOfDay()
                val msUntilMidnight = Duration.between(now, midnight).toMillis().coerceAtLeast(0L)
                FocusSessionEngine.formatImmersionTimer(msUntilMidnight)
            }
            delay(1000L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GemVaultPalette.ForestGlowTop,
                        GemVaultPalette.ObsidianCanvas,
                        GemVaultPalette.ObsidianCanvas
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    modifier = Modifier.size(76.dp),
                    shape = CircleShape,
                    color = GemVaultPalette.SegmentedPillFill,
                    border = BorderStroke(1.5.dp, GemVaultPalette.LeafGreen)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (payload.isFocusModeBlock) Icons.Rounded.Lock else Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = GemVaultPalette.AuroraGreen,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = payload.titleOverride ?: if (payload.isFocusModeBlock) {
                        "${payload.appName} is blocked during focus"
                    } else {
                        "Daily limit reached"
                    },
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 26.sp,
                        lineHeight = 32.sp,
                        color = GemVaultPalette.TextPrimaryDark
                    ),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = payload.subtitleOverride ?: if (payload.isFocusModeBlock) {
                        "Time remaining in focus session"
                    } else {
                        "${payload.appName} budget resets at midnight"
                    },
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 14.sp,
                        color = GemVaultPalette.TextSecondaryDark
                    ),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = countdownText,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 52.sp,
                        color = Color.White,
                        fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                    )
                )

                if (payload.showYouTubeStudyPrompt && payload.packageName == ShortsDetectionRules.YOUTUBE_PACKAGE) {
                    Spacer(modifier = Modifier.height(24.dp))
                    Surface(
                        onClick = onOpenYouTubeStudy,
                        shape = RoundedCornerShape(18.dp),
                        color = GemVaultPalette.SurfaceCardL1,
                        border = BorderStroke(1.dp, GemVaultPalette.CardHairline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayCircle,
                                contentDescription = null,
                                tint = GemVaultPalette.AuroraGreen,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Want to study on YouTube? Block shorts & distracting channels",
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = GemVaultPalette.TextPrimaryDark
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = GemVaultPalette.AuroraGreen
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStayInFocus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(100.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GemVaultPalette.PaleSageCircle,
                        contentColor = GemVaultPalette.ObsidianCanvas
                    )
                ) {
                    Text(
                        text = payload.stayActionLabel ?: "Stay in Focus",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    )
                }

                if (!payload.isFocusModeBlock && payload.emergencyUsesRemaining > 0) {
                    OutlinedButton(
                        onClick = onUseEmergencyPass,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(100.dp),
                        border = BorderStroke(1.dp, GemVaultPalette.CardHairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = GemVaultPalette.TextSecondaryDark
                        )
                    ) {
                        Text(
                            text = "Emergency Use (${payload.emergencyUsesRemaining} left · +5m)",
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                                fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MindfulPauseOverlayContent(
    payload: BlockOverlayPayload.MindfulPause,
    onCloseAndStayFocused: () -> Unit,
    onContinuePass: () -> Unit
) {
    val breathScale = remember { Animatable(0.55f) }
    var breathLabel by remember { mutableStateOf("Breathe in…") }
    var secondsLeft by remember { mutableIntStateOf(4) }
    var canContinue by remember { mutableStateOf(false) }

    LaunchedEffect(payload) {
        canContinue = false
        secondsLeft = 4
        breathLabel = "Breathe in…"
        breathScale.snapTo(0.55f)
        // 4-second breathing cycle: 2s inhale expand + 2s exhale contract
        launchCountdownAndBreath(
            onTickSec = { secondsLeft = it },
            onFinished = { canContinue = true }
        )
        breathLabel = "Breathe in…"
        breathScale.animateTo(
            targetValue = 1.0f,
            animationSpec = tween(durationMillis = 2000, easing = FastOutSlowInEasing)
        )
        breathLabel = "Breathe out…"
        breathScale.animateTo(
            targetValue = 0.60f,
            animationSpec = tween(durationMillis = 2000, easing = FastOutSlowInEasing)
        )
        canContinue = true
        secondsLeft = 0
        breathLabel = "Ready to decide"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GemVaultPalette.ForestGlowTop,
                        GemVaultPalette.ObsidianCanvas,
                        GemVaultPalette.ObsidianCanvas
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Mindful Pause",
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        color = GemVaultPalette.TextPrimaryDark
                    )
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Opening ${payload.appName}",
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 15.sp,
                        color = GemVaultPalette.TextSecondaryDark
                    )
                )
            }

            // 4-second animated breathing ring
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.size(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val maxRadius = size.minDimension / 2f - 10.dp.toPx()
                        val ringRadius = maxRadius * breathScale.value
                        drawCircle(
                            color = GemVaultPalette.SegmentedPillFill.copy(alpha = 0.5f),
                            radius = ringRadius,
                            center = Offset(size.width / 2f, size.height / 2f)
                        )
                        drawCircle(
                            color = GemVaultPalette.LeafGreen,
                            radius = ringRadius,
                            center = Offset(size.width / 2f, size.height / 2f),
                            style = Stroke(width = 6.dp.toPx())
                        )
                    }
                    Text(
                        text = breathLabel,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            color = Color.White
                        )
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = GemVaultPalette.SurfaceCardL1,
                    border = BorderStroke(1.dp, GemVaultPalette.CardHairline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${payload.openCountToday}",
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = GemVaultPalette.DistractingOrange,
                                    fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                                )
                            )
                            Text(
                                text = "Opens today",
                                style = TextStyle(fontSize = 11.sp, color = GemVaultPalette.TextSecondaryDark)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(28.dp)
                                .background(GemVaultPalette.CardHairline)
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = formatCompactDurationMs(payload.remainingBudgetMs),
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = GemVaultPalette.AuroraGreen,
                                    fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                                )
                            )
                            Text(
                                text = "Budget left",
                                style = TextStyle(fontSize = 11.sp, color = GemVaultPalette.TextSecondaryDark)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onCloseAndStayFocused,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(100.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GemVaultPalette.PaleSageCircle,
                        contentColor = GemVaultPalette.ObsidianCanvas
                    )
                ) {
                    Text(
                        text = "Close & Stay Focused",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    )
                }

                OutlinedButton(
                    onClick = onContinuePass,
                    enabled = canContinue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(100.dp),
                    border = BorderStroke(
                        1.dp,
                        if (canContinue) GemVaultPalette.CardHairline else Color.Transparent
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = GemVaultPalette.TextSecondaryDark,
                        disabledContentColor = GemVaultPalette.TextMutedDark
                    )
                ) {
                    Text(
                        text = if (canContinue) {
                            "Continue (5 min)"
                        } else {
                            "Take a breath (${secondsLeft}s)"
                        },
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                        )
                    )
                }
            }
        }
    }
}

private fun CoroutineScope.launchCountdownAndBreath(
    onTickSec: (Int) -> Unit,
    onFinished: () -> Unit
) {
    launch {
        for (sec in 4 downTo 1) {
            onTickSec(sec)
            delay(1000L)
        }
        onTickSec(0)
        onFinished()
    }
}
