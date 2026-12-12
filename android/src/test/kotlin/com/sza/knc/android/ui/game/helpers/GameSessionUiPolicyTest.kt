package com.sza.knc.android.ui.game.helpers

import com.sza.knc.android.ui.game.GameDefeatConnection
import com.sza.knc.android.ui.game.GameUiState
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameActor
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardValidationError
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSessionUiPolicyTest {

    private val buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64))

    @Test
    fun controlsFor_matchesReferenceActionsAcrossAllSixSessionStates() {
        val loading = GameSessionUiPolicy.controlsFor(GameUiState.Loading)
        assertFalse(loading.moveControlsEnabled)
        assertFalse(loading.resetButtonEnabled)
        assertFalse(loading.selectorsEnabled)
        assertFalse(loading.allowBoardMovementFocus)

        val playing = GameSessionUiPolicy.controlsFor(readyState(GameStatus.PLAYING))
        assertTrue(playing.moveControlsEnabled)
        assertTrue(playing.resetButtonEnabled)
        assertEquals(ResetButtonAction.NEW_GAME, playing.resetAction)
        assertTrue(playing.resetDestructive)
        assertTrue(playing.showRestartLevelButton)
        assertTrue(playing.selectorsEnabled)
        assertTrue(playing.allowBoardMovementFocus)

        val won = GameSessionUiPolicy.controlsFor(readyState(GameStatus.LEVEL_WON))
        assertFalse(won.moveControlsEnabled)
        assertTrue(won.resetButtonEnabled)
        assertEquals(ResetButtonAction.NEXT_LEVEL, won.resetAction)
        assertFalse(won.resetDestructive)
        assertFalse(won.showRestartLevelButton)
        assertFalse(won.allowBoardMovementFocus)

        val lost = GameSessionUiPolicy.controlsFor(readyState(GameStatus.GAME_OVER))
        assertFalse(lost.moveControlsEnabled)
        assertTrue(lost.resetButtonEnabled)
        assertEquals(ResetButtonAction.RESTART_LEVEL, lost.resetAction)
        assertFalse(lost.resetDestructive)
        assertFalse(lost.showRestartLevelButton)
        assertFalse(lost.allowBoardMovementFocus)

        val invalid = GameSessionUiPolicy.controlsFor(
            GameUiState.InvalidBoard(setOf(GameBoardValidationError.MISSING_EXIT))
        )
        assertFalse(invalid.moveControlsEnabled)
        assertTrue(invalid.resetButtonEnabled)
        assertEquals(ResetButtonAction.NEW_GAME, invalid.resetAction)
        assertFalse(invalid.resetDestructive)
        assertFalse(invalid.showRestartLevelButton)

        val error = GameSessionUiPolicy.controlsFor(GameUiState.Error("boom"))
        assertFalse(error.moveControlsEnabled)
        assertTrue(error.resetButtonEnabled)
        assertEquals(ResetButtonAction.NEW_GAME, error.resetAction)
        assertFalse(error.resetDestructive)
    }

    @Test
    fun needsGameTypeSwitchConfirmation_requiresConfirmationOnlyForReadyTypeChange() {
        val playingSquare = readyState(GameStatus.PLAYING, GameType.SQUARE_GROWING)
        assertTrue(GameSessionUiPolicy.needsGameTypeSwitchConfirmation(playingSquare, GameType.ROUND_FIXED))
        assertFalse(GameSessionUiPolicy.needsGameTypeSwitchConfirmation(playingSquare, GameType.SQUARE_GROWING))
        assertFalse(GameSessionUiPolicy.needsGameTypeSwitchConfirmation(GameUiState.Error("err"), GameType.ROUND_FIXED))
        assertFalse(
            GameSessionUiPolicy.needsGameTypeSwitchConfirmation(
                GameUiState.InvalidBoard(setOf(GameBoardValidationError.INVALID_SIZE)),
                GameType.ROUND_FIXED,
            )
        )
    }

    @Test
    fun outcomeFeedbackAndAutoAdvanceGuards_fireOncePerTerminalBoardAndBlockStaleTimers() {
        val lost = readyState(GameStatus.GAME_OVER, boardInstanceId = 10L)
        val key = GameSessionUiPolicy.outcomeFeedbackKey(lost)
        assertEquals("10:0", key)
        assertTrue(GameSessionUiPolicy.shouldShowOutcomeToast(lost, lastShownOutcomeKey = null))
        assertFalse(GameSessionUiPolicy.shouldShowOutcomeToast(lost, lastShownOutcomeKey = key))
        assertTrue(
            GameSessionUiPolicy.shouldShowOutcomeToast(
                readyState(GameStatus.GAME_OVER, boardInstanceId = 11L),
                lastShownOutcomeKey = key,
            )
        )

        val won = readyState(GameStatus.LEVEL_WON, boardInstanceId = 20L)
        assertTrue(GameSessionUiPolicy.shouldShowOutcomeToast(won, lastShownOutcomeKey = key))
        assertFalse(GameSessionUiPolicy.shouldShowOutcomeToast(won, lastShownOutcomeKey = "20:0"))
        assertFalse(GameSessionUiPolicy.shouldShowOutcomeToast(readyState(GameStatus.PLAYING), lastShownOutcomeKey = null))
        assertEquals(20L, GameSessionUiPolicy.autoAdvanceTargetBoardId(won, activeScheduledBoardId = null))
        assertNull(GameSessionUiPolicy.autoAdvanceTargetBoardId(won, activeScheduledBoardId = 20L))
        assertTrue(GameSessionUiPolicy.canAutoAdvanceFire(won, expectedBoardInstanceId = 20L))
        assertFalse(
            GameSessionUiPolicy.canAutoAdvanceFire(
                readyState(GameStatus.PLAYING, boardInstanceId = 21L),
                expectedBoardInstanceId = 20L,
            )
        )
    }

    private fun readyState(
        status: GameStatus,
        gameType: GameType = GameType.SQUARE_GROWING,
        boardInstanceId: Long = 1L,
    ): GameUiState.Ready {
        val board = GameBoard.fromRows(
            ".......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        )
        return GameUiState.Ready(
            levelState = GameLevelState(
                board = board,
                player = GameActor(GamePosition(0, 0)),
                enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(0, 1))),
                config = GameLevelConfig(width = 8, height = 8, gameType = gameType),
                status = status,
            ),
            defeatConnection = if (status == GameStatus.GAME_OVER) {
                GameDefeatConnection(GamePosition(0, 0), GamePosition(0, 1), GameEnemyType.KRYVAVITSA)
            } else {
                null
            },
            buildStamp = buildStamp,
            boardInstanceId = boardInstanceId,
        )
    }
}
