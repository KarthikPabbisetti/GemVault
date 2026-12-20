package com.example.gemvault.blocker

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import com.example.gemvault.RectBounds
import com.example.gemvault.ShortsDetectionRules
import com.example.gemvault.data.usage.AppCategoryClassifier
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AppWindowInfo(
    val packageName: String,
    val bounds: RectBounds,
    val isApplicationWindow: Boolean = true
)

enum class MultiWindowMode {
    FULLSCREEN,
    SPLIT_SCREEN,
    FLOATING_OR_PIP
}

data class MultiWindowViolation(
    val mode: MultiWindowMode,
    val offendingWindow: AppWindowInfo
)

/**
 * Pure geometry and policy classifier for split-screen and floating/PiP multi-window detection.
 */
object MultiWindowDetector {

    const val FLOATING_MAX_AREA_RATIO = 0.88f

    fun classify(
        windows: List<AppWindowInfo>,
        screenBounds: RectBounds
    ): MultiWindowMode {
        val activeAppWindows = windows.filter {
            it.isApplicationWindow && it.bounds.area > 0L
        }
        if (activeAppWindows.size >= 2) {
            val hasFullscreenHost = screenBounds.area > 0L && activeAppWindows.any {
                (it.bounds.area.toFloat() / screenBounds.area.toFloat()) >= FLOATING_MAX_AREA_RATIO
            }
            val hasFloatingPane = screenBounds.area > 0L && activeAppWindows.any {
                (it.bounds.area.toFloat() / screenBounds.area.toFloat()) < FLOATING_MAX_AREA_RATIO
            }
            return when {
                hasFullscreenHost && hasFloatingPane -> MultiWindowMode.FLOATING_OR_PIP
                hasFullscreenHost -> MultiWindowMode.FULLSCREEN
                else -> MultiWindowMode.SPLIT_SCREEN
            }
        }
        if (activeAppWindows.size == 1 && screenBounds.area > 0L) {
            val ratio = activeAppWindows[0].bounds.area.toFloat() / screenBounds.area.toFloat()
            if (ratio < FLOATING_MAX_AREA_RATIO) {
                return MultiWindowMode.FLOATING_OR_PIP
            }
        }
        return MultiWindowMode.FULLSCREEN
    }

    /**
     * Evaluates visible application panes against enabled split-screen / floating protections.
     * When enabled and an offending pane hosts a currently blocked package, returns that pane
     * so the AccessibilityService can place a bounds-matched `TYPE_ACCESSIBILITY_OVERLAY` over it
     * and trigger `GLOBAL_ACTION_HOME`.
     */
    fun detectViolation(
        windows: List<AppWindowInfo>,
        screenBounds: RectBounds,
        blockSplitScreen: Boolean,
        blockFloatingWindow: Boolean,
        excludedPackages: Set<String> = emptySet(),
        isPackageRestricted: (String) -> Boolean
    ): MultiWindowViolation? {
        if (!blockSplitScreen && !blockFloatingWindow) return null
        val mode = classify(windows, screenBounds)
        if (mode == MultiWindowMode.SPLIT_SCREEN && !blockSplitScreen) return null
        if (mode == MultiWindowMode.FLOATING_OR_PIP && !blockFloatingWindow) return null
        if (mode == MultiWindowMode.FULLSCREEN) return null

        val offending = windows.firstOrNull { window ->
            val isFloatingCandidate = mode != MultiWindowMode.FLOATING_OR_PIP ||
                screenBounds.area <= 0L ||
                (window.bounds.area.toFloat() / screenBounds.area.toFloat()) < FLOATING_MAX_AREA_RATIO
            window.isApplicationWindow &&
                window.bounds.area > 0L &&
                isFloatingCandidate &&
                window.packageName !in excludedPackages &&
                !AppCategoryClassifier.isAlwaysAllowed(window.packageName, null) &&
                isPackageRestricted(window.packageName)
        } ?: return null

        return MultiWindowViolation(mode = mode, offendingWindow = offending)
    }
}

/**
 * Runtime Accessibility window inspector reading `service.windows` on `TYPE_WINDOWS_CHANGED`
 * and comparing `TYPE_APPLICATION` panes against `WindowManager.currentWindowMetrics.bounds`.
 */
object MultiWindowGuard {

    fun getScreenBounds(context: Context): RectBounds {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val rect = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val usable = RectBounds(
                left = rect.left + insets.left,
                top = rect.top + insets.top,
                right = rect.right - insets.right,
                bottom = rect.bottom - insets.bottom
            )
            if (usable.area > 0L) usable else RectBounds(rect.left, rect.top, rect.right, rect.bottom)
        } else {
            val dm = context.resources.displayMetrics
            RectBounds(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    fun readApplicationWindows(
        service: AccessibilityService,
        ignoredPackages: Set<String>
    ): List<AppWindowInfo> {
        val rawWindows = runCatching { service.windows }.getOrNull().orEmpty()
        val rect = Rect()
        val result = ArrayList<AppWindowInfo>(rawWindows.size)
        for (window in rawWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { window.root }.getOrNull()
            val pkg = try {
                root?.packageName?.toString().orEmpty()
            } finally {
                @Suppress("DEPRECATION")
                root?.recycle()
            }
            if (pkg.isBlank() || pkg in ignoredPackages) continue
            window.getBoundsInScreen(rect)
            val bounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom)
            if (bounds.area <= 0L) continue
            // Skip tiny picture-in-picture stubs smaller than 50dp equivalent or zero-size overlays.
            if (bounds.width < 120 || bounds.height < 120) continue
            result.add(
                AppWindowInfo(
                    packageName = pkg,
                    bounds = bounds,
                    isApplicationWindow = true
                )
            )
        }
        return result
    }

    fun isPackageActiveOrFocused(
        service: AccessibilityService,
        targetPackage: String
    ): Boolean {
        val rawWindows = runCatching { service.windows }.getOrNull().orEmpty()
        for (window in rawWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            if (!window.isActive && !window.isFocused) continue
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = try {
                root.packageName?.toString().orEmpty()
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
            if (pkg == targetPackage) return true
        }
        return false
    }

    fun isSmallFloatingOrPipWindow(
        bounds: RectBounds,
        screenBounds: RectBounds
    ): Boolean {
        if (screenBounds.width <= 0 || screenBounds.height <= 0) return false
        return bounds.width < screenBounds.width * 0.65f ||
            bounds.height < screenBounds.height * 0.45f
    }

    fun buildShieldKey(packageName: String, mode: MultiWindowMode): String =
        "$packageName:${mode.name}"

    fun isProtectedTargetPackage(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.ROOT)
        return lower == ShortsDetectionRules.YOUTUBE_PACKAGE ||
            lower == ShortsDetectionRules.INSTAGRAM_PACKAGE ||
            lower == ShortsDetectionRules.INSTAGRAM_LITE_PACKAGE ||
            lower == ShortsDetectionRules.FACEBOOK_PACKAGE ||
            lower == ShortsDetectionRules.FACEBOOK_LITE_PACKAGE ||
            lower == ShortsDetectionRules.SNAPCHAT_PACKAGE ||
            lower == ShortsDetectionRules.X_PACKAGE ||
            lower == ShortsDetectionRules.X_LITE_PACKAGE
    }
}

/**
 * Per-package cooldown tracker (>= 1500ms) so dismissing a PiP or floating-window
 * shield never immediately re-triggers a glitch loop.
 */
class MultiWindowCooldownTracker(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private val cooldownUntilByPkg = ConcurrentHashMap<String, Long>()

    fun isInCooldown(packageName: String, nowElapsedMs: Long): Boolean {
        val until = cooldownUntilByPkg[packageName] ?: return false
        if (nowElapsedMs >= until) {
            cooldownUntilByPkg.remove(packageName, until)
            return false
        }
        return true
    }

    fun recordCooldown(packageName: String, nowElapsedMs: Long) {
        cooldownUntilByPkg[packageName] = nowElapsedMs + cooldownMs
    }

    fun clear(packageName: String) {
        cooldownUntilByPkg.remove(packageName)
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 2_000L
    }
}
