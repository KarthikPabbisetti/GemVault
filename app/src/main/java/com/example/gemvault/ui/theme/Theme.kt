package com.example.gemvault.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val LocalGemVaultColors = staticCompositionLocalOf<GemVaultExtendedColors> {
    buildExtendedColors(darkTheme = true, preset = GemVaultAccentPreset.OBSIDIAN_FOREST)
}

val GemVaultShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object GemVaultTheme {
    val colors: GemVaultExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalGemVaultColors.current
}

fun buildExtendedColors(
    darkTheme: Boolean,
    preset: GemVaultAccentPreset
): GemVaultExtendedColors {
    return if (darkTheme) {
        GemVaultExtendedColors(
            isDark = true,
            canvas = GemVaultPalette.ObsidianCanvas,
            radialGlowTop = preset.glowTopDark,
            cardSurface = GemVaultPalette.SurfaceCardL1,
            cardBorder = GemVaultPalette.CardHairline,
            elevatedSheet = GemVaultPalette.ElevatedSheet,
            bottomNavSurface = GemVaultPalette.BottomNavDark,
            segmentedSelectedFill = preset.pillFillDark,
            segmentedSelectedText = preset.brightDark,
            primaryAccent = preset.primaryDark,
            primaryAccentBright = preset.brightDark,
            ringTrack = GemVaultPalette.ForestTrackDark,
            ultraFocusCard = GemVaultPalette.UltraFocusGold,
            ultraFocusOnCard = GemVaultPalette.ObsidianCanvas,
            actionCircleFill = GemVaultPalette.PaleSageCircle,
            actionCircleIcon = GemVaultPalette.ObsidianCanvas,
            primaryCtaFill = Color(0xFFF2F7F0),
            primaryCtaText = GemVaultPalette.ObsidianCanvas,
            textPrimary = GemVaultPalette.TextPrimaryDark,
            textSecondary = GemVaultPalette.TextSecondaryDark,
            textMuted = GemVaultPalette.TextMutedDark,
            subtleDivider = GemVaultPalette.CardHairline
        )
    } else {
        GemVaultExtendedColors(
            isDark = false,
            canvas = GemVaultPalette.LightCanvas,
            radialGlowTop = preset.glowTopLight,
            cardSurface = GemVaultPalette.LightCardL1,
            cardBorder = GemVaultPalette.LightCardHairline,
            elevatedSheet = GemVaultPalette.LightElevatedSheet,
            bottomNavSurface = GemVaultPalette.LightBottomNav,
            segmentedSelectedFill = preset.pillFillLight,
            segmentedSelectedText = preset.pillTextLight,
            primaryAccent = preset.primaryLight,
            primaryAccentBright = preset.brightLight,
            ringTrack = GemVaultPalette.LightForestTrack,
            ultraFocusCard = GemVaultPalette.UltraFocusGold,
            ultraFocusOnCard = GemVaultPalette.ObsidianCanvas,
            actionCircleFill = GemVaultPalette.LightPaleSageCircle,
            actionCircleIcon = GemVaultPalette.ObsidianCanvas,
            primaryCtaFill = GemVaultPalette.ObsidianCanvas,
            primaryCtaText = Color(0xFFF4F7F3),
            textPrimary = GemVaultPalette.LightTextPrimary,
            textSecondary = GemVaultPalette.LightTextSecondary,
            textMuted = GemVaultPalette.LightTextMuted,
            subtleDivider = GemVaultPalette.LightCardHairline
        )
    }
}

@Composable
fun GemVaultTheme(
    darkTheme: Boolean = true, // Regain-inspired dark-first default; light parity supported via system/setting
    followSystemTheme: Boolean = false,
    accentThemeId: String = GemVaultAccentPreset.OBSIDIAN_FOREST.id,
    content: @Composable () -> Unit
) {
    val resolvedDark = if (followSystemTheme) isSystemInDarkTheme() else darkTheme
    val preset = GemVaultAccentPreset.fromId(accentThemeId)
    val extended = buildExtendedColors(darkTheme = resolvedDark, preset = preset)

    val colorScheme = if (resolvedDark) {
        darkColorScheme(
            primary = extended.primaryAccent,
            onPrimary = GemVaultPalette.ObsidianCanvas,
            primaryContainer = extended.segmentedSelectedFill,
            onPrimaryContainer = extended.segmentedSelectedText,
            secondary = extended.primaryAccentBright,
            onSecondary = GemVaultPalette.ObsidianCanvas,
            secondaryContainer = extended.elevatedSheet,
            onSecondaryContainer = extended.textPrimary,
            tertiary = GemVaultPalette.UltraFocusGold,
            onTertiary = GemVaultPalette.ObsidianCanvas,
            background = extended.canvas,
            onBackground = extended.textPrimary,
            surface = extended.cardSurface,
            onSurface = extended.textPrimary,
            surfaceVariant = extended.elevatedSheet,
            onSurfaceVariant = extended.textSecondary,
            outline = extended.cardBorder,
            outlineVariant = extended.subtleDivider,
            error = GemVaultPalette.StrictCrimson,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = extended.primaryAccent,
            onPrimary = Color.White,
            primaryContainer = extended.segmentedSelectedFill,
            onPrimaryContainer = extended.segmentedSelectedText,
            secondary = extended.primaryAccentBright,
            onSecondary = Color.White,
            secondaryContainer = extended.elevatedSheet,
            onSecondaryContainer = extended.textPrimary,
            tertiary = GemVaultPalette.UltraFocusGold,
            onTertiary = GemVaultPalette.ObsidianCanvas,
            background = extended.canvas,
            onBackground = extended.textPrimary,
            surface = extended.cardSurface,
            onSurface = extended.textPrimary,
            surfaceVariant = extended.elevatedSheet,
            onSurfaceVariant = extended.textSecondary,
            outline = extended.cardBorder,
            outlineVariant = extended.subtleDivider,
            error = GemVaultPalette.StrictCrimson,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalGemVaultColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = GemVaultTypography,
            shapes = GemVaultShapes,
            content = content
        )
    }
}

/**
 * Reusable Obsidian OLED background with a subtle top-center radial forest glow
 * (`#152312` fading cleanly into `#0A0B0A` in dark mode).
 */
fun Modifier.obsidianForestGlow(): Modifier = composed {
    val colors = GemVaultTheme.colors
    this
        .background(colors.canvas)
        .drawBehind {
            val radius = maxOf(size.width * 0.95f, 420f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.radialGlowTop,
                        colors.canvas.copy(alpha = 0.0f)
                    ),
                    center = Offset(x = size.width * 0.5f, y = size.height * 0.04f),
                    radius = radius
                )
            )
        }
}
