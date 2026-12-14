package com.sza.knc.desktop.game

import com.sza.knc.content.GameFeedback
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEvent
import com.sza.knc.core.game.feedback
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
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.leaderboard.LeaderboardMoveAction
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.directionToLeaderboardAction

/** What the previous launch left behind, already read and validated by the store. */
data class DesktopSessionRestore(
    val snapshot: GameStateSnapshot?,
    val mode: GameMode,
    val gameType: GameType,
    val notice: DesktopNotice = DesktopNotice.None,
    val personalRecords: PersonalRecordsStore = PersonalRecordsStore(),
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
    private val onTurnFeedback: (GameFeedback) -> Unit = {},
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    var state: DesktopGameState
        private set

    private var runMaxStreak: Int = 0

    init {
        val restored = restoredState(restore)
        state = restored.state
        runMaxStreak = restored.state.levelState.stats.survivalStreak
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

    /** Advances to the next level only if the session is still on the same won board. */
    fun autoAdvanceIfUnchanged(expectedBoardKey: List<Any>): DesktopGameState {
        val current = state
        if (current.status != GameStatus.LEVEL_WON || current.boardKey != expectedBoardKey) return current
        return continueAfterOutcome()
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
        runMaxStreak = 0
        val next = publish(freshState(gameType, state.mode, DesktopNotice.None, state.personalRecords))
        leaderboardTracker?.onRunStarted(next.levelState, customBoard = false)
        return next
    }

    fun resetPersonalRecords(): DesktopGameState = publish(
        state.copy(personalRecords = PersonalRecordsStore()),
    )

    fun dismissRunSummary(): DesktopGameState {
        if (state.runSummary == null) return state
        state = state.copy(runSummary = null)
        return state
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
            ?: return RestoredState(
                freshState(restore.gameType, restore.mode, restore.notice, restore.personalRecords),
                changed = true,
            )
        val migratedRecords = restore.personalRecords.migrateFromSnapshotHighScore(
            snapshot.config.gameType,
            snapshot.stats.highScore,
        )
        val recordsChanged = migratedRecords != restore.personalRecords || restore.notice is DesktopNotice.RecordsReset
        val restored = DesktopGameState(
            levelState = snapshot.toLevelState(),
            mode = restore.mode,
            buildStamp = buildStamp,
            customBoard = snapshot.customBoard,
            notice = restore.notice,
            personalRecords = migratedRecords,
        )
        return when (restored.status) {
            GameStatus.PLAYING -> RestoredState(restored, changed = recordsChanged)
            GameStatus.LEVEL_WON -> RestoredState(advanced(restored), changed = true)
            GameStatus.GAME_OVER -> RestoredState(restarted(restored, rulesEngine::restartLevel), changed = true)
        }
    }

    private fun applyTurn(
        current: DesktopGameState,
        result: GameTurnResult,
        action: LeaderboardMoveAction,
    ): DesktopGameState {
        result.feedback(current.mode)?.let(onTurnFeedback)
        if (!result.accepted) {
            state = current.copy(lastRejectReason = result.rejectReason, turnMoves = emptyList())
            return state
        }
        runMaxStreak = maxOf(runMaxStreak, current.levelState.stats.survivalStreak, result.state.stats.survivalStreak)
        val (nextRecords, summary) = if (result.state.status == GameStatus.GAME_OVER) {
            val outcome = current.personalRecords.recordFinishedRun(
                gameType = current.gameType,
                levelState = result.state,
                completedAtEpochMillis = clockMillis(),
                runMaxStreak = runMaxStreak,
                maxTopRuns = PersonalRecordsStore.DEFAULT_MAX_TOP_RUNS,
            )
            outcome.store to outcome.summary
        } else {
            current.personalRecords to null
        }
        val published = publish(
            current.copy(
                levelState = result.state,
                notice = DesktopNotice.None,
                lastRejectReason = null,
                turnMoves = result.actorMoves(),
                defeatLink = result.defeatLink(),
                turnSerial = current.turnSerial + 1,
                personalRecords = nextRecords,
                runSummary = summary,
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

    private fun freshState(
        gameType: GameType,
        mode: GameMode,
        notice: DesktopNotice,
        personalRecords: PersonalRecordsStore,
    ): DesktopGameState =
        DesktopGameState(
            levelState = boardGenerator.createInitialState(levelConfig(gameType, FIRST_LEVEL)),
            mode = mode,
            buildStamp = buildStamp,
            notice = notice,
            personalRecords = personalRecords,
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
        runSummary = null,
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
