package com.example.gemvault.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.gemvault.ui.theme.GemVaultPalette

enum class GuidedSettingTarget {
    ACCESSIBILITY,
    OVERLAY,
    USAGE_ACCESS
}

/**
 * Dismissible floating step card shown over Android Settings when `Settings.canDrawOverlays`
 * is granted, guiding the user through 2 steps (`1 Select "GemVault"`, `2 Turn on the toggle`)
 * and auto-dismissing when the target permission is granted.
 */
object GuidedPermissionOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayComposeLifecycleOwner? = null
    private var activeTarget by mutableStateOf(GuidedSettingTarget.ACCESSIBILITY)

    val isShowing: Boolean
        get() = composeView != null

    fun showIfPermitted(
        context: Context,
        target: GuidedSettingTarget,
        enabledInPrefs: Boolean
    ) {
        if (!enabledInPrefs) return
        val appContext = context.applicationContext
        if (!Settings.canDrawOverlays(appContext)) return

        mainHandler.post {
            activeTarget = target
            if (composeView != null) return@post

            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = 56
            }

            val owner = OverlayComposeLifecycleOwner()
            val view = ComposeView(appContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    GuidedStepCard(
                        target = activeTarget,
                        onDismiss = { dismiss() }
                    )
                }
            }

            owner.attachTo(view)
            runCatching {
                wm.addView(view, params)
                windowManager = wm
                composeView = view
                lifecycleOwner = owner
            }.onFailure {
                owner.detach()
            }
        }
    }

    fun dismiss() {
        mainHandler.post {
            val view = composeView
            val owner = lifecycleOwner
            val wm = windowManager
            composeView = null
            lifecycleOwner = null
            windowManager = null
            if (view != null && wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
            owner?.detach()
        }
    }
}

@Composable
private fun GuidedStepCard(
    target: GuidedSettingTarget,
    onDismiss: () -> Unit
) {
    val (step1, step2) = when (target) {
        GuidedSettingTarget.ACCESSIBILITY ->
            "Select \"GemVault\" in Installed apps" to "Turn on the toggle and confirm"
        GuidedSettingTarget.OVERLAY ->
            "Select \"GemVault\" in the list" to "Enable Display over other apps"
        GuidedSettingTarget.USAGE_ACCESS ->
            "Select \"GemVault\" in Usage access" to "Turn on Permit usage access"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        color = GemVaultPalette.SurfaceCardL1,
        border = BorderStroke(1.5.dp, GemVaultPalette.LeafGreen),
        shadowElevation = 12.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = GemVaultPalette.AuroraGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Quick setup guide",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = Color.White
                        )
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss guide",
                        tint = GemVaultPalette.TextSecondaryDark,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            StepRow(number = "1", label = step1)
            StepRow(number = "2", label = step2)

            Spacer(modifier = Modifier.height(2.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                shape = RoundedCornerShape(100.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GemVaultPalette.LeafGreen,
                    contentColor = GemVaultPalette.ObsidianCanvas
                )
            ) {
                Text(
                    text = "Got it!",
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun StepRow(number: String, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier.size(24.dp),
            shape = CircleShape,
            color = GemVaultPalette.SegmentedPillFill,
            border = BorderStroke(1.dp, GemVaultPalette.LeafGreen)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = number,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = GemVaultPalette.AuroraGreen
                    )
                )
            }
        }
        Spacer(modifier = Modifier.width(2.dp))
        Text(
            text = label,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = GemVaultPalette.TextPrimaryDark
            )
        )
    }
}
