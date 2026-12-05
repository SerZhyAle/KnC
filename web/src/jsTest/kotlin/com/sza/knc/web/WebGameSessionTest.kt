package com.sza.knc.web

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStats
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.GameActor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class WebGameSessionTest {
    private val stamp = BuildStamp(
        appVersion = "26.1204.0000",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    @Test
    fun freshSessionPersistsBothGameTypesAndSwitchesModeWithoutReset() {
        val persisted = mutableListOf<WebGameState>()
        var now = 1_700_000_000_000L
        val session = WebGameSession(
            restore = WebSessionRestore(snapshot = null, mode = GameMode.CLASSIC, gameType = GameType.SQUARE_GROWING),
            buildStamp = stamp,
            persist = { persisted += it },
            seedSource = GameSeedSource { now },
        )

        assertEquals(1, session.state.levelNumber)
        assertEquals(GameType.SQUARE_GROWING, session.state.gameType)
        assertEquals(GameStatus.PLAYING, session.state.status)
        val initialBoard = session.state.levelState.board

        session.skipTurn()
        assertEquals(1, session.state.turns)

        session.selectMode(GameMode.KRYVAVITSA)
        assertEquals(GameMode.KRYVAVITSA, session.state.mode)
        assertEquals(initialBoard, session.state.levelState.board)
        assertEquals(1, session.state.turns)

        now += 5_000L
        session.newRun(GameType.ROUND_FIXED)
        assertEquals(GameType.ROUND_FIXED, session.state.gameType)
        assertEquals(1, session.state.levelNumber)
        assertEquals(0, session.state.turns)
        assertTrue(persisted.isNotEmpty())
    }

    @Test
    fun restoreHealsWonAndLostSnapshotsAndVoluntaryRestartPreservesScorePenalty() {
        val board = GameBoard.fromRows(
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            ".......E",
        )
        val wonState = GameLevelState(
            board = board,
            player = GameActor(GamePosition(7, 7)),
            enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(0, 0))),
            stats = GameStats(turns = 5, levelsCompleted = 1, survivalStreak = 1, score = 1000, highScore = 1000),
            config = GameLevelConfig(levelNumber = 1, width = 8, height = 8, shadowCount = 1, seed = 42L, gameType = GameType.SQUARE_GROWING),
            status = GameStatus.LEVEL_WON,
        )
        val wonSnapshot = GameStateSnapshot.fromLevelState(wonState)
        val healedWinSession = WebGameSession(
            restore = WebSessionRestore(snapshot = wonSnapshot, mode = GameMode.CLASSIC, gameType = GameType.SQUARE_GROWING),
            buildStamp = stamp,
            persist = {},
            boardGenerator = GameBoardGenerator(),
            rulesEngine = GameRulesEngine(),
            seedSource = GameSeedSource { 99L },
        )
        assertEquals(2, healedWinSession.state.levelNumber)
        assertEquals(GameStatus.PLAYING, healedWinSession.state.status)

        val lostSnapshot = GameStateSnapshot.fromLevelState(wonState.copy(status = GameStatus.GAME_OVER))
        val healedLossSession = WebGameSession(
            restore = WebSessionRestore(snapshot = lostSnapshot, mode = GameMode.CONTRAST, gameType = GameType.SQUARE_GROWING),
            buildStamp = stamp,
            persist = {},
            seedSource = GameSeedSource { 123L },
        )
        assertEquals(1, healedLossSession.state.levelNumber)
        assertEquals(GameStatus.PLAYING, healedLossSession.state.status)
        assertEquals(500, healedLossSession.state.score)

        val beforeRestartSeed = healedWinSession.state.levelState.config.seed
        healedWinSession.restartLevel()
        assertNotEquals(beforeRestartSeed, healedWinSession.state.levelState.config.seed)
        assertEquals(500, healedWinSession.state.score)
        assertEquals(GameDirection.UP.rowDelta, -1)
    }
}
