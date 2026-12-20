package com.example.gemvault.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.data.local.model.FocusMode
import com.example.gemvault.focus.FocusRuntimeState
import com.example.gemvault.focus.FocusSessionEngine
import com.example.gemvault.ui.theme.TABULAR_NUMBERS_FEATURE
import kotlin.math.roundToInt

/**
 * Collapsible, vertically draggable floating mini-timer pill docked to the left edge
 * when GemVault moves to the background during an active focus session.
 */
class FloatingMiniTimerController(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onOpenApp: () -> Unit
) {
    private val windowManager =
        context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayComposeLifecycleOwner? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null

    private var runtimeState by mutableStateOf<FocusRuntimeState?>(null)
    private var isCollapsed by mutableStateOf(false)

    fun showOrUpdate(state: FocusRuntimeState) {
        runtimeState = state
        if (!Settings.canDrawOverlays(context)) {
            return
        }
        if (composeView != null) {
            return
        }

        val density = context.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = (180f * density).roundToInt()
        }

        val owner = OverlayComposeLifecycleOwner()
        val view = ComposeView(context.applicationContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val active = runtimeState
                if (active != null) {
                    FloatingMiniTimerPill(
                        state = active,
                        isCollapsed = isCollapsed,
                        onToggleCollapse = { collapsed ->
                            isCollapsed = collapsed
                            recomputeOverlaySize()
                        },
                        onTogglePause = onTogglePause,
                        onOpenApp = onOpenApp,
                        onDragDeltaY = { deltaY ->
                            val currentParams = overlayLayoutParams ?: return@FloatingMiniTimerPill
                            val maxY = (context.resources.displayMetrics.heightPixels - 160)
                                .coerceAtLeast(100)
                            currentParams.y = (currentParams.y + deltaY.roundToInt()).coerceIn(40, maxY)
                            runCatching { windowManager.updateViewLayout(this, currentParams) }
                        }
                    )
                }
            }
        }

        owner.attachTo(view)
        runCatching {
            windowManager.addView(view, params)
            composeView = view
            lifecycleOwner = owner
            overlayLayoutParams = params
        }.onFailure {
            owner.detach()
        }
    }

    private fun recomputeOverlaySize() {
        val view = composeView ?: return
        val params = overlayLayoutParams ?: return
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    fun hide() {
        val view = composeView
        val owner = lifecycleOwner
        composeView = null
        lifecycleOwner = null
        overlayLayoutParams = null
        isCollapsed = false
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        owner?.detach()
    }
}

@Composable
private fun FloatingMiniTimerPill(
    state: FocusRuntimeState,
    isCollapsed: Boolean,
    onToggleCollapse: (Boolean) -> Unit,
    onTogglePause: () -> Unit,
    onOpenApp: () -> Unit,
    onDragDeltaY: (Float) -> Unit
) {
    val pillBackground = Color(0xFF1E3A18)
    val innerDarkGreen = Color(0xFF12240E)
    val leafAccent = Color(0xFF8EE065)
    val strictGold = Color(0xFFFFE033)
    val pillBorder = Color(0xFF3E6334)
    val shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)

    val displayMs = if (state.config.mode == FocusMode.STOPWATCH && !state.isBreakActive) {
        state.phaseElapsedMs
    } else {
        state.remainingPhaseMs
    }
    val formatted = FocusSessionEngine.formatImmersionTimer(displayMs)
    val subtitle = when {
        state.isPaused -> "Paused"
        state.isBreakActive -> "Break remaining"
        state.config.mode == FocusMode.STOPWATCH -> "Focused time"
        else -> "Time remaining"
    }

    if (isCollapsed) {
        Surface(
            modifier = Modifier
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onDragDeltaY(dragAmount.y)
                    }
                }
                .clickable { onToggleCollapse(false) },
            shape = shape,
            color = pillBackground,
            border = BorderStroke(1.dp, pillBorder),
            shadowElevation = 6.dp
        ) {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(48.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Expand mini timer",
                    tint = leafAccent,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        return
    }

    Surface(
        modifier = Modifier.pointerInput(Unit) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                onDragDeltaY(dragAmount.y)
            }
        },
        shape = shape,
        color = pillBackground,
        border = BorderStroke(1.dp, pillBorder),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Circular dark-green Pause/Resume icon (or Lock icon in Strict Mode)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(innerDarkGreen)
                    .then(
                        if (state.canPause) Modifier.clickable(onClick = onTogglePause) else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        !state.canPause -> Icons.Rounded.Lock
                        state.isPaused -> Icons.Rounded.PlayArrow
                        else -> Icons.Rounded.Pause
                    },
                    contentDescription = when {
                        !state.canPause -> "Strict mode locked"
                        state.isPaused -> "Resume"
                        else -> "Pause"
                    },
                    tint = if (!state.canPause) strictGold else leafAccent,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Bold white tabular MM:SS + subtitle; tapping reopens GemVault
            Column(
                modifier = Modifier
                    .clickable(onClick = onOpenApp)
                    .padding(end = 4.dp)
            ) {
                Text(
                    text = formatted,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = Color.White,
                        fontFeatureSettings = TABULAR_NUMBERS_FEATURE
                    )
                )
                Text(
                    text = subtitle,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        color = Color(0xFFB5CFAF)
                    )
                )
            }

            // Collapse 'X' button
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable { onToggleCollapse(true) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Collapse mini timer",
                    tint = Color(0xFFD2E6CE),
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(2.dp))
        }
    }
}
