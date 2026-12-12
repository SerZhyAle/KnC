package com.sza.knc.android.ui.game.helpers

import com.sza.knc.android.ui.game.GameUiState
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType

enum class ResetButtonAction {
    NEW_GAME,
    NEXT_LEVEL,
    RESTART_LEVEL,
}

data class SessionControlsPolicy(
    val moveControlsEnabled: Boolean,
    val resetButtonEnabled: Boolean,
    val resetAction: ResetButtonAction,
    val resetDestructive: Boolean,
    val showRestartLevelButton: Boolean,
    val selectorsEnabled: Boolean,
    val allowBoardMovementFocus: Boolean,
)

/**
 * Pure-Kotlin state-to-UI policy governing session actions, outcome feedback deduplication,
 * and guarded win auto-advance across lifecycle transitions.
 */
object GameSessionUiPolicy {

    fun controlsFor(state: GameUiState): SessionControlsPolicy = when (state) {
        GameUiState.Loading -> SessionControlsPolicy(
            moveControlsEnabled = false,
            resetButtonEnabled = false,
            resetAction = ResetButtonAction.NEW_GAME,
            resetDestructive = false,
            showRestartLevelButton = false,
            selectorsEnabled = false,
            allowBoardMovementFocus = false,
        )
        is GameUiState.Ready -> when (state.levelState.status) {
            GameStatus.PLAYING -> SessionControlsPolicy(
                moveControlsEnabled = true,
                resetButtonEnabled = true,
                resetAction = ResetButtonAction.NEW_GAME,
                resetDestructive = true,
                showRestartLevelButton = true,
                selectorsEnabled = true,
                allowBoardMovementFocus = true,
            )
            GameStatus.LEVEL_WON -> SessionControlsPolicy(
                moveControlsEnabled = false,
                resetButtonEnabled = true,
                resetAction = ResetButtonAction.NEXT_LEVEL,
                resetDestructive = false,
                showRestartLevelButton = false,
                selectorsEnabled = true,
                allowBoardMovementFocus = false,
            )
            GameStatus.GAME_OVER -> SessionControlsPolicy(
                moveControlsEnabled = false,
                resetButtonEnabled = true,
                resetAction = ResetButtonAction.RESTART_LEVEL,
                resetDestructive = false,
                showRestartLevelButton = false,
                selectorsEnabled = true,
                allowBoardMovementFocus = false,
            )
        }
        is GameUiState.InvalidBoard,
        is GameUiState.Error -> SessionControlsPolicy(
            moveControlsEnabled = false,
            resetButtonEnabled = true,
            resetAction = ResetButtonAction.NEW_GAME,
            resetDestructive = false,
            showRestartLevelButton = false,
            selectorsEnabled = true,
            allowBoardMovementFocus = false,
        )
    }

    fun needsGameTypeSwitchConfirmation(state: GameUiState, target: GameType): Boolean =
        state is GameUiState.Ready && state.gameType != target

    fun outcomeFeedbackKey(state: GameUiState): String? {
        if (state !is GameUiState.Ready) return null
        val hasOutcome = when (state.levelState.status) {
            GameStatus.PLAYING -> false
            GameStatus.LEVEL_WON -> true
            GameStatus.GAME_OVER -> state.defeatConnection != null
        }
        return if (hasOutcome) "${state.boardInstanceId}:${state.turns}" else null
    }

    fun shouldShowOutcomeToast(state: GameUiState, lastShownOutcomeKey: String?): Boolean {
        val key = outcomeFeedbackKey(state) ?: return false
        return key != lastShownOutcomeKey
    }

    fun autoAdvanceTargetBoardId(state: GameUiState, activeScheduledBoardId: Long?): Long? =
        if (state is GameUiState.Ready &&
            state.levelState.status == GameStatus.LEVEL_WON &&
            state.boardInstanceId != activeScheduledBoardId
        ) {
            state.boardInstanceId
        } else {
            null
        }

    fun canAutoAdvanceFire(currentState: GameUiState, expectedBoardInstanceId: Long): Boolean =
        currentState is GameUiState.Ready &&
            currentState.levelState.status == GameStatus.LEVEL_WON &&
            currentState.boardInstanceId == expectedBoardInstanceId
}
