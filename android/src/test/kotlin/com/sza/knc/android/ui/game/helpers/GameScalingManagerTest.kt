package com.sza.knc.android.ui.game.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameScalingManagerTest {

    @Test
    fun normalBoard_remainsFitToSpaceAndIgnoresZoomOrPan() {
        val manager = GameScalingManager()
        val scale = manager.compute(viewWidth = 400, viewHeight = 400, boardWidth = 8, boardHeight = 8, largeBoard = false)

        assertEquals(50f, scale.cellSize, 0.01f)
        assertEquals(0f, scale.offsetX, 0.01f)
        assertEquals(0f, scale.offsetY, 0.01f)
        assertFalse(manager.zoomBy(2f))
        assertFalse(manager.panBy(20f, 20f))
        assertFalse(manager.isViewportTransformed())
    }

    @Test
    fun frame_staysFreeAroundTheCellsAtFitAndAtPanLimit() {
        val manager = GameScalingManager()
        manager.framePx = 10f
        val fitted = manager.compute(viewWidth = 400, viewHeight = 500, boardWidth = 20, boardHeight = 20, largeBoard = true)

        assertEquals(19f, fitted.cellSize, 0.01f)
        assertEquals(10f, fitted.offsetX, 0.01f)
        assertEquals(60f, fitted.offsetY, 0.01f)

        assertTrue(manager.zoomBy(2f))
        assertTrue(manager.panBy(10_000f, -10_000f))
        val zoomed = manager.compute(viewWidth = 400, viewHeight = 500, boardWidth = 20, boardHeight = 20, largeBoard = true)
        assertEquals(10f, zoomed.offsetX, 0.01f)
        assertEquals(500f - 10f, zoomed.offsetY + zoomed.cellSize * 20, 0.01f)
    }

    @Test
    fun largeBoard_clampsZoomTo1x4xAndBoundsPan() {
        val manager = GameScalingManager()
        val initial = manager.compute(viewWidth = 400, viewHeight = 400, boardWidth = 20, boardHeight = 20, largeBoard = true)
        assertEquals(20f, initial.cellSize, 0.01f)

        assertTrue(manager.zoomBy(10f))
        assertEquals(GameScalingManager.MAX_ZOOM, manager.currentZoom(), 0.01f)

        assertTrue(manager.panBy(10_000f, -10_000f))
        val zoomed = manager.compute(viewWidth = 400, viewHeight = 400, boardWidth = 20, boardHeight = 20, largeBoard = true)
        assertEquals(80f, zoomed.cellSize, 0.01f)
        // Board is 1600x1600 inside 400x400, so offsetX is clamped at 0 and offsetY at -1200.
        assertEquals(0f, zoomed.offsetX, 0.01f)
        assertEquals(-1200f, zoomed.offsetY, 0.01f)
        assertTrue(manager.isViewportTransformed())

        manager.reset()
        assertFalse(manager.isViewportTransformed())
        assertEquals(GameScalingManager.MIN_ZOOM, manager.currentZoom(), 0.01f)
    }

    @Test
    fun largeBoard_panAt1xReturnsFalseZoomBackTo1xClearsPanAndClampsEdgeSlack() {
        val manager = GameScalingManager()
        manager.compute(viewWidth = 400, viewHeight = 400, boardWidth = 20, boardHeight = 20, largeBoard = true)

        // At 1x zoom the board already fits the viewport; pan must not mark the viewport transformed.
        assertFalse(manager.panBy(50f, 50f))
        assertFalse(manager.isViewportTransformed())

        assertTrue(manager.zoomBy(2f))
        assertTrue(manager.panBy(10_000f, 0f))
        // Immediately reversing pan moves from the clamped boundary rather than eating dead slack.
        assertTrue(manager.panBy(-50f, 0f))
        val afterReversal = manager.compute(400, 400, 20, 20, largeBoard = true)
        assertEquals(-50f, afterReversal.offsetX, 0.01f)

        // Zooming back to 1x immediately zeros pan without requiring another draw pass.
        assertTrue(manager.zoomBy(0.5f))
        assertEquals(GameScalingManager.MIN_ZOOM, manager.currentZoom(), 0.01f)
        assertFalse(manager.isViewportTransformed())
    }
}
