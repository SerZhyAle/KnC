package com.sza.knc.android.ui.game.helpers

import com.sza.knc.android.ui.game.GameMoveActor
import com.sza.knc.android.ui.game.GameUiState
import com.sza.knc.core.game.GameCell
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameGuideArrow
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus

class GameBoardRenderMapper {

    fun map(ready: GameUiState.Ready, labels: GameBoardAccessibilityLabels): GameBoardRenderState {
        val levelState = ready.levelState
        val board = levelState.board
        val enemiesByPosition = levelState.enemies.associateBy { enemy -> enemy.position }
        val cells = ArrayList<GameBoardRenderCell>(board.width * board.height)

        for (rowIndex in 0 until board.height) {
            for (columnIndex in 0 until board.width) {
                val position = GamePosition(rowIndex, columnIndex)
                val baseCell = when (board.cellAt(position)) {
                    GameCell.FLOOR -> GameBoardBaseCell.FLOOR
                    GameCell.WALL -> GameBoardBaseCell.WALL
                    GameCell.EXIT -> GameBoardBaseCell.EXIT
                    GameCell.VOID -> GameBoardBaseCell.VOID
                }
                val actorCell = if (baseCell == GameBoardBaseCell.VOID) {
                    null
                } else {
                    when {
                        position == levelState.player.position -> GameBoardActorCell.PLAYER
                        enemiesByPosition[position]?.type == GameEnemyType.KRYVAVITSA -> GameBoardActorCell.KRYVAVITSA
                        enemiesByPosition[position]?.type == GameEnemyType.SHADOW -> GameBoardActorCell.SHADOW
                        else -> null
                    }
                }
                cells += GameBoardRenderCell(rowIndex, columnIndex, baseCell, actorCell, enemiesByPosition[position]?.id)
            }
        }

        val player = levelState.player.position
        val exitHighlights = board.exitPositions().map { position ->
            GameBoardHighlightCell(position.row, position.col)
        }
        val startHighlights = (exitHighlights + GameBoardHighlightCell(player.row, player.col)).distinct()
        val guideArrow = GameGuideArrow.targetFor(levelState)?.let { nearest ->
            GameBoardGuideArrow(player.row, player.col, nearest.row, nearest.col)
        }
        val actorTransitions = ready.turnMoves.map { move ->
            GameBoardActorTransition(
                actorCell = move.actor.toActorCell(),
                fromRow = move.from.row,
                fromColumn = move.from.col,
                toRow = move.to.row,
                toColumn = move.to.col,
                enemyId = enemiesByPosition[move.to]?.id,
            )
        }
        val boardIdentityKey = listOf(
            ready.boardInstanceId,
            ready.levelNumber,
            levelState.config.seed,
            levelState.config.gameType.ordinal,
            ready.customBoard,
            board.width,
            board.height,
            exitHighlights,
        ).hashCode()

        return GameBoardRenderState(
            boardWidth = board.width,
            boardHeight = board.height,
            mode = ready.mode,
            levelNumber = ready.levelNumber,
            boardIdentityKey = boardIdentityKey,
            isLargeBoard = ready.customBoard && (board.width > LARGE_BOARD_SIZE || board.height > LARGE_BOARD_SIZE),
            cells = cells,
            playerRow = player.row,
            playerColumn = player.col,
            startHighlights = startHighlights,
            guideArrow = guideArrow,
            turnKey = levelState.stats.turns,
            actorTransitions = actorTransitions,
            introHighlightKey = if (ready.showIntroHint && levelState.status == GameStatus.PLAYING) {
                boardIdentityKey
            } else {
                null
            },
            defeatConnection = ready.defeatConnection?.let { connection ->
                GameBoardDefeatConnection(
                    playerRow = connection.playerPosition.row,
                    playerColumn = connection.playerPosition.col,
                    enemyRow = connection.enemyPosition.row,
                    enemyColumn = connection.enemyPosition.col,
                )
            },
            contentDescription = labels.summary(
                labels.player,
                player.row + 1,
                player.col + 1,
                board.width,
                board.height,
            ),
        )
    }

    private fun GameMoveActor.toActorCell(): GameBoardActorCell = when (this) {
        GameMoveActor.PLAYER -> GameBoardActorCell.PLAYER
        GameMoveActor.KRYVAVITSA -> GameBoardActorCell.KRYVAVITSA
        GameMoveActor.SHADOW -> GameBoardActorCell.SHADOW
    }

    companion object {
        private const val LARGE_BOARD_SIZE = 18
    }
}

class GameBoardAccessibilityLabels(
    val player: String,
    val summary: (actorLabel: String, row: Int, column: Int, width: Int, height: Int) -> String,
)

data class GameBoardRenderState(
    val boardWidth: Int,
    val boardHeight: Int,
    val mode: GameMode,
    val levelNumber: Int,
    val boardIdentityKey: Int,
    val isLargeBoard: Boolean,
    val cells: List<GameBoardRenderCell>,
    val playerRow: Int,
    val playerColumn: Int,
    val startHighlights: List<GameBoardHighlightCell>,
    val guideArrow: GameBoardGuideArrow?,
    val turnKey: Int,
    val actorTransitions: List<GameBoardActorTransition>,
    val introHighlightKey: Int?,
    val defeatConnection: GameBoardDefeatConnection?,
    val contentDescription: String,
) {
    fun isPlayableCell(row: Int, column: Int): Boolean {
        if (row !in 0 until boardHeight || column !in 0 until boardWidth) return false
        return cells[row * boardWidth + column].baseCell != GameBoardBaseCell.VOID
    }
}

data class GameBoardActorTransition(
    val actorCell: GameBoardActorCell,
    val fromRow: Int,
    val fromColumn: Int,
    val toRow: Int,
    val toColumn: Int,
    val enemyId: String? = null,
)

data class GameBoardHighlightCell(
    val row: Int,
    val column: Int,
)

data class GameBoardGuideArrow(
    val fromRow: Int,
    val fromColumn: Int,
    val toRow: Int,
    val toColumn: Int,
)

data class GameBoardDefeatConnection(
    val playerRow: Int,
    val playerColumn: Int,
    val enemyRow: Int,
    val enemyColumn: Int,
)

data class GameBoardRenderCell(
    val row: Int,
    val column: Int,
    val baseCell: GameBoardBaseCell,
    val actorCell: GameBoardActorCell?,
    val enemyId: String? = null,
)

enum class GameBoardBaseCell {
    FLOOR,
    WALL,
    EXIT,
    VOID,
}

enum class GameBoardActorCell {
    PLAYER,
    KRYVAVITSA,
    SHADOW,
}
