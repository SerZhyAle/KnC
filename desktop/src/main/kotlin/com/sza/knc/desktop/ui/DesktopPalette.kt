package com.sza.knc.desktop.ui

import androidx.compose.ui.graphics.Color
import com.sza.knc.content.ContentMods
import com.sza.knc.core.game.GameMode
import com.sza.knc.desktop.game.DesktopThemeMode
import java.awt.SystemColor
import java.awt.Toolkit
import kotlin.math.pow

/**
 * Semantic chrome palette roles (APP-STYLE 0.15 section 4); the Swing menu bar follows the system
 * look and feel.
 */
data class DesktopChromeColors(
    val background: Color,
    val surface: Color,
    val surfaceSunken: Color,
    val surfaceSelected: Color,
    val control: Color,
    val controlHover: Color,
    val text: Color,
    val mutedText: Color,
    val disabledText: Color,
    val accent: Color,
    val onAccent: Color,
    val link: Color,
    val outline: Color,
    val danger: Color,
    val onDanger: Color,
    val warning: Color,
    val success: Color,
)

/**
 * Board colours. Cells and actors are content colours from the canonical mod of the visual mode
 * and declare themselves outside the application theme (APP-STYLE section 5).
 */
data class DesktopBoardColors(
    val floor: Color,
    val wall: Color,
    val exit: Color,
    val player: Color,
    val kryvavitsa: Color,
    val shadow: Color,
    val filledActors: Boolean,
    val stomp: Boolean,
    val steppedMove: Boolean,
    val grid: Color,
    val border: Color,
    val startHighlightFill: Color,
    val startHighlightStroke: Color,
    val defeatLine: Color,
    val defeatHighlightFill: Color,
    val defeatHighlightStroke: Color,
    val guideArrow: Color,
    val focusRing: Color,
)

object DesktopPalette {
    const val HIGH_CONTRAST_PROPERTY = "win.highContrast.on"

    /** The plate behind the white app glyph, as the Android launcher icon draws it (`knc_identity_plate`). */
    val IDENTITY_PLATE = Color(0xFF162436)
    private const val RGB_DIGITS = 6
    private const val ARGB_DIGITS = 8
    private const val HEX_RADIX = 16

    val LIGHT = DesktopChromeColors(
        background = Color(0xFFFAFAFA),
        surface = Color(0xFFFFFFFF),
        surfaceSunken = Color(0xFFF1F3F5),
        surfaceSelected = Color(0xFFE3F0FC),
        control = Color(0xFFFFFFFF),
        controlHover = Color(0xFFEDF2F7),
        text = Color(0xFF1A1D21),
        mutedText = Color(0xFF525860),
        disabledText = Color(0xFF5E646C),
        accent = Color(0xFF1565C0),
        onAccent = Color(0xFFFFFFFF),
        link = Color(0xFF1258A8),
        outline = Color(0xFF727880),
        danger = Color(0xFFB71C1C),
        onDanger = Color(0xFFFFFFFF),
        warning = Color(0xFF9A5B00),
        success = Color(0xFF1B7A34),
    )

    val DARK = DesktopChromeColors(
        background = Color(0xFF16191D),
        surface = Color(0xFF1E2228),
        surfaceSunken = Color(0xFF111418),
        surfaceSelected = Color(0xFF1F3349),
        control = Color(0xFF262B33),
        controlHover = Color(0xFF303640),
        text = Color(0xFFF1F3F5),
        mutedText = Color(0xFFB0B8C2),
        disabledText = Color(0xFF8B949E),
        accent = Color(0xFF64B5F6),
        onAccent = Color(0xFF0D1926),
        link = Color(0xFF7CC4FA),
        outline = Color(0xFF646E7A),
        danger = Color(0xFFFF6B6B),
        onDanger = Color(0xFF16191D),
        warning = Color(0xFFFFB74D),
        success = Color(0xFF66BB6A),
    )

    fun isHighContrast(): Boolean =
        Toolkit.getDefaultToolkit().getDesktopProperty(HIGH_CONTRAST_PROPERTY) == true

    /** Backwards-compatible helper defaulting to light when High Contrast is off. */
    fun chrome(highContrast: Boolean): DesktopChromeColors =
        chrome(DesktopThemeMode.LIGHT, systemDark = false, highContrast = highContrast)

    /** High Contrast always takes precedence over System, Light and Dark (APP-SETTINGS rule 6). */
    fun chrome(mode: DesktopThemeMode, systemDark: Boolean, highContrast: Boolean): DesktopChromeColors {
        if (highContrast) return systemChrome()
        val useDark = when (mode) {
            DesktopThemeMode.SYSTEM -> systemDark
            DesktopThemeMode.LIGHT -> false
            DesktopThemeMode.DARK -> true
        }
        return if (useDark) DARK else LIGHT
    }

    fun board(mode: GameMode, highContrast: Boolean): DesktopBoardColors {
        val mod = ContentMods.byGameMode(mode.name)
            ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
            ?: error("The canonical classic mod descriptor is missing.")
        val theme = mod.theme
        return DesktopBoardColors(
            floor = parseHex(theme.floorColor),
            wall = parseHex(theme.wallColor),
            exit = parseHex(theme.exitColor),
            player = parseHex(theme.playerColor),
            kryvavitsa = parseHex(theme.kryvavitsaColor),
            shadow = parseHex(theme.shadowColor),
            filledActors = theme.filledActors,
            stomp = theme.stompAnimation,
            steppedMove = theme.steppedMove,
            grid = Color(0x33000000),
            border = Color(0xFF3C4043),
            startHighlightFill = Color(0x55FFD54F),
            startHighlightStroke = Color(0xFFFFD54F),
            defeatLine = Color(0xFFE53935),
            defeatHighlightFill = Color(0x66FF5252),
            defeatHighlightStroke = Color(0xFFFF7043),
            guideArrow = Color(0xFFFFA000),
            focusRing = if (highContrast) SystemColor.textHighlight.toCompose() else LIGHT.accent,
        )
    }

    /** Parses `#RRGGBB` or `#AARRGGBB`, the forms the content validator accepts. */
    fun parseHex(hex: String): Color {
        val digits = hex.removePrefix("#")
        val argb = when (digits.length) {
            RGB_DIGITS -> "FF$digits"
            ARGB_DIGITS -> digits
            else -> throw IllegalArgumentException("Unsupported colour: $hex")
        }
        return Color(argb.toLong(HEX_RADIX))
    }

    /** WCAG 2.1 relative contrast ratio between two opaque colours. */
    fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun linear(channel: Float): Double {
            val c = channel.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
    }

    private fun systemChrome(): DesktopChromeColors = DesktopChromeColors(
        background = SystemColor.window.toCompose(),
        surface = SystemColor.window.toCompose(),
        surfaceSunken = SystemColor.control.toCompose(),
        surfaceSelected = SystemColor.textHighlight.toCompose(),
        control = SystemColor.control.toCompose(),
        controlHover = SystemColor.controlHighlight.toCompose(),
        text = SystemColor.windowText.toCompose(),
        mutedText = SystemColor.windowText.toCompose(),
        disabledText = SystemColor.textInactiveText.toCompose(),
        accent = SystemColor.textHighlight.toCompose(),
        onAccent = SystemColor.textHighlightText.toCompose(),
        link = SystemColor.textHighlight.toCompose(),
        outline = SystemColor.windowText.toCompose(),
        danger = SystemColor.textHighlight.toCompose(),
        onDanger = SystemColor.textHighlightText.toCompose(),
        warning = SystemColor.windowText.toCompose(),
        success = SystemColor.windowText.toCompose(),
    )

    private fun java.awt.Color.toCompose(): Color = Color(red, green, blue, alpha)
}
