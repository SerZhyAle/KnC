package com.sza.knc.android.ui.game.helpers

import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameBoardGestureMathTest {

    @Test
    fun directionFromTap_handlesFourDirectionsCenterOutsideVoidAndTransformedLargeBoard() {
        val roundCells = List(9) { index ->
            val row = index / 3
            val col = index % 3
            val baseCell = if (row == 0 && col == 0) GameBoardBaseCell.VOID else GameBoardBaseCell.FLOOR
            GameBoardRenderCell(row, col, baseCell, actorCell = null)
        }
        val state = renderState(width = 3, height = 3, playerRow = 1, playerCol = 1, cells = roundCells)
        val scale = GameBoardScale(cellSize = 100f, offsetX = 50f, offsetY = 50f)

        // Player center is (200, 200).
        assertEquals(GameDirection.UP, GameBoardGestureMath.directionFromTap(200f, 100f, scale, state))
        assertEquals(GameDirection.DOWN, GameBoardGestureMath.directionFromTap(200f, 300f, scale, state))
        assertEquals(GameDirection.LEFT, GameBoardGestureMath.directionFromTap(100f, 200f, scale, state))
        assertEquals(GameDirection.RIGHT, GameBoardGestureMath.directionFromTap(300f, 200f, scale, state))

        // Near player center (< 0.18 * cellSize = 18px), outside board, and VOID cell return null.
        assertNull(GameBoardGestureMath.directionFromTap(210f, 210f, scale, state))
        assertNull(GameBoardGestureMath.directionFromTap(20f, 200f, scale, state))
        assertNull(GameBoardGestureMath.directionFromTap(75f, 75f, scale, state))

        // Zoomed/panned large custom board translates screen coordinates via scale.offsetX/Y and cellSize.
        val largeManager = GameScalingManager()
        largeManager.compute(viewWidth = 400, viewHeight = 400, boardWidth = 20, boardHeight = 20, largeBoard = true)
        largeManager.zoomBy(2f)
        largeManager.panBy(200f, 200f)
        val largeScale = largeManager.compute(400, 400, 20, 20, largeBoard = true)
        val largeCells = List(400) { idx -> GameBoardRenderCell(idx / 20, idx % 20, GameBoardBaseCell.FLOOR, null) }
        val largeState = renderState(width = 20, height = 20, playerRow = 5, playerCol = 5, cells = largeCells)
        val playerX = largeScale.offsetX + 5.5f * largeScale.cellSize
        val playerY = largeScale.offsetY + 5.5f * largeScale.cellSize
        assertEquals(
            GameDirection.RIGHT,
            GameBoardGestureMath.directionFromTap(playerX + largeScale.cellSize, playerY, largeScale, largeState),
        )
    }

    @Test
    fun directionFromVelocity_andTouchTracker_blockPinchCancelAndDuplicateTap() {
        assertNull(GameBoardGestureMath.directionFromVelocity(300f, -499f))
        assertEquals(GameDirection.UP, GameBoardGestureMath.directionFromVelocity(0f, -600f))
        assertEquals(GameDirection.DOWN, GameBoardGestureMath.directionFromVelocity(0f, 600f))
        assertEquals(GameDirection.LEFT, GameBoardGestureMath.directionFromVelocity(-600f, 100f))
        assertEquals(GameDirection.RIGHT, GameBoardGestureMath.directionFromVelocity(600f, -100f))

        val tracker = GameBoardTouchTracker(tapSlop = 8f)

        // Multi-pointer pinch blocks both fling and tap even after a pointer lifts.
        tracker.onDown(100f, 100f)
        tracker.onPointerDown()
        assertTrue(tracker.isMultiPointer())
        assertFalse(tracker.canDispatchFling(scaleInProgress = false, viewportTransformed = false))
        assertFalse(tracker.canDispatchTapOnUp(scaleInProgress = false))
        tracker.onUpComplete()

        // Cancelled gesture blocks tap.
        tracker.onDown(100f, 100f)
        tracker.onCancel()
        assertFalse(tracker.canDispatchTapOnUp(scaleInProgress = false))

        // Dispatched fling blocks trailing tap on ACTION_UP.
        tracker.onDown(100f, 100f)
        assertTrue(tracker.canDispatchFling(scaleInProgress = false, viewportTransformed = false))
        tracker.markDispatched()
        assertFalse(tracker.canDispatchTapOnUp(scaleInProgress = false))
        tracker.onUpComplete()

        // Viewport scroll/zoom blocks fling and tap.
        tracker.onDown(100f, 100f)
        tracker.onViewportGesture()
        assertFalse(tracker.canDispatchFling(scaleInProgress = false, viewportTransformed = false))
        assertFalse(tracker.canDispatchTapOnUp(scaleInProgress = false))
    }

    private fun renderState(
        width: Int,
        height: Int,
        playerRow: Int,
        playerCol: Int,
        cells: List<GameBoardRenderCell>,
    ): GameBoardRenderState = GameBoardRenderState(
        boardWidth = width,
        boardHeight = height,
        mode = GameMode.CLASSIC,
        levelNumber = 1,
        boardIdentityKey = 1,
        isLargeBoard = width > 18 || height > 18,
        cells = cells,
        playerRow = playerRow,
        playerColumn = playerCol,
        startHighlights = emptyList(),
        guideArrow = null,
        turnKey = 0,
        actorTransitions = emptyList(),
        introHighlightKey = 1,
        defeatConnection = null,
        contentDescription = "board",
    )
}
