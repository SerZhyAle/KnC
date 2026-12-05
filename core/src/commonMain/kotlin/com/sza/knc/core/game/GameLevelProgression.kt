package com.sza.knc.core.game

object GameLevelProgression {
    const val SQUARE_BOARD_SIZE_BASE = 8
    const val SQUARE_BOARD_SIZE_GROWTH_DIVISOR = 3
    const val SQUARE_BOARD_SIZE_MAX = 20

    const val ROUND_SHADOW_COUNT_BASE = 2
    const val ROUND_SHADOW_COUNT_MAX = 5
    const val ROUND_LEVELS_PER_SHADOW = 3
    const val ROUND_NORMAL_FROM_LEVEL = 4
    const val ROUND_HARD_FROM_LEVEL = 10

    fun squareBoardSizeForLevel(levelNumber: Int): Int {
        val level = levelNumber.coerceAtLeast(1)
        return (SQUARE_BOARD_SIZE_BASE + level / SQUARE_BOARD_SIZE_GROWTH_DIVISOR).coerceAtMost(SQUARE_BOARD_SIZE_MAX)
    }

    fun squareShadowCountForLevel(levelNumber: Int): Int = levelNumber.coerceAtLeast(1)

    fun roundShadowCountForLevel(levelNumber: Int): Int {
        val level = levelNumber.coerceAtLeast(1)
        return minOf(ROUND_SHADOW_COUNT_MAX, ROUND_SHADOW_COUNT_BASE + (level - 1) / ROUND_LEVELS_PER_SHADOW)
    }

    fun roundDifficultyForLevel(levelNumber: Int): GameDifficulty {
        val level = levelNumber.coerceAtLeast(1)
        return when {
            level < ROUND_NORMAL_FROM_LEVEL -> GameDifficulty.EASY
            level < ROUND_HARD_FROM_LEVEL -> GameDifficulty.NORMAL
            else -> GameDifficulty.HARD
        }
    }

    fun configFor(
        gameType: GameType,
        levelNumber: Int = 1,
        seed: Long = 0L,
        roundCompact: Boolean = false
    ): GameLevelConfig {
        val level = levelNumber.coerceAtLeast(1)
        return when (gameType) {
            GameType.SQUARE_GROWING -> {
                val size = squareBoardSizeForLevel(level)
                GameLevelConfig(
                    levelNumber = level,
                    difficulty = GameDifficulty.NORMAL,
                    width = size,
                    height = size,
                    shadowCount = squareShadowCountForLevel(level),
                    seed = seed,
                    gameType = GameType.SQUARE_GROWING
                )
            }
            GameType.ROUND_FIXED -> {
                val width = if (roundCompact) GameBoard.ROUND_COMPACT_WIDTH else GameBoard.ROUND_STANDARD_WIDTH
                val height = if (roundCompact) GameBoard.ROUND_COMPACT_HEIGHT else GameBoard.ROUND_STANDARD_HEIGHT
                GameLevelConfig(
                    levelNumber = level,
                    difficulty = roundDifficultyForLevel(level),
                    width = width,
                    height = height,
                    shadowCount = roundShadowCountForLevel(level),
                    seed = seed,
                    gameType = GameType.ROUND_FIXED
                )
            }
        }
    }
}
