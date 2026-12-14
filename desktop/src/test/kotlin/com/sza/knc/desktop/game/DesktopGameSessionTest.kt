package com.sza.knc.desktop.game

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameActor
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopGameSessionTest {
    private val stamp = BuildStamp(appVersion = "0.0.0-test")
    private val saves = mutableListOf<DesktopGameState>()
    private val feedback = mutableListOf<GameFeedback>()

    private fun session(
        snapshot: GameStateSnapshot? = null,
        mode: GameMode = GameMode.CLASSIC,
        gameType: GameType = GameType.SQUARE_GROWING,
        notice: DesktopNotice = DesktopNotice.None,
    ) = DesktopGameSession(
        restore = DesktopSessionRestore(snapshot, mode, gameType, notice),
        buildStamp = stamp,
        persist = { saves += it },
        seedSource = GameSeedSource { CLOCK },
        onTurnFeedback = { feedback += it },
    )

    private fun generatedLevel(gameType: GameType, levelNumber: Int): GameLevelState =
        GameBoardGenerator().createInitialState(
            GameLevelProgression.configFor(gameType = gameType, levelNumber = levelNumber, seed = SEED),
        )

    /** An 8 by 8 level-one board drawn by hand; `P` is the player and `K` the Kryvavitsa. */
    private fun craftedLevel(vararg rows: String): GameLevelState {
        fun find(mark: Char): GamePosition {
            val row = rows.indexOfFirst { mark in it }
            return GamePosition(row, rows[row].indexOf(mark))
        }
        return GameLevelState(
            board = GameBoard.fromRows(*rows),
            player = GameActor(find('P')),
            enemies = listOf(GameEnemy(id = "k", type = GameEnemyType.KRYVAVITSA, position = find('K'))),
            config = GameLevelProgression.configFor(gameType = GameType.SQUARE_GROWING, levelNumber = 1, seed = SEED),
        )
    }

    private fun snapshotOf(level: GameLevelState) = GameStateSnapshot.fromLevelState(level)

    @Test
    fun missingSaveStartsLevelOneOfThePreferredTypeAndModeAndSavesIt() {
        val session = session(mode = GameMode.KRYVAVITSA, gameType = GameType.ROUND_FIXED)

        assertEquals(1, session.state.levelNumber)
        assertEquals(GameType.ROUND_FIXED, session.state.gameType)
        assertEquals(GameMode.KRYVAVITSA, session.state.mode)
        assertEquals(GameStatus.PLAYING, session.state.status)
        assertEquals(1, saves.size)
    }

    @Test
    fun playingSnapshotIsRestoredAsItWasWithoutAWrite() {
        val level = generatedLevel(GameType.SQUARE_GROWING, levelNumber = 3)

        val session = session(snapshot = snapshotOf(level), mode = GameMode.CONTRAST)

        assertEquals(level, session.state.levelState)
        assertEquals(GameMode.CONTRAST, session.state.mode)
        assertTrue(saves.isEmpty())
    }

    @Test
    fun wonSnapshotHealsIntoTheNextLevel() {
        val won = generatedLevel(GameType.SQUARE_GROWING, levelNumber = 2).copy(status = GameStatus.LEVEL_WON)

        val session = session(snapshot = snapshotOf(won))

        assertEquals(3, session.state.levelNumber)
        assertEquals(GameStatus.PLAYING, session.state.status)
        assertEquals(1, saves.size)
    }

    @Test
    fun lostSnapshotHealsIntoTheSameLevel() {
        val lost = generatedLevel(GameType.ROUND_FIXED, levelNumber = 4).copy(status = GameStatus.GAME_OVER)

        val session = session(snapshot = snapshotOf(lost), gameType = GameType.ROUND_FIXED)

        assertEquals(4, session.state.levelNumber)
        assertEquals(GameType.ROUND_FIXED, session.state.gameType)
        assertEquals(GameStatus.PLAYING, session.state.status)
        assertEquals(1, saves.size)
    }

    @Test
    fun visualModeChangeKeepsTheLevelAndIsSaved() {
        val session = session()
        val before = session.state.levelState

        session.selectMode(GameMode.KRYVAVITSA)

        assertEquals(before, session.state.levelState)
        assertEquals(GameMode.KRYVAVITSA, session.state.mode)
        assertEquals(GameMode.KRYVAVITSA, saves.last().mode)
    }

    @Test
    fun newRunCanSwitchTheBoardType() {
        val session = session(snapshot = snapshotOf(generatedLevel(GameType.SQUARE_GROWING, levelNumber = 5)))

        session.newRun(GameType.ROUND_FIXED)

        assertEquals(GameType.ROUND_FIXED, session.state.gameType)
        assertEquals(1, session.state.levelNumber)
        assertEquals(GameType.ROUND_FIXED, saves.last().gameType)
    }

    @Test
    fun skippedTurnCountsATurnAndStartsAnAnimationStep() {
        val session = session()
        val before = session.state

        val after = session.skipTurn()

        assertEquals(before.levelState.stats.turns + 1, after.levelState.stats.turns)
        assertEquals(before.turnSerial + 1, after.turnSerial)
    }

    @Test
    fun storageNoticeStaysUntilTheFirstAcceptedAction() {
        val notice = DesktopNotice.StorageReset("knc-desktop.properties.unreadable-20261203-120000")
        val session = session(notice = notice)
        assertEquals(notice, session.state.notice)

        session.skipTurn()

        assertEquals(DesktopNotice.None, session.state.notice)
    }

    @Test
    fun blockedMoveSpendsTurnAndAdvancesEnemies() {
        val level = craftedLevel(
            "P......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            ".......K",
        )
        val session = session(snapshot = snapshotOf(level))

        val after = session.move(GameDirection.LEFT)

        assertEquals(GamePosition(0, 0), after.levelState.player.position)
        assertEquals(1, after.levelState.stats.turns)
        assertNull(after.lastRejectReason)
        assertEquals(1, after.turnSerial)
        assertTrue(after.turnMoves.any { it.enemyType == GameEnemyType.KRYVAVITSA })
        assertEquals(1, saves.size)
    }

    @Test
    fun moveAfterTerminalStateChangesNothingAndWritesNothing() {
        val level = craftedLevel(
            "PK......",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            ".......E",
        )
        val session = session(snapshot = snapshotOf(level))
        val lost = session.move(GameDirection.RIGHT)
        assertEquals(GameStatus.GAME_OVER, lost.status)
        val savesAtLoss = saves.size

        val after = session.move(GameDirection.LEFT)

        assertEquals(lost.levelState, after.levelState)
        assertEquals(lost.turnSerial, after.turnSerial)
        assertEquals(savesAtLoss, saves.size)
    }

    @Test
    fun reachingTheExitWinsAndEnterOpensTheNextLevel() {
        val session = session(
            snapshot = snapshotOf(
                craftedLevel(
                    "PE......",
                    "........",
                    "........",
                    "........",
                    "........",
                    "........",
                    "........",
                    ".......K",
                ),
            ),
        )

        val won = session.move(GameDirection.RIGHT)

        assertEquals(GameStatus.LEVEL_WON, won.status)
        assertFalse(won.canMove)
        assertEquals(listOf(DesktopActorMove(null, GamePosition(0, 0), GamePosition(0, 1))), won.turnMoves)

        val next = session.continueAfterOutcome()

        assertEquals(2, next.levelNumber)
        assertEquals(GameStatus.PLAYING, next.status)
        assertEquals(won.levelState.stats.levelsCompleted, next.levelState.stats.levelsCompleted)
        assertEquals(next, saves.last())
    }

    @Test
    fun captureLinksTheActorsAndEnterRetriesTheLevel() {
        val session = session(
            snapshot = snapshotOf(
                craftedLevel(
                    "PK......",
                    "........",
                    "........",
                    "........",
                    "........",
                    "........",
                    "........",
                    ".......E",
                ),
            ),
        )

        val lost = session.move(GameDirection.RIGHT)

        assertEquals(GameStatus.GAME_OVER, lost.status)
        val link = assertNotNull(lost.defeatLink)
        assertEquals(GamePosition(0, 1), link.enemy)
        assertEquals(GameEnemyType.KRYVAVITSA, link.enemyType)

        val retry = session.continueAfterOutcome()

        assertEquals(1, retry.levelNumber)
        assertEquals(GameStatus.PLAYING, retry.status)
        assertNull(retry.defeatLink)
        assertNotEquals(lost.boardKey, retry.boardKey)
    }

    @Test
    fun restartWhilePlayingKeepsTheLevelOnANewBoard() {
        val session = session(snapshot = snapshotOf(generatedLevel(GameType.SQUARE_GROWING, levelNumber = 2)))
        val before = session.state

        val after = session.restartLevel()

        assertEquals(before.levelNumber, after.levelNumber)
        assertEquals(GameStatus.PLAYING, after.status)
        assertNotEquals(before.boardKey, after.boardKey)
    }

    @Test
    fun autoAdvanceAdvancesWonBoardOnceAndIgnoresStaleCallbacks() {
        val winLevel = craftedLevel(
            "......PE",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "K.......",
        )
        val autoSession = session(snapshot = snapshotOf(winLevel))
        val won = autoSession.move(GameDirection.RIGHT)
        assertEquals(GameStatus.LEVEL_WON, won.status)
        val wonBoardKey = won.boardKey

        // Wrong board key is ignored.
        val wrongKey = autoSession.autoAdvanceIfUnchanged(listOf(999, 0L))
        assertEquals(GameStatus.LEVEL_WON, wrongKey.status)
        assertEquals(1, wrongKey.levelNumber)

        // Matching board key advances once to level 2.
        val advanced = autoSession.autoAdvanceIfUnchanged(wonBoardKey)
        assertEquals(2, advanced.levelNumber)
        assertEquals(GameStatus.PLAYING, advanced.status)

        // Re-firing the same timer after advancing is a no-op.
        val secondFire = autoSession.autoAdvanceIfUnchanged(wonBoardKey)
        assertEquals(advanced, secondFire)

        // Manual continue before timer fires also prevents double-advance.
        val manualSession = session(snapshot = snapshotOf(winLevel))
        val manualWon = manualSession.move(GameDirection.RIGHT)
        assertEquals(GameStatus.LEVEL_WON, manualWon.status)
        val afterManual = manualSession.continueAfterOutcome()
        assertEquals(2, afterManual.levelNumber)
        assertEquals(afterManual, manualSession.autoAdvanceIfUnchanged(manualWon.boardKey))
    }

    @Test
    fun movesBlockedMovesAndSkippedTurnsReportTheirFeedback() {
        val level = craftedLevel(
            "P......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            ".......K",
        )
        val session = session(snapshot = snapshotOf(level), mode = GameMode.KRYVAVITSA)

        session.move(GameDirection.UP)
        session.move(GameDirection.RIGHT)
        session.skipTurn()

        assertEquals(
            listOf(
                GameFeedback(GameCue.BLOCKED, stomp = true, haptic = null),
                GameFeedback(GameCue.STEP, stomp = true, haptic = null),
                GameFeedback(action = null, stomp = true, haptic = null),
            ),
            feedback,
        )
    }

    private companion object {
        const val CLOCK = 1_000L
        const val SEED = 20_261_203L
    }
}
