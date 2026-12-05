package com.sza.knc.desktop.ui

import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GamePosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopBoardGeometryTest {
    // Row 3 has void corners, as the round board does.
    private val board = GameBoard.fromRows("....", "....", "....", " .. ")
    private val metrics = DesktopBoardMetrics(cell = 10f, originX = 0f, originY = 0f)
    private val player = GamePosition(1, 1)

    private fun click(x: Float, y: Float): GameDirection? =
        DesktopBoardGeometry.directionToward(x, y, metrics, board, player)

    @Test
    fun cellsAreSquareAndTheBoardIsCentred() {
        val fitted = assertNotNull(DesktopBoardGeometry.metrics(width = 500f, height = 300f, columns = 4, rows = 4, inset = 10f))

        assertEquals(70f, fitted.cell)
        assertEquals(110f, fitted.originX)
        assertEquals(10f, fitted.originY)
    }

    @Test
    fun areaSmallerThanTheInsetHasNoBoard() {
        assertNull(DesktopBoardGeometry.metrics(width = 10f, height = 10f, columns = 4, rows = 4, inset = 6f))
    }

    @Test
    fun clickMovesAlongTheDominantAxis() {
        assertEquals(GameDirection.RIGHT, click(38f, 18f))
        assertEquals(GameDirection.UP, click(16f, 2f))
        assertEquals(GameDirection.DOWN, click(12f, 25f))
        assertEquals(GameDirection.LEFT, click(3f, 14f))
    }

    @Test
    fun clickOnThePlayerOrOffThePlayableBoardAsksForNothing() {
        assertNull(click(15f, 15f))
        assertNull(click(2f, 35f))
        assertNull(click(-5f, 5f))
    }
}
