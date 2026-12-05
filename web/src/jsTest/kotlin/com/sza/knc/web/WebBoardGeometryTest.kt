package com.sza.knc.web

import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GamePosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WebBoardGeometryTest {
    @Test
    fun metricsAndDirectionTowardRespectPlayableCellsAndDeadZone() {
        val board = GameBoard.createRoundTemplate(GameBoard.ROUND_STANDARD_WIDTH, GameBoard.ROUND_STANDARD_HEIGHT)
        val metrics = WebBoardGeometry.metrics(
            width = 500.0,
            height = 460.0,
            columns = board.width,
            rows = board.height,
            inset = 6.0,
        )
        assertNotNull(metrics)

        val player = GamePosition(5, 5)
        assertNull(
            WebBoardGeometry.directionToward(
                x = metrics.centreX(5.0),
                y = metrics.centreY(5.0),
                metrics = metrics,
                board = board,
                player = player,
            ),
        )
        assertNull(
            WebBoardGeometry.directionToward(
                x = metrics.centreX(0.0),
                y = metrics.centreY(0.0),
                metrics = metrics,
                board = board,
                player = player,
            ),
        )
        assertEquals(
            GameDirection.RIGHT,
            WebBoardGeometry.directionToward(
                x = metrics.centreX(8.0),
                y = metrics.centreY(5.0),
                metrics = metrics,
                board = board,
                player = player,
            ),
        )
        assertEquals(
            GameDirection.UP,
            WebBoardGeometry.directionToward(
                x = metrics.centreX(5.0),
                y = metrics.centreY(2.0),
                metrics = metrics,
                board = board,
                player = player,
            ),
        )
    }

    @Test
    fun directionForSwipeEnforcesThresholdAndDominantAxis() {
        assertNull(WebBoardGeometry.directionForSwipe(10.0, -12.0))
        assertEquals(GameDirection.LEFT, WebBoardGeometry.directionForSwipe(-42.0, 15.0))
        assertEquals(GameDirection.DOWN, WebBoardGeometry.directionForSwipe(8.0, 35.0))
    }
}
