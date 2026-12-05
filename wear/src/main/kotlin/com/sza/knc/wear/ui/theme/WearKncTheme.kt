package com.sza.knc.wear.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import com.sza.knc.content.ContentModDescriptor
import com.sza.knc.content.ContentMods
import com.sza.knc.core.game.GameMode

data class WearBoardPalette(
    val floor: Color,
    val wall: Color,
    val exit: Color,
    val player: Color,
    val kryvavitsa: Color,
    val shadow: Color,
    val guideArrow: Color,
    val filledActors: Boolean,
    val usesSprites: Boolean,
    val contrastEmblem: Color,
)

object WearBoardThemeResolver {
    private const val FALLBACK_FLOOR = 0xFFF5F5F5L
    private const val FALLBACK_WALL = 0xFF5F6368L
    private const val FALLBACK_EXIT = 0xFF2E7D32L
    private const val FALLBACK_PLAYER = 0xFF1976D2L
    private const val FALLBACK_KRYVAVITSA = 0xFFD32F2FL
    private const val FALLBACK_SHADOW = 0xFF7B1FA2L
    private const val GUIDE_ARROW_ARGB = 0xFFFFB300L
    private const val CONTRAST_EMBLEM_ARGB = 0xFFFFFFFFL
    private const val SHADOW_ALPHA = 0.72f
    private const val RGB_HEX_LENGTH = 6
    private const val ARGB_HEX_LENGTH = 8
    private const val OPAQUE_ALPHA_MASK = 0xFF000000L

    fun paletteFor(mode: GameMode): WearBoardPalette {
        val descriptor: ContentModDescriptor? = ContentMods.byGameMode(mode.name)
        val theme = descriptor?.theme
        val assets = descriptor?.assets
        val usesSprites = assets != null && (
            assets.player != null ||
                assets.kryvavitsa != null ||
                assets.shadow != null ||
                assets.exit != null
            )
        return WearBoardPalette(
            floor = parseHexColorOrDefault(theme?.floorColor, FALLBACK_FLOOR),
            wall = parseHexColorOrDefault(theme?.wallColor, FALLBACK_WALL),
            exit = parseHexColorOrDefault(theme?.exitColor, FALLBACK_EXIT),
            player = parseHexColorOrDefault(theme?.playerColor, FALLBACK_PLAYER),
            kryvavitsa = parseHexColorOrDefault(theme?.kryvavitsaColor, FALLBACK_KRYVAVITSA),
            shadow = parseHexColorOrDefault(theme?.shadowColor, FALLBACK_SHADOW).copy(alpha = SHADOW_ALPHA),
            guideArrow = Color(GUIDE_ARROW_ARGB),
            filledActors = theme?.filledActors ?: false,
            usesSprites = usesSprites,
            contrastEmblem = Color(CONTRAST_EMBLEM_ARGB),
        )
    }

    fun parseHexColorOrDefault(raw: String?, fallbackArgb: Long): Color {
        val clean = raw?.trim()?.removePrefix("#") ?: return Color(fallbackArgb)
        val parsed = clean.toLongOrNull(16) ?: return Color(fallbackArgb)
        val argb = when (clean.length) {
            RGB_HEX_LENGTH -> parsed or OPAQUE_ALPHA_MASK
            ARGB_HEX_LENGTH -> parsed
            else -> fallbackArgb
        }
        return Color(argb)
    }
}

private val WearKncColors = Colors(
    primary = Color(0xFF4FC3F7),
    primaryVariant = Color(0xFF0288D1),
    secondary = Color(0xFF81C784),
    secondaryVariant = Color(0xFF388E3C),
    background = Color.Black,
    surface = Color(0xFF202124),
    error = Color(0xFFE57373),
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFBDC1C6),
    onError = Color.Black,
)

@Composable
fun WearKncTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colors = WearKncColors,
        content = content,
    )
}
