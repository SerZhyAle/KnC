package com.sza.knc.wear.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameType
import kotlin.math.sqrt

data class WearScreenProfile(
    val isRound: Boolean,
    val shorterEdgeDp: Int,
)

data class WearBandPlacement(
    val bottomOffset: Dp,
    val maxWidth: Dp,
)

/**
 * Pure geometry and level-profile calculations for round, compact round, and square Wear screens.
 * Keeps the 9x9 square-watch fallback as a local unranked ROUND_FIXED configuration (AD-05).
 */
object WearBoardGeometry {
    const val COMPACT_SCREEN_THRESHOLD_DP = 192
    const val SQUARE_FALLBACK_SIDE = 9
    const val ROUND_SQUARE_FRACTION = 0.70f
    const val SQUARE_INSET_DP = 4f
    const val AFFORDANCE_TOUCH_TARGET_DP = 48f

    fun levelConfigFor(
        gameType: GameType,
        levelNumber: Int,
        seed: Long,
        screen: WearScreenProfile,
    ): GameLevelConfig {
        val level = levelNumber.coerceAtLeast(1)
        return when (gameType) {
            GameType.SQUARE_GROWING -> GameLevelProgression.configFor(
                gameType = GameType.SQUARE_GROWING,
                levelNumber = level,
                seed = seed,
            )
            GameType.ROUND_FIXED -> if (screen.isRound) {
                GameLevelProgression.configFor(
                    gameType = GameType.ROUND_FIXED,
                    levelNumber = level,
                    seed = seed,
                    roundCompact = screen.shorterEdgeDp <= COMPACT_SCREEN_THRESHOLD_DP,
                )
            } else {
                // Square watches retain the original 9x9 layout as a local unranked configuration.
                GameLevelConfig(
                    levelNumber = level,
                    difficulty = GameLevelProgression.roundDifficultyForLevel(level),
                    width = SQUARE_FALLBACK_SIDE,
                    height = SQUARE_FALLBACK_SIDE,
                    shadowCount = GameLevelProgression.roundShadowCountForLevel(level),
                    seed = seed,
                    gameType = GameType.ROUND_FIXED,
                )
            }
        }
    }

    fun maxSquareSideDp(isRound: Boolean, shorterEdgeDp: Int): Float {
        val edge = shorterEdgeDp.coerceAtLeast(0).toFloat()
        return if (isRound) {
            edge * ROUND_SQUARE_FRACTION
        } else {
            (edge - SQUARE_INSET_DP * 2f).coerceAtLeast(0f)
        }
    }

    fun ringInsetDp(isRound: Boolean, shorterEdgeDp: Int): Float {
        if (!isRound) return SQUARE_INSET_DP
        val edge = shorterEdgeDp.coerceAtLeast(0).toFloat()
        return ((edge - maxSquareSideDp(true, shorterEdgeDp)) / 2f).coerceAtLeast(SQUARE_INSET_DP)
    }

    fun sideBandInsetDp(isRound: Boolean, shorterEdgeDp: Int, controlHeightDp: Float): Float {
        if (!isRound) return SQUARE_INSET_DP
        val radius = shorterEdgeDp.coerceAtLeast(0).toFloat() / 2f
        return sagitta(radius, controlHeightDp / 2f).coerceAtLeast(SQUARE_INSET_DP)
    }

    fun chordInsetDp(isRound: Boolean, shorterEdgeDp: Int, edgeOffsetDp: Float): Float {
        if (!isRound) return SQUARE_INSET_DP
        val radius = shorterEdgeDp.coerceAtLeast(0).toFloat() / 2f
        val distanceFromCentre = (radius - edgeOffsetDp).coerceIn(0f, radius)
        return sagitta(radius, distanceFromCentre).coerceAtLeast(SQUARE_INSET_DP)
    }

    fun belowSquareBandDp(
        isRound: Boolean,
        shorterEdgeDp: Int,
        bandHeightDp: Float,
    ): Pair<Float, Float> {
        if (!isRound) return 0f to Float.POSITIVE_INFINITY
        val edge = shorterEdgeDp.coerceAtLeast(0).toFloat()
        val bottomOffset = ((edge - maxSquareSideDp(true, shorterEdgeDp)) / 2f - bandHeightDp)
            .coerceAtLeast(0f)
        val sideClearance = chordInsetDp(true, shorterEdgeDp, bottomOffset) + SQUARE_INSET_DP
        val maxWidth = (edge - sideClearance * 2f).coerceAtLeast(0f)
        return bottomOffset to maxWidth
    }

    fun sagitta(radius: Float, halfChord: Float): Float =
        radius - sqrt((radius * radius - halfChord * halfChord).coerceAtLeast(0f))
}

@Composable
fun wearScreenProfile(): WearScreenProfile {
    val configuration = LocalConfiguration.current
    return WearScreenProfile(
        isRound = configuration.isScreenRound,
        shorterEdgeDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp),
    )
}

@Composable
fun wearMaxSquareSide(): Dp {
    val profile = wearScreenProfile()
    return WearBoardGeometry.maxSquareSideDp(profile.isRound, profile.shorterEdgeDp).dp
}

@Composable
fun wearRingInset(): Dp {
    val profile = wearScreenProfile()
    return WearBoardGeometry.ringInsetDp(profile.isRound, profile.shorterEdgeDp).dp
}

@Composable
fun wearBackAffordanceInset(): Dp {
    val profile = wearScreenProfile()
    return WearBoardGeometry.sideBandInsetDp(
        isRound = profile.isRound,
        shorterEdgeDp = profile.shorterEdgeDp,
        controlHeightDp = WearBoardGeometry.AFFORDANCE_TOUCH_TARGET_DP,
    ).dp
}

@Composable
fun wearBelowSquareBand(bandHeight: Dp): WearBandPlacement {
    val profile = wearScreenProfile()
    val (bottomOffset, maxWidth) = WearBoardGeometry.belowSquareBandDp(
        isRound = profile.isRound,
        shorterEdgeDp = profile.shorterEdgeDp,
        bandHeightDp = bandHeight.value,
    )
    return WearBandPlacement(
        bottomOffset = bottomOffset.dp,
        maxWidth = if (maxWidth.isInfinite()) Dp.Infinity else maxWidth.dp,
    )
}
