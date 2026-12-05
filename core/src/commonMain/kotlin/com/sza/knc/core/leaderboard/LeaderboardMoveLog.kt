package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameType

/**
 * The ordered per-level move log of a run (contract rule 2.2.5): one entry per level with a
 * sequential `levelNumber` from 1, the level seed and the ordered action list. This is the only
 * run material a ranked submission carries; it is discarded immediately after replay verification.
 */
data class LeaderboardRunMoveLog(
    val gameType: GameType,
    val boardConfiguration: String,
    val levels: List<LeaderboardLevelMoveLog>
) {
    init {
        require(boardConfiguration.isNotBlank()) { "boardConfiguration must not be blank" }
    }

    fun totalActions(): Int = levels.sumOf { it.actions.size }

    companion object {
        /**
         * Structural validation of the move log shape before any replay: sequential level numbers
         * from 1, non-empty level list, and the payload bounds of contract rule 2.2.6.
         * Returns null when the shape is valid, or the refusal the shape violates.
         */
        fun validateShape(
            gameType: GameType,
            boardConfiguration: String,
            levels: List<LeaderboardLevelMoveLog>
        ): LeaderboardRefusalCode? {
            if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
                return LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION
            }
            if (levels.isEmpty()) return LeaderboardRefusalCode.ILLEGAL_MOVE
            if (levels.size > LeaderboardWire.MAX_LEVELS) {
                return LeaderboardRefusalCode.PAYLOAD_TOO_LARGE
            }
            if (levels.sumOf { it.actions.size } > LeaderboardWire.MAX_ACTIONS) {
                return LeaderboardRefusalCode.PAYLOAD_TOO_LARGE
            }
            levels.forEachIndexed { index, level ->
                if (level.levelNumber != index + 1) {
                    return LeaderboardRefusalCode.ILLEGAL_MOVE
                }
            }
            return null
        }
    }
}

/**
 * Client-side recorder for a ranked run: appends each counted action to the current level entry
 * as play proceeds, and opens the next level entry when a level is completed. Kept in common code
 * so every edition records the identical log the server will replay.
 */
class LeaderboardMoveLogRecorder(
    private val gameType: GameType,
    private val boardConfiguration: String
) {
    private val levels = mutableListOf<LeaderboardLevelMoveLog>()
    private var currentActions = mutableListOf<LeaderboardMoveAction>()
    private var currentLevelNumber = 0
    private var currentSeed = 0L

    fun startLevel(levelNumber: Int, seed: Long) {
        finishLevel()
        currentLevelNumber = levelNumber
        currentSeed = seed
        currentActions = mutableListOf()
    }

    fun record(action: LeaderboardMoveAction) {
        require(currentLevelNumber >= 1) { "startLevel must be called before recording actions" }
        currentActions += action
    }

    fun currentLevelNumber(): Int = currentLevelNumber

    fun finishLevel() {
        if (currentLevelNumber >= 1) {
            levels += LeaderboardLevelMoveLog(
                levelNumber = currentLevelNumber,
                seed = currentSeed,
                actions = currentActions.toList()
            )
            currentLevelNumber = 0
            currentSeed = 0L
            currentActions = mutableListOf()
        }
    }

    fun build(): LeaderboardRunMoveLog {
        finishLevel()
        return LeaderboardRunMoveLog(
            gameType = gameType,
            boardConfiguration = boardConfiguration,
            levels = levels.toList()
        )
    }
}
