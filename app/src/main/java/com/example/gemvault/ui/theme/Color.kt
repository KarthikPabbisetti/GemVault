package com.example.gemvault.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Exact Regain-inspired dark-first palette tokens with clean light-mode parity.
 */
object GemVaultPalette {
    // Dark-first core surfaces
    val ObsidianCanvas = Color(0xFF0A0B0A)
    val ForestGlowTop = Color(0xFF152312)
    val SurfaceCardL1 = Color(0xFF161816)
    val CardHairline = Color(0xFF232723)
    val ElevatedSheet = Color(0xFF1B1D1B)
    val BottomNavDark = Color(0xFF0E100E)

    // Segmented pills & accents
    val SegmentedPillFill = Color(0xFF34472E)
    val SegmentedPillText = Color(0xFF8EE065)
    val LeafGreen = Color(0xFF7ED957)
    val AuroraGreen = Color(0xFF8EE065)
    val ForestTrackDark = Color(0xFF1B2B17)

    // Ultra Focus & Pale Sage Action Circle
    val UltraFocusGold = Color(0xFFFFE033)
    val PaleSageCircle = Color(0xFFE6F2E0)

    // Status colors (shared across dark & light)
    val DistractingOrange = Color(0xFFFF8C24)
    val ProductiveGreen = Color(0xFF22C55E)
    val NeutralSlate = Color(0xFF64748B)
    val StrictCrimson = Color(0xFFEF4444)
    val WarningAmber = Color(0xFFF59E0B)

    // Text hierarchy (Dark)
    val TextPrimaryDark = Color(0xFFF4F7F3)
    val TextSecondaryDark = Color(0xFFA0ABA0)
    val TextMutedDark = Color(0xFF6E776E)
    val TrackMutedDark = Color(0xFF262B26)

    // Light-mode parity surfaces
    val LightCanvas = Color(0xFFF6F8F5)
    val LightGlowTop = Color(0xFFE3F0DD)
    val LightCardL1 = Color(0xFFFFFFFF)
    val LightCardHairline = Color(0xFFE0E6DE)
    val LightElevatedSheet = Color(0xFFF0F4EE)
    val LightBottomNav = Color(0xFFFFFFFF)
    val LightSegmentedFill = Color(0xFFD9EED0)
    val LightSegmentedText = Color(0xFF1E6114)
    val LightLeafGreen = Color(0xFF2E8B22)
    val LightAuroraGreen = Color(0xFF3DA62E)
    val LightForestTrack = Color(0xFFDCE8D6)
    val LightPaleSageCircle = Color(0xFFDCECD5)
    val LightTextPrimary = Color(0xFF0D120D)
    val LightTextSecondary = Color(0xFF4D594D)
    val LightTextMuted = Color(0xFF738073)
    val LightTrackMuted = Color(0xFFE5EAE3)
}

@Immutable
data class GemVaultExtendedColors(
    val isDark: Boolean,
    val canvas: Color,
    val radialGlowTop: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val elevatedSheet: Color,
    val bottomNavSurface: Color,
    val segmentedSelectedFill: Color,
    val segmentedSelectedText: Color,
    val primaryAccent: Color,
    val primaryAccentBright: Color,
    val ringTrack: Color,
    val ultraFocusCard: Color,
    val ultraFocusOnCard: Color,
    val actionCircleFill: Color,
    val actionCircleIcon: Color,
    val primaryCtaFill: Color,
    val primaryCtaText: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val subtleDivider: Color,
    val distractingOrange: Color = GemVaultPalette.DistractingOrange,
    val productiveGreen: Color = GemVaultPalette.ProductiveGreen,
    val neutralSlate: Color = GemVaultPalette.NeutralSlate,
    val strictCrimson: Color = GemVaultPalette.StrictCrimson,
    val warningAmber: Color = GemVaultPalette.WarningAmber
)

enum class GemVaultAccentPreset(
    val id: String,
    val displayName: String,
    val primaryDark: Color,
    val brightDark: Color,
    val glowTopDark: Color,
    val pillFillDark: Color,
    val primaryLight: Color,
    val brightLight: Color,
    val glowTopLight: Color,
    val pillFillLight: Color,
    val pillTextLight: Color
) {
    OBSIDIAN_FOREST(
        id = "obsidian_forest",
        displayName = "Obsidian Forest",
        primaryDark = GemVaultPalette.LeafGreen,
        brightDark = GemVaultPalette.AuroraGreen,
        glowTopDark = GemVaultPalette.ForestGlowTop,
        pillFillDark = GemVaultPalette.SegmentedPillFill,
        primaryLight = GemVaultPalette.LightLeafGreen,
        brightLight = GemVaultPalette.LightAuroraGreen,
        glowTopLight = GemVaultPalette.LightGlowTop,
        pillFillLight = GemVaultPalette.LightSegmentedFill,
        pillTextLight = GemVaultPalette.LightSegmentedText
    ),
    AURORA_MINT(
        id = "aurora_mint",
        displayName = "Aurora Mint",
        primaryDark = Color(0xFF4ADE80),
        brightDark = Color(0xFF6EE7B7),
        glowTopDark = Color(0xFF0E241C),
        pillFillDark = Color(0xFF214536),
        primaryLight = Color(0xFF15803D),
        brightLight = Color(0xFF16A34A),
        glowTopLight = Color(0xFFDDF3E8),
        pillFillLight = Color(0xFFCDEEE0),
        pillTextLight = Color(0xFF14532D)
    ),
    SOLAR_AMBER(
        id = "solar_amber",
        displayName = "Solar Focus",
        primaryDark = Color(0xFFFACC15),
        brightDark = Color(0xFFFDE047),
        glowTopDark = Color(0xFF241F0D),
        pillFillDark = Color(0xFF473E1C),
        primaryLight = Color(0xFFB45309),
        brightLight = Color(0xFFD97706),
        glowTopLight = Color(0xFFFEF3C7),
        pillFillLight = Color(0xFFFDE68A),
        pillTextLight = Color(0xFF92400E)
    ),
    DEEP_INDIGO(
        id = "deep_indigo",
        displayName = "Midnight Indigo",
        primaryDark = Color(0xFF7AA2FF),
        brightDark = Color(0xFF9DBBFF),
        glowTopDark = Color(0xFF121A2B),
        pillFillDark = Color(0xFF283757),
        primaryLight = Color(0xFF2563EB),
        brightLight = Color(0xFF3B82F6),
        glowTopLight = Color(0xFFE0E7FF),
        pillFillLight = Color(0xFFC7D2FE),
        pillTextLight = Color(0xFF1E40AF)
    );

    companion object {
        fun fromId(id: String): GemVaultAccentPreset =
            entries.firstOrNull { it.id == id } ?: OBSIDIAN_FOREST
    }
}
