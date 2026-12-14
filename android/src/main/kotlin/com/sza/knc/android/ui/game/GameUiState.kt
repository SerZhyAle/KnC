package com.sza.knc.android.ui.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardValidationError
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameMoveRejectReason
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.RunSummary

sealed interface GameUiState {
    data object Loading : GameUiState

    data class Ready(
        val levelState: GameLevelState,
        val mode: GameMode = GameMode.CLASSIC,
        val customBoard: Boolean = false,
        val storageReset: Boolean = false,
        val unreadableBoardWarning: Boolean = false,
        val defeatConnection: GameDefeatConnection? = null,
        val lastRejectReason: GameMoveRejectReason? = null,
        val turnMoves: List<GameActorMove> = emptyList(),
        val buildStamp: BuildStamp,
        val boardInstanceId: Long = 0L,
        val showIntroHint: Boolean = true,
        val bestScore: Int = 0,
        val runSummary: RunSummary? = null,
        val recordsResetNotice: Boolean = false,
    ) : GameUiState {
        val canAcceptMoves: Boolean
            get() = levelState.status == GameStatus.PLAYING
        val levelNumber: Int
            get() = levelState.config.levelNumber
        val score: Int
            get() = levelState.stats.score
        val turns: Int
            get() = levelState.stats.turns
        val gameType: GameType
            get() = levelState.config.gameType
    }

    data class InvalidBoard(
        val errors: Set<GameBoardValidationError>,
        val mode: GameMode = GameMode.CLASSIC,
        val gameType: GameType = GameType.SQUARE_GROWING,
    ) : GameUiState

    data class Error(
        val message: String? = null,
        val mode: GameMode = GameMode.CLASSIC,
        val gameType: GameType = GameType.SQUARE_GROWING,
    ) : GameUiState
}

data class GameDefeatConnection(
    val playerPosition: GamePosition,
    val enemyPosition: GamePosition,
    val enemyType: GameEnemyType,
)

data class GameActorMove(
    val actor: GameMoveActor,
    val from: GamePosition,
    val to: GamePosition,
)

enum class GameMoveActor {
    PLAYER,
    KRYVAVITSA,
    SHADOW,
}
