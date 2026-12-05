package com.sza.knc.web

import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GamePosition
import kotlin.math.abs
import kotlin.math.floor

/** Square cells of [cell] CSS pixels laid out from ([originX], [originY]). */
data class WebBoardMetrics(val cell: Double, val originX: Double, val originY: Double) {
    fun cellLeft(column: Int): Double = originX + column * cell

    fun cellTop(row: Int): Double = originY + row * cell

    fun centreX(column: Double): Double = originX + (column + HALF) * cell

    fun centreY(row: Double): Double = originY + (row + HALF) * cell

    private companion object {
        const val HALF = 0.5
    }
}

/** Pure canvas layout and pointer arithmetic; decides no game rule. */
object WebBoardGeometry {
    private const val MIN_CLICK_VECTOR = 0.18
    const val DEFAULT_SWIPE_THRESHOLD_PX = 28.0

    fun metrics(
        width: Double,
        height: Double,
        columns: Int,
        rows: Int,
        inset: Double,
    ): WebBoardMetrics? {
        val availableWidth = width - inset * 2.0
        val availableHeight = height - inset * 2.0
        if (columns <= 0 || rows <= 0 || availableWidth <= 0.0 || availableHeight <= 0.0) return null
        val cell = minOf(availableWidth / columns, availableHeight / rows)
        return WebBoardMetrics(
            cell = cell,
            originX = (width - cell * columns) / 2.0,
            originY = (height - cell * rows) / 2.0,
        )
    }

    /**
     * Cardinal direction toward the clicked playable cell from the player's centre.
     * Clicks on VOID/outside cells or inside the player dead zone return null.
     */
    fun directionToward(
        x: Double,
        y: Double,
        metrics: WebBoardMetrics,
        board: GameBoard,
        player: GamePosition,
    ): GameDirection? {
        val column = floor((x - metrics.originX) / metrics.cell).toInt()
        val row = floor((y - metrics.originY) / metrics.cell).toInt()
        if (!board.contains(GamePosition(row, column))) return null
        val deltaX = x - metrics.centreX(player.col.toDouble())
        val deltaY = y - metrics.centreY(player.row.toDouble())
        val dead = metrics.cell * MIN_CLICK_VECTOR
        if (abs(deltaX) < dead && abs(deltaY) < dead) return null
        return if (abs(deltaY) >= abs(deltaX)) {
            if (deltaY < 0.0) GameDirection.UP else GameDirection.DOWN
        } else {
            if (deltaX < 0.0) GameDirection.LEFT else GameDirection.RIGHT
        }
    }

    /** Cardinal direction for a pointer/touch swipe exceeding [minDistancePx]. */
    fun directionForSwipe(
        dx: Double,
        dy: Double,
        minDistancePx: Double = DEFAULT_SWIPE_THRESHOLD_PX,
    ): GameDirection? {
        if (maxOf(abs(dx), abs(dy)) < minDistancePx) return null
        return if (abs(dy) >= abs(dx)) {
            if (dy < 0.0) GameDirection.UP else GameDirection.DOWN
        } else {
            if (dx < 0.0) GameDirection.LEFT else GameDirection.RIGHT
        }
    }
}
