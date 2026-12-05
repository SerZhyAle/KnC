package com.sza.knc.android.ui.game.helpers

import com.sza.knc.android.ui.game.GameActorMove
import com.sza.knc.android.ui.game.GameDefeatConnection
import com.sza.knc.android.ui.game.GameMoveActor
import com.sza.knc.android.ui.game.GameUiState
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameActor
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameBoardRenderMapperTest {

    @Test
    fun mapRoundBoard_preservesVoidCellsGuideArrowTransitionsAndDefeatConnection() {
        val board = GameBoard.createRoundTemplate(
            GameBoard.ROUND_STANDARD_WIDTH,
            GameBoard.ROUND_STANDARD_HEIGHT,
        ).withCell(GamePosition(1, 9), com.sza.knc.core.game.GameCell.EXIT)
        val levelState = GameLevelState(
            board = board,
            player = GameActor(GamePosition(5, 5)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(5, 6))),
            config = GameLevelConfig(
                levelNumber = 2,
                width = GameBoard.ROUND_STANDARD_WIDTH,
                height = GameBoard.ROUND_STANDARD_HEIGHT,
                seed = 77L,
                gameType = GameType.ROUND_FIXED,
            ),
            status = GameStatus.GAME_OVER,
        )
        val ready = GameUiState.Ready(
            levelState = levelState,
            mode = GameMode.KRYVAVITSA,
            defeatConnection = GameDefeatConnection(
                playerPosition = GamePosition(5, 5),
                enemyPosition = GamePosition(5, 6),
                enemyType = GameEnemyType.KRYVAVITSA,
            ),
            turnMoves = listOf(GameActorMove(GameMoveActor.PLAYER, GamePosition(5, 4), GamePosition(5, 5))),
            buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
        )
        val labels = GameBoardAccessibilityLabels("Monster") { actor, row, col, w, h ->
            "$actor $row,$col $w/$h"
        }

        val mapped = GameBoardRenderMapper().map(ready, labels)
        assertFalse(mapped.isPlayableCell(0, 0))
        assertTrue(mapped.isPlayableCell(5, 5))
        assertEquals(GameBoardBaseCell.VOID, mapped.cells.first().baseCell)
        assertEquals(GameBoardGuideArrow(5, 5, 1, 9), mapped.guideArrow)
        assertEquals(1, mapped.actorTransitions.size)
        assertNotNull(mapped.defeatConnection)
        assertEquals("Monster 6,6 12/11", mapped.contentDescription)
    }

    @Test
    fun boardIdentityAndIntroHint_trackInstanceAndModeWithoutResettingOnSkinSwitch() {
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
        val playing = GameLevelState(
            board = board,
            player = GameActor(GamePosition(1, 1)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(6, 6))),
            config = GameLevelConfig(levelNumber = 1, width = 8, height = 8, seed = 42L),
            status = GameStatus.PLAYING,
        )
        val labels = GameBoardAccessibilityLabels("Player") { actor, row, col, w, h ->
            "$actor $row,$col $w/$h"
        }
        val mapper = GameBoardRenderMapper()

        val firstClassic = mapper.map(
            GameUiState.Ready(
                levelState = playing,
                mode = GameMode.CLASSIC,
                customBoard = true,
                buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
                boardInstanceId = 10L,
                showIntroHint = true,
            ),
            labels,
        )
        val firstContrast = mapper.map(
            GameUiState.Ready(
                levelState = playing,
                mode = GameMode.CONTRAST,
                customBoard = true,
                buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
                boardInstanceId = 10L,
                showIntroHint = true,
            ),
            labels,
        )
        val secondInstance = mapper.map(
            GameUiState.Ready(
                levelState = playing,
                mode = GameMode.CLASSIC,
                customBoard = true,
                buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
                boardInstanceId = 11L,
                showIntroHint = false,
            ),
            labels,
        )

        assertEquals(firstClassic.boardIdentityKey, firstContrast.boardIdentityKey)
        assertEquals(firstClassic.boardIdentityKey, firstClassic.introHighlightKey)
        assertTrue(firstClassic.boardIdentityKey != secondInstance.boardIdentityKey)
        assertEquals(null, secondInstance.introHighlightKey)
        assertFalse(firstClassic.isLargeBoard)

        val largeRows = List(19) { row -> if (row == 0) "..................E" else "..................." }
        val largeBoard = GameBoard.fromRowList(largeRows)
        val largeState = playing.copy(
            board = largeBoard,
            config = GameLevelConfig(levelNumber = 1, width = 19, height = 19, seed = 42L),
        )
        assertTrue(
            mapper.map(
                GameUiState.Ready(
                    levelState = largeState,
                    customBoard = true,
                    buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
                ),
                labels,
            ).isLargeBoard
        )
        assertFalse(
            mapper.map(
                GameUiState.Ready(
                    levelState = largeState,
                    customBoard = false,
                    buildStamp = BuildStamp("1.0", 1, 1, "0".repeat(64)),
                ),
                labels,
            ).isLargeBoard
        )
    }
}
