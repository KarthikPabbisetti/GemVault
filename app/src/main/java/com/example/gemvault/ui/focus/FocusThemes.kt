package com.example.gemvault.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

enum class FocusThemeCategory(val title: String) {
    NATURE("Nature"),
    LOFI("Lofi")
}

data class FocusThemePreset(
    val id: String,
    val title: String,
    val category: FocusThemeCategory,
    val topColor: Color,
    val midColor: Color,
    val bottomColor: Color,
    val glowColor: Color
)

object FocusThemesCatalog {
    val ALL_THEMES = listOf(
        // Nature
        FocusThemePreset(
            id = "green_aurora",
            title = "Green Aurora",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF07190E),
            midColor = Color(0xFF143B1D),
            bottomColor = Color(0xFF090B09),
            glowColor = Color(0xFF7ED957)
        ),
        FocusThemePreset(
            id = "deep_forest",
            title = "Deep Forest",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF08140B),
            midColor = Color(0xFF112917),
            bottomColor = Color(0xFF070907),
            glowColor = Color(0xFF4ADE80)
        ),
        FocusThemePreset(
            id = "starry_night",
            title = "Starry Night",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF050816),
            midColor = Color(0xFF101D3B),
            bottomColor = Color(0xFF07080E),
            glowColor = Color(0xFF818CF8)
        ),
        FocusThemePreset(
            id = "mountain_dawn",
            title = "Mountain Dawn",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF101924),
            midColor = Color(0xFF1E372F),
            bottomColor = Color(0xFF0A0D0C),
            glowColor = Color(0xFF6EE7B7)
        ),
        FocusThemePreset(
            id = "ocean_mist",
            title = "Ocean Mist",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF06161C),
            midColor = Color(0xFF10313B),
            bottomColor = Color(0xFF070B0D),
            glowColor = Color(0xFF38BDF8)
        ),
        FocusThemePreset(
            id = "moss_canopy",
            title = "Moss Canopy",
            category = FocusThemeCategory.NATURE,
            topColor = Color(0xFF0B1609),
            midColor = Color(0xFF20381B),
            bottomColor = Color(0xFF080A08),
            glowColor = Color(0xFF8EE065)
        ),

        // Lofi
        FocusThemePreset(
            id = "warm_lofi",
            title = "Warm Lofi",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF1F120C),
            midColor = Color(0xFF3E2215),
            bottomColor = Color(0xFF0D0A09),
            glowColor = Color(0xFFF59E0B)
        ),
        FocusThemePreset(
            id = "midnight_desk",
            title = "Midnight Desk",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF141024),
            midColor = Color(0xFF281F47),
            bottomColor = Color(0xFF0A080F),
            glowColor = Color(0xFFA78BFA)
        ),
        FocusThemePreset(
            id = "rainy_cafe",
            title = "Rainy Cafe",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF13171A),
            midColor = Color(0xFF2C251C),
            bottomColor = Color(0xFF0A0B0C),
            glowColor = Color(0xFFFBBF24)
        ),
        FocusThemePreset(
            id = "matcha_study",
            title = "Matcha Study",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF101A11),
            midColor = Color(0xFF24391F),
            bottomColor = Color(0xFF090B09),
            glowColor = Color(0xFFA3E635)
        ),
        FocusThemePreset(
            id = "sunset_vinyl",
            title = "Sunset Vinyl",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF221015),
            midColor = Color(0xFF421C24),
            bottomColor = Color(0xFF0C090A),
            glowColor = Color(0xFFFB7185)
        ),
        FocusThemePreset(
            id = "amber_library",
            title = "Amber Library",
            category = FocusThemeCategory.LOFI,
            topColor = Color(0xFF19140B),
            midColor = Color(0xFF322512),
            bottomColor = Color(0xFF0B0A08),
            glowColor = Color(0xFFFF8C24)
        )
    )

    fun byId(id: String): FocusThemePreset =
        ALL_THEMES.firstOrNull { it.id == id } ?: ALL_THEMES.first()

    fun byCategory(category: FocusThemeCategory): List<FocusThemePreset> =
        ALL_THEMES.filter { it.category == category }
}

/**
 * Procedural Compose shader/brush backdrop for Active Focus Mode and Theme previews,
 * requiring zero external bitmap assets.
 */
@Composable
fun FocusThemeBackdrop(
    themeId: String,
    modifier: Modifier = Modifier
) {
    val preset = FocusThemesCatalog.byId(themeId)
    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    0.0f to preset.topColor,
                    0.45f to preset.midColor,
                    1.0f to preset.bottomColor
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Ambient radial glow orb
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        preset.glowColor.copy(alpha = 0.28f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, h * 0.28f),
                    radius = w * 0.85f
                ),
                center = Offset(w * 0.5f, h * 0.28f),
                radius = w * 0.85f
            )

            when (preset.id) {
                "starry_night" -> {
                    val stars = listOf(
                        0.15f to 0.14f, 0.34f to 0.09f, 0.72f to 0.12f,
                        0.85f to 0.22f, 0.22f to 0.31f, 0.61f to 0.26f,
                        0.48f to 0.18f, 0.79f to 0.37f, 0.12f to 0.44f,
                        0.90f to 0.49f, 0.42f to 0.41f, 0.66f to 0.52f
                    )
                    stars.forEachIndexed { idx, (fx, fy) ->
                        drawCircle(
                            color = Color.White.copy(alpha = if (idx % 2 == 0) 0.55f else 0.30f),
                            radius = if (idx % 3 == 0) 2.5f else 1.5f,
                            center = Offset(w * fx, h * fy)
                        )
                    }
                }
                "mountain_dawn", "deep_forest", "green_aurora" -> {
                    // Subtle layered silhouette hills/aurora wave at bottom
                    val ridge = Path().apply {
                        moveTo(0f, h * 0.78f)
                        quadraticTo(w * 0.28f, h * 0.68f, w * 0.55f, h * 0.76f)
                        quadraticTo(w * 0.82f, h * 0.84f, w, h * 0.73f)
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(ridge, Color.Black.copy(alpha = 0.32f))
                }
                else -> {
                    // Warm Lofi / Bokeh soft highlights
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                preset.glowColor.copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.2f, h * 0.72f),
                            radius = w * 0.45f
                        ),
                        center = Offset(w * 0.2f, h * 0.72f),
                        radius = w * 0.45f
                    )
                }
            }
        }
    }
}
