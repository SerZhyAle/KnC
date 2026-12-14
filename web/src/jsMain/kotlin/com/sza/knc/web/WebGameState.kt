package com.sza.knc.web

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

/** Non-blocking storage notice shown above the board when a prior snapshot could not be read. */
sealed interface WebNotice {
    data object None : WebNotice
    data class StorageReset(val backupKey: String) : WebNotice
    data object StorageBackupFailed : WebNotice
    data object RecordsReset : WebNotice
}

/** One actor move produced by the latest accepted turn, used for transition animation. */
data class WebActorMove(
    val enemyType: GameEnemyType?,
    val from: GamePosition,
    val to: GamePosition,
)

/** Capturing enemy and player coordinates on GAME_OVER, highlighted on the board. */
data class WebDefeatLink(
    val player: GamePosition,
    val enemy: GamePosition,
    val enemyType: GameEnemyType,
)

/** Immutable presentation snapshot of the active browser game session. */
data class WebGameState(
    val levelState: GameLevelState,
    val mode: GameMode,
    val buildStamp: BuildStamp,
    val customBoard: Boolean = false,
    val notice: WebNotice = WebNotice.None,
    val lastRejectReason: GameMoveRejectReason? = null,
    val turnMoves: List<WebActorMove> = emptyList(),
    val defeatLink: WebDefeatLink? = null,
    val turnSerial: Long = 0L,
    val personalRecords: PersonalRecordsStore = PersonalRecordsStore(),
    val runSummary: RunSummary? = null,
) {
    val status: GameStatus get() = levelState.status
    val gameType: GameType get() = levelState.config.gameType
    val levelNumber: Int get() = levelState.config.levelNumber
    val score: Int get() = levelState.stats.score
    val highScore: Int get() = levelState.stats.highScore
    val bestScore: Int get() = personalRecords.liveBestScore(gameType, score, highScore)
    val turns: Int get() = levelState.stats.turns
    val wallPushes: Int get() = levelState.stats.wallPushes
    val canMove: Boolean get() = status == GameStatus.PLAYING
    val boardKey: String
        get() = "${levelState.config.gameType.name}:${levelState.config.levelNumber}:" +
            "${levelState.config.seed}:${levelState.config.width}x${levelState.config.height}"
}
