package com.sza.knc.desktop.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameMoveRejectReason
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.game.RunSummary

/** A one-shot message shown in the status line until the next game action. */
sealed interface DesktopNotice {
    data object None : DesktopNotice

    /** The saved game could not be read: it was kept as [backupFileName] and a new run started. */
    data class StorageReset(val backupFileName: String?) : DesktopNotice

    /** Saved personal records were unreadable and have been reset without touching the active game. */
    data object RecordsReset : DesktopNotice
}

/** One actor step of the last accepted turn; [enemyType] is null for the player. */
data class DesktopActorMove(
    val enemyType: GameEnemyType?,
    val from: GamePosition,
    val to: GamePosition,
)

/** The capture that ended the level, drawn as a line between the two actors. */
data class DesktopDefeatLink(
    val player: GamePosition,
    val enemy: GamePosition,
    val enemyType: GameEnemyType,
)

data class DesktopGameState(
    val levelState: GameLevelState,
    val mode: GameMode,
    val buildStamp: BuildStamp,
    val customBoard: Boolean = false,
    val notice: DesktopNotice = DesktopNotice.None,
    val lastRejectReason: GameMoveRejectReason? = null,
    val turnMoves: List<DesktopActorMove> = emptyList(),
    val defeatLink: DesktopDefeatLink? = null,
    val turnSerial: Int = 0,
    val personalRecords: PersonalRecordsStore = PersonalRecordsStore(),
    val runSummary: RunSummary? = null,
) {
    val gameType: GameType get() = levelState.config.gameType
    val status: GameStatus get() = levelState.status
    val levelNumber: Int get() = levelState.config.levelNumber
    val bestScore: Int get() = personalRecords.liveBestScore(gameType, levelState.stats.score, levelState.stats.highScore)
    val canMove: Boolean get() = levelState.status == GameStatus.PLAYING

    /** True once the run holds progress that a new run would discard. */
    val hasProgress: Boolean get() = levelNumber > 1 || levelState.stats.turns > 0

    /** Changes whenever a different board is on screen: a new level, a restart or a new run. */
    val boardKey: List<Any> get() = listOf(
        levelNumber,
        levelState.config.seed,
        gameType,
        levelState.board.width,
        levelState.board.height,
    )
}
