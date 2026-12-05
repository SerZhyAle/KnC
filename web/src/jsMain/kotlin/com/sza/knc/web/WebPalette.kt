package com.sza.knc.web

import com.sza.knc.content.ContentMods
import com.sza.knc.core.game.GameMode

/**
 * Board colours and animation flags derived from the canonical mod descriptor for [GameMode],
 * paired with shared overlay highlight colours.
 */
data class WebBoardColors(
    val floor: String,
    val wall: String,
    val exit: String,
    val player: String,
    val kryvavitsa: String,
    val shadow: String,
    val filledActors: Boolean,
    val stomp: Boolean,
    val steppedMove: Boolean,
    val grid: String,
    val border: String,
    val startHighlightFill: String,
    val startHighlightStroke: String,
    val defeatLine: String,
    val defeatHighlightFill: String,
    val defeatHighlightStroke: String,
    val guideArrow: String,
    val focusRing: String,
)

object WebPalette {
    private const val RGB_DIGITS = 6
    private const val ARGB_DIGITS = 8
    private const val HEX_RADIX = 16
    private const val ALPHA_SCALE = 255.0

    fun board(mode: GameMode): WebBoardColors {
        val mod = ContentMods.byGameMode(mode.name)
            ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
            ?: error("The canonical classic mod descriptor is missing.")
        val theme = mod.theme
        return WebBoardColors(
            floor = toCssColor(theme.floorColor),
            wall = toCssColor(theme.wallColor),
            exit = toCssColor(theme.exitColor),
            player = toCssColor(theme.playerColor),
            kryvavitsa = toCssColor(theme.kryvavitsaColor),
            shadow = toCssColor(theme.shadowColor),
            filledActors = theme.filledActors,
            stomp = theme.stompAnimation,
            steppedMove = theme.steppedMove,
            grid = "rgba(0, 0, 0, 0.20)",
            border = "#3C4043",
            startHighlightFill = "rgba(255, 213, 79, 0.33)",
            startHighlightStroke = "#FFD54F",
            defeatLine = "#E53935",
            defeatHighlightFill = "rgba(255, 82, 82, 0.40)",
            defeatHighlightStroke = "#FF7043",
            guideArrow = "#FFA000",
            focusRing = "#1976D2",
        )
    }

    /** Converts `#RRGGBB` or `#AARRGGBB` from content JSON into a valid CSS colour string. */
    fun toCssColor(hex: String): String {
        val digits = hex.removePrefix("#")
        return when (digits.length) {
            RGB_DIGITS -> "#$digits"
            ARGB_DIGITS -> {
                val a = digits.substring(0, 2).toInt(HEX_RADIX) / ALPHA_SCALE
                val r = digits.substring(2, 4).toInt(HEX_RADIX)
                val g = digits.substring(4, 6).toInt(HEX_RADIX)
                val b = digits.substring(6, 8).toInt(HEX_RADIX)
                "rgba($r, $g, $b, $a)"
            }
            else -> throw IllegalArgumentException("Unsupported colour: $hex")
        }
    }
}
