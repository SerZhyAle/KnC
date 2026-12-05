package com.sza.knc.wear

import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameType
import com.sza.knc.wear.ui.common.WearBoardGeometry
import com.sza.knc.wear.ui.common.WearScreenProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearBoardGeometryTest {

    @Test
    fun roundNormalWatchUses12x11RoundFixed() {
        val config = WearBoardGeometry.levelConfigFor(
            gameType = GameType.ROUND_FIXED,
            levelNumber = 2,
            seed = 123L,
            screen = WearScreenProfile(isRound = true, shorterEdgeDp = 227),
        )
        assertEquals(GameType.ROUND_FIXED, config.gameType)
        assertEquals(GameBoard.ROUND_STANDARD_WIDTH, config.width)
        assertEquals(GameBoard.ROUND_STANDARD_HEIGHT, config.height)
        assertEquals("round_12x11", config.boardConfigurationId())
    }

    @Test
    fun roundCompactWatchUses10x9RoundFixed() {
        val config = WearBoardGeometry.levelConfigFor(
            gameType = GameType.ROUND_FIXED,
            levelNumber = 2,
            seed = 123L,
            screen = WearScreenProfile(isRound = true, shorterEdgeDp = 192),
        )
        assertEquals(GameBoard.ROUND_COMPACT_WIDTH, config.width)
        assertEquals(GameBoard.ROUND_COMPACT_HEIGHT, config.height)
        assertEquals("round_10x9", config.boardConfigurationId())
    }

    @Test
    fun squareWatchUsesUnranked9x9FallbackForRoundFixed() {
        val config = WearBoardGeometry.levelConfigFor(
            gameType = GameType.ROUND_FIXED,
            levelNumber = 4,
            seed = 456L,
            screen = WearScreenProfile(isRound = false, shorterEdgeDp = 200),
        )
        assertEquals(GameType.ROUND_FIXED, config.gameType)
        assertEquals(9, config.width)
        assertEquals(9, config.height)
        assertEquals("round_custom_9x9", config.boardConfigurationId())
    }

    @Test
    fun squareGrowingKeepsLevelProgressionOnEveryDisplay() {
        val roundCfg = WearBoardGeometry.levelConfigFor(
            gameType = GameType.SQUARE_GROWING,
            levelNumber = 6,
            seed = 789L,
            screen = WearScreenProfile(isRound = true, shorterEdgeDp = 192),
        )
        val squareCfg = WearBoardGeometry.levelConfigFor(
            gameType = GameType.SQUARE_GROWING,
            levelNumber = 6,
            seed = 789L,
            screen = WearScreenProfile(isRound = false, shorterEdgeDp = 200),
        )
        val expectedSize = GameLevelProgression.squareBoardSizeForLevel(6)
        assertEquals(expectedSize, roundCfg.width)
        assertEquals(expectedSize, roundCfg.height)
        assertEquals(roundCfg, squareCfg)
        assertEquals("square_growing", roundCfg.boardConfigurationId())
    }

    @Test
    fun roundInscribedSquareAndBottomBandStayInsideCircle() {
        val side = WearBoardGeometry.maxSquareSideDp(isRound = true, shorterEdgeDp = 192)
        assertEquals(192f * 0.70f, side, 0.01f)
        val (bottomOffset, maxWidth) = WearBoardGeometry.belowSquareBandDp(
            isRound = true,
            shorterEdgeDp = 192,
            bandHeightDp = 20f,
        )
        assertTrue(bottomOffset > 0f)
        assertTrue(maxWidth > 0f && maxWidth < 192f)
    }
}
