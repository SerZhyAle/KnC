package com.sza.knc.web

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEvent
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameTurnResult
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LeaderboardMoveAction
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.directionToLeaderboardAction
import kotlin.js.Date

/** Previously stored browser state already read and validated by [WebStateStore]. */
data class WebSessionRestore(
    val snapshot: GameStateSnapshot?,
    val mode: GameMode,
    val gameType: GameType,
    val notice: WebNotice = WebNotice.None,
)

/**
 * Browser game session controller. All game rules, scoring, board generation, progression and
 * snapshot serialization delegate directly to the shared core.
 */
class WebGameSession(
    restore: WebSessionRestore,
    private val buildStamp: BuildStamp,
    private val persist: (WebGameState) -> Unit,
    private val boardGenerator: GameBoardGenerator = GameBoardGenerator(),
    private val rulesEngine: GameRulesEngine = GameRulesEngine(),
    private val seedSource: GameSeedSource = GameSeedSource { Date.now().toLong() },
    private val leaderboardTracker: LeaderboardRunTracker? = null,
) {
    var state: WebGameState
        private set

    init {
        val restored = restoredState(restore)
        state = restored.state
        if (restored.changed && restored.state.notice !is WebNotice.StorageBackupFailed) {
            persist(restored.state)
        }
        if (restore.snapshot == null) {
            leaderboardTracker?.onRunStarted(restored.state.levelState, restored.state.customBoard)
        } else {
            leaderboardTracker?.onRestoredRun()
        }
    }

    fun move(direction: GameDirection): WebGameState {
        val current = state
        if (!current.canMove) return current
        return applyTurn(
            current = current,
            result = rulesEngine.applyMove(current.levelState, direction),
            action = directionToLeaderboardAction(direction),
        )
    }

    fun skipTurn(): WebGameState {
        val current = state
        if (!current.canMove) return current
        return applyTurn(
            current = current,
            result = rulesEngine.applySkipTurn(current.levelState),
            action = LeaderboardMoveAction.SKIP,
        )
    }

    fun continueAfterOutcome(): WebGameState = when (state.status) {
        GameStatus.LEVEL_WON -> {
            val next = publish(advanced(state).copy(notice = WebNotice.None))
            leaderboardTracker?.onLevelAdvanced(next.levelState)
            next
        }
        GameStatus.GAME_OVER -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevel).copy(notice = WebNotice.None))
        }
        GameStatus.PLAYING -> state
    }

    fun restartLevel(): WebGameState = when (state.status) {
        GameStatus.PLAYING -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevelVoluntarily).copy(notice = WebNotice.None))
        }
        GameStatus.GAME_OVER -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevel).copy(notice = WebNotice.None))
        }
        GameStatus.LEVEL_WON -> state
    }

    fun newRun(gameType: GameType = state.gameType): WebGameState {
        val next = publish(freshState(gameType, state.mode, WebNotice.None))
        leaderboardTracker?.onRunStarted(next.levelState, customBoard = false)
        return next
    }

    fun selectMode(mode: GameMode): WebGameState {
        if (mode == state.mode) return state
        return publish(state.copy(mode = mode, turnMoves = emptyList()))
    }

    fun dismissNotice(): WebGameState {
        if (state.notice == WebNotice.None) return state
        state = state.copy(notice = WebNotice.None)
        return state
    }

    private fun restoredState(restore: WebSessionRestore): RestoredState {
        val snapshot = restore.snapshot
            ?: return RestoredState(freshState(restore.gameType, restore.mode, restore.notice), changed = true)
        val restored = WebGameState(
            levelState = snapshot.toLevelState(),
            mode = restore.mode,
            buildStamp = buildStamp,
            customBoard = snapshot.customBoard,
            notice = restore.notice,
        )
        return when (restored.status) {
            GameStatus.PLAYING -> RestoredState(restored, changed = false)
            GameStatus.LEVEL_WON -> RestoredState(advanced(restored), changed = true)
            GameStatus.GAME_OVER -> RestoredState(restarted(restored, rulesEngine::restartLevel), changed = true)
        }
    }

    private fun applyTurn(
        current: WebGameState,
        result: GameTurnResult,
        action: LeaderboardMoveAction,
    ): WebGameState {
        if (!result.accepted) {
            state = current.copy(lastRejectReason = result.rejectReason, turnMoves = emptyList())
            return state
        }
        val published = publish(
            current.copy(
                levelState = result.state,
                notice = WebNotice.None,
                lastRejectReason = null,
                turnMoves = result.actorMoves(),
                defeatLink = result.defeatLink(),
                turnSerial = current.turnSerial + 1L,
            ),
        )
        leaderboardTracker?.onAction(action)
        if (result.state.status == GameStatus.GAME_OVER) {
            leaderboardTracker?.onRunEndedInLoss(result.state)
        }
        return published
    }

    private fun publish(next: WebGameState): WebGameState {
        state = next
        persist(next)
        return next
    }

    private fun freshState(gameType: GameType, mode: GameMode, notice: WebNotice): WebGameState =
        WebGameState(
            levelState = boardGenerator.createInitialState(levelConfig(gameType, FIRST_LEVEL)),
            mode = mode,
            buildStamp = buildStamp,
            notice = notice,
        )

    private fun advanced(current: WebGameState): WebGameState {
        val nextNumber = current.levelNumber + 1
        val nextConfig = if (current.customBoard) {
            current.levelState.config.copy(levelNumber = nextNumber, seed = seedSource.nextSeed(nextNumber))
        } else {
            levelConfig(current.gameType, nextNumber)
        }
        val next = rulesEngine.advanceLevel(current.levelState, boardGenerator.createInitialState(nextConfig))
        return current.onNewBoard(next)
    }

    private fun restarted(
        current: WebGameState,
        restart: (GameLevelState, GameLevelState) -> GameLevelState,
    ): WebGameState {
        val config = current.levelState.config
        val generated = boardGenerator.createInitialState(config.copy(seed = seedSource.nextSeed(config.levelNumber)))
        return current.onNewBoard(restart(current.levelState, generated))
    }

    private fun WebGameState.onNewBoard(next: GameLevelState): WebGameState = copy(
        levelState = next,
        lastRejectReason = null,
        turnMoves = emptyList(),
        defeatLink = null,
    )

    private fun levelConfig(gameType: GameType, levelNumber: Int): GameLevelConfig =
        GameLevelProgression.configFor(
            gameType = gameType,
            levelNumber = levelNumber,
            seed = seedSource.nextSeed(levelNumber),
        )

    private fun GameTurnResult.actorMoves(): List<WebActorMove> = events.mapNotNull { event ->
        when (event) {
            is GameEvent.PlayerMoved -> WebActorMove(enemyType = null, from = event.from, to = event.to)
            is GameEvent.EnemyMoved -> WebActorMove(enemyType = event.type, from = event.from, to = event.to)
            else -> null
        }
    }

    private fun GameTurnResult.defeatLink(): WebDefeatLink? {
        val level = this.state
        if (level.status != GameStatus.GAME_OVER) return null
        val capture = events.filterIsInstance<GameEvent.PlayerCaptured>().lastOrNull() ?: return null
        val enemy = level.enemies.firstOrNull { it.id == capture.enemyId } ?: return null
        return WebDefeatLink(player = level.player.position, enemy = enemy.position, enemyType = enemy.type)
    }

    private class RestoredState(val state: WebGameState, val changed: Boolean)

    private companion object {
        const val FIRST_LEVEL = 1
    }
}
