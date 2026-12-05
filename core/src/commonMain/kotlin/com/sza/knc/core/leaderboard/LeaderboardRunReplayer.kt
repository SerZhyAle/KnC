package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMoveRejectReason
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType

/**
 * Deterministic authoritative replay of a ranked-run submission (contract rule 2.3): the server
 * re-derives score and move count from the move log with the shared JVM rules and never trusts the
 * client's arithmetic. `reportedScore` and `reportedMoves` are claims this replayer verifies.
 *
 * Replay determinism is pinned to the rulesVersion-1 engine constants: board generation with
 * `Random(seed + attempt * 7919)` at most 1500 attempts per level, `shadowOrderSeed = seed + turns`,
 * and the scoring constants of `GameScoring` (turn penalty 10, wall push bonus 10, shadow crush
 * bonus 50, level completion bonus 1000, restart penalty 500, floor 0).
 */
class LeaderboardRunReplayer(
    private val generator: GameBoardGenerator = GameBoardGenerator(),
    private val engine: GameRulesEngine = GameRulesEngine()
) {

    sealed interface ReplayOutcome {
        /** The authoritative values the replay derived; the run ended in the terminal loss state. */
        data class Accepted(
            val score: Int,
            val moves: Int,
            val levelsCompleted: Int
        ) : ReplayOutcome

        /** A structured refusal of the taxonomy; no refused run creates a ranking entry. */
        data class Refused(
            val code: LeaderboardRefusalCode,
            val detail: String
        ) : ReplayOutcome
    }

    /** Replays the move log and derives the authoritative score and move count. */
    fun replay(
        gameType: GameType,
        boardConfiguration: String,
        levels: List<LeaderboardLevelMoveLog>
    ): ReplayOutcome {
        LeaderboardRunMoveLog.validateShape(gameType, boardConfiguration, levels)?.let { code ->
            return ReplayOutcome.Refused(code, refusalDetail(code))
        }
        val roundCompact = boardConfiguration == ROUND_COMPACT_CONFIGURATION
        var previousState: GameLevelState? = null
        var state: GameLevelState? = null
        levels.forEachIndexed { index, level ->
            val config = GameLevelProgression.configFor(
                gameType = gameType,
                levelNumber = level.levelNumber,
                seed = level.seed,
                roundCompact = roundCompact
            )
            if (config.boardConfigurationId() != boardConfiguration) {
                return ReplayOutcome.Refused(
                    LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION,
                    refusalDetail(LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION)
                )
            }
            val levelState = generator.createInitialState(config)
            state = if (index == 0) {
                levelState
            } else {
                val previous = previousState
                when (previous?.status) {
                    GameStatus.LEVEL_WON -> engine.advanceLevel(previous, levelState)
                    GameStatus.GAME_OVER -> return ReplayOutcome.Refused(
                        LeaderboardRefusalCode.ILLEGAL_MOVE,
                        "a level follows the terminal loss state"
                    )
                    else -> return ReplayOutcome.Refused(
                        LeaderboardRefusalCode.ILLEGAL_MOVE,
                        "level ${level.levelNumber} starts before level $index ended in a win"
                    )
                }
            }
            for (action in level.actions) {
                val result = when (action) {
                    LeaderboardMoveAction.SKIP -> engine.applySkipTurn(state!!)
                    else -> engine.applyMove(state!!, directionOf(action))
                }
                if (!result.accepted && result.rejectReason == GameMoveRejectReason.NOT_PLAYING) {
                    return ReplayOutcome.Refused(
                        LeaderboardRefusalCode.ILLEGAL_MOVE,
                        "a move after the terminal state"
                    )
                }
                state = result.state
            }
            previousState = state
        }
        val finalState = state ?: return ReplayOutcome.Refused(
            LeaderboardRefusalCode.ILLEGAL_MOVE,
            "the level list is empty"
        )
        if (finalState.status != GameStatus.GAME_OVER) {
            return ReplayOutcome.Refused(
                LeaderboardRefusalCode.RUN_NOT_ENDED_IN_LOSS,
                refusalDetail(LeaderboardRefusalCode.RUN_NOT_ENDED_IN_LOSS)
            )
        }
        return ReplayOutcome.Accepted(
            score = finalState.stats.score,
            moves = levels.sumOf { it.actions.size },
            levelsCompleted = finalState.stats.levelsCompleted
        )
    }

    /**
     * Replays the submission and verifies its reported claims against the authoritative values:
     * the score and move-count check of contract rule 2.3.1. A mismatch refuses with
     * `score_mismatch`; the move-log refusals of rule 2.3.3-2.3.4 surface unchanged.
     */
    fun replayAndVerify(request: LeaderboardSubmissionRequest): ReplayOutcome {
        val outcome = replay(
            gameType = request.gameType,
            boardConfiguration = request.boardConfiguration,
            levels = request.levels
        )
        if (outcome is ReplayOutcome.Refused) return outcome
        val accepted = outcome as ReplayOutcome.Accepted
        if (accepted.score != request.reportedScore || accepted.moves != request.reportedMoves) {
            return ReplayOutcome.Refused(
                LeaderboardRefusalCode.SCORE_MISMATCH,
                refusalDetail(LeaderboardRefusalCode.SCORE_MISMATCH)
            )
        }
        return outcome
    }

    private fun directionOf(action: LeaderboardMoveAction): GameDirection = when (action) {
        LeaderboardMoveAction.UP -> GameDirection.UP
        LeaderboardMoveAction.DOWN -> GameDirection.DOWN
        LeaderboardMoveAction.LEFT -> GameDirection.LEFT
        LeaderboardMoveAction.RIGHT -> GameDirection.RIGHT
        LeaderboardMoveAction.SKIP -> error("SKIP is not a direction")
    }

    private fun refusalDetail(code: LeaderboardRefusalCode): String = when (code) {
        LeaderboardRefusalCode.SCORE_MISMATCH ->
            "reported score does not match the authoritative replay"
        LeaderboardRefusalCode.ILLEGAL_MOVE ->
            "the move log is not a legal deterministic replay"
        LeaderboardRefusalCode.RUN_NOT_ENDED_IN_LOSS ->
            "a ranked unit is one run ending in GAME_OVER (loss)"
        LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION ->
            "the board configuration is not a ranked configuration"
        LeaderboardRefusalCode.PAYLOAD_TOO_LARGE ->
            "the submission exceeds a payload bound and is never partially read"
        else -> "the submission is refused"
    }

    private companion object {
        const val ROUND_COMPACT_CONFIGURATION = "round_10x9"
    }
}
