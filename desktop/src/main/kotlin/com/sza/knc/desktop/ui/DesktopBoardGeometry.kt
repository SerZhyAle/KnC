package com.sza.knc.desktop.ui

import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GamePosition
import kotlin.math.abs
import kotlin.math.floor

/** Square cells of [cell] pixels laid out from ([originX], [originY]). */
data class DesktopBoardMetrics(val cell: Float, val originX: Float, val originY: Float) {
    fun cellLeft(column: Int): Float = originX + column * cell

    fun cellTop(row: Int): Float = originY + row * cell

    fun centreX(column: Float): Float = originX + (column + HALF) * cell

    fun centreY(row: Float): Float = originY + (row + HALF) * cell

    private companion object {
        const val HALF = 0.5f
    }
}

/** Pure layout and pointer arithmetic of the board; it decides no game rule. */
object DesktopBoardGeometry {
    private const val MIN_CLICK_VECTOR = 0.18f

    fun metrics(width: Float, height: Float, columns: Int, rows: Int, inset: Float): DesktopBoardMetrics? {
        val availableWidth = width - inset * 2f
        val availableHeight = height - inset * 2f
        if (columns <= 0 || rows <= 0 || availableWidth <= 0f || availableHeight <= 0f) return null
        val cell = minOf(availableWidth / columns, availableHeight / rows)
        return DesktopBoardMetrics(
            cell = cell,
            originX = (width - cell * columns) / 2f,
            originY = (height - cell * rows) / 2f,
        )
    }

    /**
     * The direction a click asks for: toward the clicked cell along the dominant axis from the
     * player's centre. Clicks outside the playable board or on the player itself ask for nothing.
     */
    fun directionToward(
        x: Float,
        y: Float,
        metrics: DesktopBoardMetrics,
        board: GameBoard,
        player: GamePosition,
    ): GameDirection? {
        val column = floor((x - metrics.originX) / metrics.cell).toInt()
        val row = floor((y - metrics.originY) / metrics.cell).toInt()
        if (!board.contains(GamePosition(row, column))) return null
        val deltaX = x - metrics.centreX(player.col.toFloat())
        val deltaY = y - metrics.centreY(player.row.toFloat())
        val dead = metrics.cell * MIN_CLICK_VECTOR
        if (abs(deltaX) < dead && abs(deltaY) < dead) return null
        return if (abs(deltaY) >= abs(deltaX)) {
            if (deltaY < 0f) GameDirection.UP else GameDirection.DOWN
        } else {
            if (deltaX < 0f) GameDirection.LEFT else GameDirection.RIGHT
        }
    }
}
