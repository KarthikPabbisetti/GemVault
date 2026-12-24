package com.example.gemvault.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.gemvault.R
import com.example.gemvault.RectBounds
import kotlin.math.min

/**
 * Renders lightweight, zero-Compose opaque `TYPE_ACCESSIBILITY_OVERLAY` shields for:
 * 1) 2-second Anti-Triple-Tap bypass escalation & uninstall-protection over the full screen.
 * 2) Full-screen floating/PiP shields with a "Close & Return to Focus" action.
 * 3) Bounds-matched split-screen pane blocking inside [MultiWindowGuard].
 */
object TransientShieldOverlay {

    private val COLOR_BG_BASE = Color.parseColor("#FF080A09")
    private val COLOR_GLOW_CENTER = Color.parseColor("#1F4CAF50")
    private val COLOR_GLOW_MID = Color.parseColor("#0F5C8D67")
    private val COLOR_CARD_SURFACE = Color.parseColor("#FF121513")
    private val COLOR_CARD_BORDER = Color.parseColor("#FF2D3D31")
    private val COLOR_BADGE_FILL = Color.parseColor("#FF162A1B")
    private val COLOR_ICON_BORDER = Color.parseColor("#FF3A6E47")
    private val COLOR_ICON_TINT = Color.parseColor("#FF8BE28B")
    private val COLOR_PILL_BORDER = Color.parseColor("#FF2E5A38")
    private val COLOR_PILL_TEXT = Color.parseColor("#FF9BE29B")
    private val COLOR_HEADLINE = Color.parseColor("#FFF2F5F2")
    private val COLOR_SUBTITLE = Color.parseColor("#FF9AA59D")
    private val COLOR_PROGRESS_TRACK = Color.parseColor("#FF1E2820")
    private val COLOR_PROGRESS_FILL = Color.parseColor("#FF6CD96C")
    private val COLOR_CTA_FILL = Color.parseColor("#FF8BE28B")
    private val COLOR_CTA_TEXT = Color.parseColor("#FF0B1A0E")

    private const val ENTRANCE_DURATION_MS = 140L
    private const val PROGRESS_CYCLE_MS = 1_000L
    private const val CARD_MAX_WIDTH_DP = 360

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentView: View? = null

    @Volatile
    private var currentCardView: View? = null

    @Volatile
    private var currentProgressFillView: View? = null

    @Volatile
    private var currentProgressAnimator: ValueAnimator? = null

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
        onAutoDismiss: (() -> Unit)? = null,
        extendTimerIfShowing: Boolean = true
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
            onAutoDismiss = onAutoDismiss,
            extendTimerIfShowing = extendTimerIfShowing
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
            onAutoDismiss = onAutoDismiss,
            extendTimerIfShowing = true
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
        onAutoDismiss: (() -> Unit)?,
        extendTimerIfShowing: Boolean
    ) {
        val effectiveKey = shieldKey ?: "${if (bounds == null) "fullscreen" else "pane"}:$title"
        val clampedDuration = durationMs.coerceIn(400L, 10_000L)

        runOnMain {
            // Avoid tear-down/re-add flicker: when the exact same shield violation is
            // already showing, update bounds if changed and optionally extend its auto-dismiss timer.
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
                if (extendTimerIfShowing) {
                    mainHandler.removeCallbacks(dismissRunnable)
                    mainHandler.postDelayed(dismissRunnable, clampedDuration)
                }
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
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                    }
                }

                val isCompactPane = !isFullScreen && bounds.height < dp(hostContext, 300)
                val glowRadiusPx = computeGlowRadiusPx(hostContext, bounds)
                val radialGlowDrawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    setGradientCenter(0.5f, 0.48f)
                    gradientRadius = glowRadiusPx
                    colors = intArrayOf(
                        COLOR_GLOW_CENTER,
                        COLOR_GLOW_MID,
                        Color.TRANSPARENT
                    )
                }
                val backdropDrawable = LayerDrawable(
                    arrayOf(
                        ColorDrawable(COLOR_BG_BASE),
                        radialGlowDrawable
                    )
                )

                val root = object : FrameLayout(hostContext) {
                    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                        if (isFullScreen &&
                            (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
                        ) {
                            return true
                        }
                        return super.dispatchKeyEvent(event)
                    }

                    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                        // When no action button is shown (e.g. anti-tamper tap shield), swallow all
                        // touches immediately so rapid 2nd/3rd taps cannot reach dialogs underneath.
                        if (isFullScreen && actionLabel.isNullOrBlank()) {
                            return true
                        }
                        return super.dispatchTouchEvent(ev)
                    }

                    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                        super.onSizeChanged(w, h, oldw, oldh)
                        if (w > 0 && h > 0) {
                            radialGlowDrawable.gradientRadius = min(w, h) * 0.72f
                        }
                    }
                }.apply {
                    background = backdropDrawable
                    // Keep the opaque backdrop at alpha 1f from frame 0 so underlying dialogs
                    // are never exposed for even a single frame.
                    alpha = 1f
                    isClickable = true
                    if (isFullScreen) {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        // Keep system bars dark with light icons while ensuring safe-area insets
                        // keep the card clear of gesture bars, 3-button nav, and cutouts.
                        setOnApplyWindowInsetsListener { v, insets ->
                            applySafeSystemInsets(v, insets)
                            insets
                        }
                    }
                }

                val maxCardWidthPx = dp(hostContext, CARD_MAX_WIDTH_DP)
                val horizontalPad = dp(hostContext, if (isCompactPane) 20 else 24)
                val verticalPad = dp(hostContext, if (isCompactPane) 20 else 28)

                val card = object : LinearLayout(hostContext) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
                        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
                        val constrainedWidthSpec = if (widthMode != MeasureSpec.UNSPECIFIED && widthSize > maxCardWidthPx) {
                            MeasureSpec.makeMeasureSpec(maxCardWidthPx, widthMode)
                        } else {
                            widthMeasureSpec
                        }
                        super.onMeasure(constrainedWidthSpec, heightMeasureSpec)
                    }
                }.apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(horizontalPad, verticalPad, horizontalPad, verticalPad)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(hostContext, 24).toFloat()
                        setColor(COLOR_CARD_SURFACE)
                        setStroke(dp(hostContext, 1), COLOR_CARD_BORDER)
                    }
                    // Start crisp entrance animation state on the card only (backdrop stays opaque).
                    alpha = 0f
                    scaleX = 0.94f
                    scaleY = 0.94f
                }

                // Circular icon badge with vector shield-lock (zero emoji)
                val iconBadgeSize = dp(hostContext, if (isCompactPane) 52 else 64)
                val iconSize = dp(hostContext, if (isCompactPane) 26 else 30)
                val iconBadge = FrameLayout(hostContext).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(COLOR_BADGE_FILL)
                        setStroke(dp(hostContext, 1), COLOR_ICON_BORDER)
                    }
                }
                val iconView = ImageView(hostContext).apply {
                    setImageDrawable(ContextCompat.getDrawable(hostContext, R.drawable.ic_shield_lock))
                    imageTintList = ColorStateList.valueOf(COLOR_ICON_TINT)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                iconBadge.addView(
                    iconView,
                    FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
                )
                card.addView(
                    iconBadge,
                    LinearLayout.LayoutParams(iconBadgeSize, iconBadgeSize).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )

                // Capsule pill label: "GEMVAULT SHIELD"
                val pillView = TextView(hostContext).apply {
                    text = "GEMVAULT SHIELD"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(COLOR_PILL_TEXT)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    letterSpacing = 0.12f
                    includeFontPadding = false
                    setPadding(
                        dp(hostContext, 12),
                        dp(hostContext, 5),
                        dp(hostContext, 12),
                        dp(hostContext, 5)
                    )
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(hostContext, 999).toFloat()
                        setColor(COLOR_BADGE_FILL)
                        setStroke(dp(hostContext, 1), COLOR_PILL_BORDER)
                    }
                }
                card.addView(
                    pillView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(hostContext, if (isCompactPane) 12 else 16)
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )

                // Headline
                val titleView = TextView(hostContext).apply {
                    text = title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompactPane) 18f else 20f)
                    setTextColor(COLOR_HEADLINE)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setLineSpacing(dp(hostContext, 2).toFloat(), 1.12f)
                }
                card.addView(
                    titleView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(hostContext, if (isCompactPane) 10 else 14)
                    }
                )

                // Subtitle
                val subtitleView = TextView(hostContext).apply {
                    text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompactPane) 12.5f else 13.5f)
                    setTextColor(COLOR_SUBTITLE)
                    gravity = Gravity.CENTER
                    setLineSpacing(dp(hostContext, 1).toFloat(), 1.18f)
                }
                card.addView(
                    subtitleView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(hostContext, 6)
                    }
                )

                // Thin animated emerald progress bar (96dp x 3dp, pill-clipped)
                val trackWidthPx = dp(hostContext, 96)
                val trackHeightPx = dp(hostContext, 3)
                val fillWidthPx = dp(hostContext, 48)
                val progressTrack = FrameLayout(hostContext).apply {
                    clipChildren = true
                    clipToPadding = true
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(hostContext, 999).toFloat()
                        setColor(COLOR_PROGRESS_TRACK)
                    }
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                        }
                    }
                    clipToOutline = true
                }
                val progressFill = View(hostContext).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(hostContext, 999).toFloat()
                        setColor(COLOR_PROGRESS_FILL)
                    }
                    translationX = -fillWidthPx.toFloat()
                }
                progressTrack.addView(
                    progressFill,
                    FrameLayout.LayoutParams(fillWidthPx, trackHeightPx, Gravity.START or Gravity.CENTER_VERTICAL)
                )
                card.addView(
                    progressTrack,
                    LinearLayout.LayoutParams(trackWidthPx, trackHeightPx).apply {
                        topMargin = dp(hostContext, if (isCompactPane) 16 else 22)
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )

                // Optional primary action button (e.g., PiP "Close & Return to Focus")
                if (!actionLabel.isNullOrBlank()) {
                    val actionButton = Button(hostContext).apply {
                        text = actionLabel
                        isAllCaps = false
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(COLOR_CTA_TEXT)
                        stateListAnimator = null
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(hostContext, 999).toFloat()
                            setColor(COLOR_CTA_FILL)
                        }
                        setPadding(
                            dp(hostContext, 24),
                            dp(hostContext, 12),
                            dp(hostContext, 24),
                            dp(hostContext, 12)
                        )
                        setOnClickListener {
                            val callback = onAction
                            currentOnAutoDismiss = null
                            dismissImmediate()
                            callback?.invoke()
                        }
                    }
                    card.addView(
                        actionButton,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(hostContext, if (isCompactPane) 16 else 22)
                            gravity = Gravity.CENTER_HORIZONTAL
                        }
                    )
                }

                val outerHorizontalMargin = dp(hostContext, if (isCompactPane) 16 else 24)
                val outerVerticalMargin = dp(hostContext, if (isCompactPane) 12 else 24)
                val cardParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply {
                    leftMargin = outerHorizontalMargin
                    rightMargin = outerHorizontalMargin
                    topMargin = outerVerticalMargin
                    bottomMargin = outerVerticalMargin
                }
                root.addView(card, cardParams)

                val added = runCatching { wm.addView(root, params) }.isSuccess
                if (added) {
                    currentWm = wm
                    currentView = root
                    currentCardView = card
                    currentProgressFillView = progressFill
                    currentLayoutParams = params
                    currentBounds = bounds
                    activeShieldKey = effectiveKey
                    currentOnAutoDismiss = onAutoDismiss
                    if (isFullScreen) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            runCatching {
                                root.windowInsetsController?.setSystemBarsAppearance(
                                    0,
                                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                                )
                            }
                        }
                        root.requestApplyInsets()
                        root.requestFocus()
                    }
                    startCardEntranceAnimation(card)
                    startProgressAnimation(progressFill, fillWidthPx, trackWidthPx)
                    mainHandler.postDelayed(dismissRunnable, clampedDuration)
                    return@runOnMain
                }
            }
        }
    }

    private fun startCardEntranceAnimation(card: View) {
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ENTRANCE_DURATION_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun startProgressAnimation(progressFill: View, fillWidthPx: Int, trackWidthPx: Int) {
        currentProgressAnimator?.cancel()
        val startX = -fillWidthPx.toFloat()
        val endX = trackWidthPx.toFloat()
        currentProgressAnimator = ValueAnimator.ofFloat(startX, endX).apply {
            duration = PROGRESS_CYCLE_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                progressFill.translationX = animator.animatedValue as Float
            }
            start()
        }
    }

    private fun applySafeSystemInsets(view: View, insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val safe = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
        } else {
            @Suppress("DEPRECATION")
            val left = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            val top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val right = insets.systemWindowInsetRight
            @Suppress("DEPRECATION")
            val bottom = insets.systemWindowInsetBottom
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val cutout = insets.displayCutout
                view.setPadding(
                    maxOf(left, cutout?.safeInsetLeft ?: 0),
                    maxOf(top, cutout?.safeInsetTop ?: 0),
                    maxOf(right, cutout?.safeInsetRight ?: 0),
                    maxOf(bottom, cutout?.safeInsetBottom ?: 0)
                )
            } else {
                view.setPadding(left, top, right, bottom)
            }
        }
    }

    private fun computeGlowRadiusPx(context: Context, bounds: RectBounds?): Float {
        val dm = context.resources.displayMetrics
        val refMinDim = if (bounds != null && bounds.width > 0 && bounds.height > 0) {
            min(bounds.width, bounds.height)
        } else {
            min(dm.widthPixels, dm.heightPixels)
        }
        return (refMinDim * 0.72f).coerceAtLeast(dp(context, 180).toFloat())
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
        currentCardView?.let { card ->
            card.animate().cancel()
            card.clearAnimation()
        }
        currentProgressAnimator?.let { animator ->
            animator.removeAllUpdateListeners()
            animator.removeAllListeners()
            animator.cancel()
        }
        currentProgressFillView?.clearAnimation()

        val view = currentView
        val wm = currentWm
        currentView = null
        currentCardView = null
        currentProgressFillView = null
        currentProgressAnimator = null
        currentWm = null
        currentLayoutParams = null
        currentBounds = null
        activeShieldKey = null
        currentOnAutoDismiss = null
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
                .onFailure { runCatching { wm.removeView(view) } }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
