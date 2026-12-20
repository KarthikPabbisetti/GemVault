package com.example.gemvault.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.gemvault.RectBounds

/**
 * Renders lightweight, zero-Compose opaque `TYPE_ACCESSIBILITY_OVERLAY` shields for:
 * 1) 2-second Anti-Triple-Tap bypass escalation over the full screen.
 * 2) Full-screen floating/PiP shields with a "Close & Return to Focus" action.
 * 3) Bounds-matched split-screen pane blocking inside [MultiWindowGuard].
 */
object TransientShieldOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var currentView: View? = null
    @Volatile
    private var currentWm: WindowManager? = null
    @Volatile
    private var currentLayoutParams: WindowManager.LayoutParams? = null
    @Volatile
    private var currentBounds: RectBounds? = null
    @Volatile
    private var activeShieldKey: String? = null
    @Volatile
    private var currentOnAutoDismiss: (() -> Unit)? = null

    private val dismissRunnable = Runnable {
        val autoDismiss = currentOnAutoDismiss
        dismissImmediate()
        autoDismiss?.invoke()
    }

    fun isShowing(): Boolean = currentView != null

    fun isShowingFor(shieldKey: String): Boolean =
        currentView != null && activeShieldKey == shieldKey

    internal fun currentViewForTest(): View? = currentView

    fun showFullScreenShield(
        context: Context,
        title: String = "Stay focused",
        subtitle: String = "Short-form bypass blocked by GemVault",
        durationMs: Long = 2_000L,
        shieldKey: String? = null,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        onAutoDismiss: (() -> Unit)? = null
    ) {
        showInternal(
            context = context,
            bounds = null,
            title = title,
            subtitle = subtitle,
            durationMs = durationMs,
            shieldKey = shieldKey,
            actionLabel = actionLabel,
            onAction = onAction,
            onAutoDismiss = onAutoDismiss
        )
    }

    fun showBoundsMatchedPaneShield(
        context: Context,
        bounds: RectBounds,
        title: String = "Blocked in Multi-Window",
        subtitle: String = "Distracting pane blocked during focus",
        durationMs: Long = 2_000L,
        shieldKey: String? = null,
        onAutoDismiss: (() -> Unit)? = null
    ) {
        showInternal(
            context = context,
            bounds = bounds,
            title = title,
            subtitle = subtitle,
            durationMs = durationMs,
            shieldKey = shieldKey,
            actionLabel = null,
            onAction = null,
            onAutoDismiss = onAutoDismiss
        )
    }

    private fun showInternal(
        context: Context,
        bounds: RectBounds?,
        title: String,
        subtitle: String,
        durationMs: Long,
        shieldKey: String?,
        actionLabel: String?,
        onAction: (() -> Unit)?,
        onAutoDismiss: (() -> Unit)?
    ) {
        val effectiveKey = shieldKey ?: "${if (bounds == null) "fullscreen" else "pane"}:$title"
        val clampedDuration = durationMs.coerceIn(400L, 10_000L)

        runOnMain {
            // Avoid 200ms tear-down/re-add flicker: when the exact same shield violation is
            // already showing, update bounds if changed and extend its auto-dismiss timer.
            if (currentView != null && activeShieldKey == effectiveKey) {
                currentOnAutoDismiss = onAutoDismiss
                if (bounds != null && bounds.width > 0 && bounds.height > 0 && bounds != currentBounds) {
                    val params = currentLayoutParams
                    val view = currentView
                    val wm = currentWm
                    if (params != null && view != null && wm != null) {
                        params.width = bounds.width
                        params.height = bounds.height
                        params.x = bounds.left
                        params.y = bounds.top
                        runCatching { wm.updateViewLayout(view, params) }
                        currentBounds = bounds
                    }
                }
                mainHandler.removeCallbacks(dismissRunnable)
                mainHandler.postDelayed(dismissRunnable, clampedDuration)
                return@runOnMain
            }

            dismissImmediate()

            val service = AccessibilityOverlayBridge.getService()
            val attachCandidates = buildList {
                if (service != null) {
                    add(service to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                }
                if (Settings.canDrawOverlays(context.applicationContext)) {
                    add(context.applicationContext to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                }
            }
            if (attachCandidates.isEmpty()) return@runOnMain

            val isFullScreen = bounds == null || bounds.width <= 0 || bounds.height <= 0

            for ((hostContext, windowType) in attachCandidates) {
                val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val params = if (!isFullScreen) {
                    WindowManager.LayoutParams(
                        bounds.width,
                        bounds.height,
                        windowType,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                        PixelFormat.OPAQUE
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                        x = bounds.left
                        y = bounds.top
                    }
                } else {
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        windowType,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.OPAQUE
                    ).apply {
                        gravity = Gravity.CENTER
                    }
                }

                val root = object : FrameLayout(hostContext) {
                    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                        if (isFullScreen &&
                            (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
                        ) {
                            return true
                        }
                        return super.dispatchKeyEvent(event)
                    }
                }.apply {
                    setBackgroundColor(Color.parseColor("#FA0A0B0A"))
                    isClickable = true
                    if (isFullScreen) {
                        isFocusable = true
                        isFocusableInTouchMode = true
                    }
                }
                val column = LinearLayout(hostContext).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(hostContext, 28), dp(hostContext, 24), dp(hostContext, 28), dp(hostContext, 24))
                }
                val badgeView = TextView(hostContext).apply {
                    text = "🛡️ GEMVAULT SHIELD"
                    textSize = 12f
                    setTextColor(Color.parseColor("#8EE065"))
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    letterSpacing = 0.08f
                }
                val titleView = TextView(hostContext).apply {
                    text = title
                    textSize = 22f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setPadding(0, dp(hostContext, 14), 0, dp(hostContext, 8))
                }
                val subtitleView = TextView(hostContext).apply {
                    text = subtitle
                    textSize = 14f
                    setTextColor(Color.parseColor("#9DA89D"))
                    gravity = Gravity.CENTER
                }
                column.addView(badgeView)
                column.addView(titleView)
                column.addView(subtitleView)

                if (!actionLabel.isNullOrBlank()) {
                    val actionButton = Button(hostContext).apply {
                        text = actionLabel
                        isAllCaps = false
                        textSize = 15f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.parseColor("#0E2609"))
                        stateListAnimator = null
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(hostContext, 100).toFloat()
                            setColor(Color.parseColor("#8EE065"))
                        }
                        setPadding(dp(hostContext, 24), dp(hostContext, 13), dp(hostContext, 24), dp(hostContext, 13))
                        setOnClickListener {
                            val callback = onAction
                            currentOnAutoDismiss = null
                            dismissImmediate()
                            callback?.invoke()
                        }
                    }
                    val buttonParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(hostContext, 24)
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    column.addView(actionButton, buttonParams)
                }

                val columnParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
                root.addView(column, columnParams)

                val added = runCatching { wm.addView(root, params) }.isSuccess
                if (added) {
                    currentWm = wm
                    currentView = root
                    currentLayoutParams = params
                    currentBounds = bounds
                    activeShieldKey = effectiveKey
                    currentOnAutoDismiss = onAutoDismiss
                    if (isFullScreen) {
                        root.requestFocus()
                    }
                    mainHandler.postDelayed(dismissRunnable, clampedDuration)
                    return@runOnMain
                }
            }
        }
    }

    fun dismiss() {
        runOnMain { dismissImmediate() }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun dismissImmediate() {
        mainHandler.removeCallbacks(dismissRunnable)
        val view = currentView
        val wm = currentWm
        currentView = null
        currentWm = null
        currentLayoutParams = null
        currentBounds = null
        activeShieldKey = null
        currentOnAutoDismiss = null
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
