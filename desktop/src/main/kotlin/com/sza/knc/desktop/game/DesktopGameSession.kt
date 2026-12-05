package com.sza.knc.desktop.game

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

/** What the previous launch left behind, already read and validated by the store. */
data class DesktopSessionRestore(
    val snapshot: GameStateSnapshot?,
    val mode: GameMode,
    val gameType: GameType,
    val notice: DesktopNotice = DesktopNotice.None,
)

/**
 * The desktop game session. Every rule - movement, capture, scoring, level progression - is a call
 * into the shared core; this class only sequences those calls, keeps the presentation state and
 * hands every change worth keeping to [persist].
 */
class DesktopGameSession(
    restore: DesktopSessionRestore,
    private val buildStamp: BuildStamp,
    private val persist: (DesktopGameState) -> Unit,
    private val boardGenerator: GameBoardGenerator = GameBoardGenerator(),
    private val rulesEngine: GameRulesEngine = GameRulesEngine(),
    private val seedSource: GameSeedSource = GameSeedSource(System::currentTimeMillis),
    private val leaderboardTracker: LeaderboardRunTracker? = null,
) {
    var state: DesktopGameState
        private set

    init {
        val restored = restoredState(restore)
        state = restored.state
        if (restored.changed) persist(restored.state)
        if (restore.snapshot == null) {
            leaderboardTracker?.onRunStarted(restored.state.levelState, restored.state.customBoard)
        } else {
            leaderboardTracker?.onRestoredRun()
        }
    }

    fun move(direction: GameDirection): DesktopGameState {
        val current = state
        if (!current.canMove) return current
        return applyTurn(
            current = current,
            result = rulesEngine.applyMove(current.levelState, direction),
            action = directionToLeaderboardAction(direction),
        )
    }

    fun skipTurn(): DesktopGameState {
        val current = state
        if (!current.canMove) return current
        return applyTurn(
            current = current,
            result = rulesEngine.applySkipTurn(current.levelState),
            action = LeaderboardMoveAction.SKIP,
        )
    }

    /** The Enter action: the next level after a win, the same level again after a capture. */
    fun continueAfterOutcome(): DesktopGameState = when (state.status) {
        GameStatus.LEVEL_WON -> {
            val next = publish(advanced(state).copy(notice = DesktopNotice.None))
            leaderboardTracker?.onLevelAdvanced(next.levelState)
            next
        }
        GameStatus.GAME_OVER -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevel).copy(notice = DesktopNotice.None))
        }
        GameStatus.PLAYING -> state
    }

    /** Restarts the level being played or lost; the core prices both alike. */
    fun restartLevel(): DesktopGameState = when (state.status) {
        GameStatus.PLAYING -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevelVoluntarily).copy(notice = DesktopNotice.None))
        }
        GameStatus.GAME_OVER -> {
            leaderboardTracker?.onRunInvalidated()
            publish(restarted(state, rulesEngine::restartLevel).copy(notice = DesktopNotice.None))
        }
        GameStatus.LEVEL_WON -> state
    }

    /** Starts a new run at level 1 of [gameType]; a different board type is chosen only this way. */
    fun newRun(gameType: GameType = state.gameType): DesktopGameState {
        val next = publish(freshState(gameType, state.mode, DesktopNotice.None))
        leaderboardTracker?.onRunStarted(next.levelState, customBoard = false)
        return next
    }

    /** Visual modes are presentation only: the level in play never changes. */
    fun selectMode(mode: GameMode): DesktopGameState {
        if (mode == state.mode) return state
        return publish(state.copy(mode = mode, turnMoves = emptyList()))
    }

    fun dismissNotice(): DesktopGameState {
        if (state.notice == DesktopNotice.None) return state
        state = state.copy(notice = DesktopNotice.None)
        return state
    }

    private fun restoredState(restore: DesktopSessionRestore): RestoredState {
        val snapshot = restore.snapshot
            ?: return RestoredState(freshState(restore.gameType, restore.mode, restore.notice), changed = true)
        val restored = DesktopGameState(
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
        current: DesktopGameState,
        result: GameTurnResult,
        action: LeaderboardMoveAction,
    ): DesktopGameState {
        if (!result.accepted) {
            state = current.copy(lastRejectReason = result.rejectReason, turnMoves = emptyList())
            return state
        }
        val published = publish(
            current.copy(
                levelState = result.state,
                notice = DesktopNotice.None,
                lastRejectReason = null,
                turnMoves = result.actorMoves(),
                defeatLink = result.defeatLink(),
                turnSerial = current.turnSerial + 1,
            )
        )
        leaderboardTracker?.onAction(action)
        if (result.state.status == GameStatus.GAME_OVER) {
            leaderboardTracker?.onRunEndedInLoss(result.state)
        }
        return published
    }

    private fun publish(next: DesktopGameState): DesktopGameState {
        state = next
        persist(next)
        return next
    }

    private fun freshState(gameType: GameType, mode: GameMode, notice: DesktopNotice): DesktopGameState =
        DesktopGameState(
            levelState = boardGenerator.createInitialState(levelConfig(gameType, FIRST_LEVEL)),
            mode = mode,
            buildStamp = buildStamp,
            notice = notice,
        )

    private fun advanced(current: DesktopGameState): DesktopGameState {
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
        current: DesktopGameState,
        restart: (GameLevelState, GameLevelState) -> GameLevelState,
    ): DesktopGameState {
        val config = current.levelState.config
        val generated = boardGenerator.createInitialState(config.copy(seed = seedSource.nextSeed(config.levelNumber)))
        return current.onNewBoard(restart(current.levelState, generated))
    }

    private fun DesktopGameState.onNewBoard(next: GameLevelState): DesktopGameState = copy(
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

    private fun GameTurnResult.actorMoves(): List<DesktopActorMove> = events.mapNotNull { event ->
        when (event) {
            is GameEvent.PlayerMoved -> DesktopActorMove(enemyType = null, from = event.from, to = event.to)
            is GameEvent.EnemyMoved -> DesktopActorMove(enemyType = event.type, from = event.from, to = event.to)
            else -> null
        }
    }

    private fun GameTurnResult.defeatLink(): DesktopDefeatLink? {
        val level = this.state
        if (level.status != GameStatus.GAME_OVER) return null
        val capture = events.filterIsInstance<GameEvent.PlayerCaptured>().lastOrNull() ?: return null
        val enemy = level.enemies.firstOrNull { it.id == capture.enemyId } ?: return null
        return DesktopDefeatLink(player = level.player.position, enemy = enemy.position, enemyType = enemy.type)
    }

    private class RestoredState(val state: DesktopGameState, val changed: Boolean)

    private companion object {
        const val FIRST_LEVEL = 1
    }
}
