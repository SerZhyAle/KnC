package com.sza.knc.android.ui.game.helpers

import com.sza.knc.core.game.GameDirection
import kotlin.math.abs
import kotlin.math.floor

internal object GameBoardGestureMath {
    const val FLING_THRESHOLD = 500f
    const val MIN_TAP_VECTOR_FACTOR = 0.18f
    const val CELL_CENTER = 0.5f

    fun directionFromTap(
        x: Float,
        y: Float,
        scale: GameBoardScale,
        renderState: GameBoardRenderState,
    ): GameDirection? {
        if (scale == GameBoardScale.EMPTY) return null

        val boardLeft = scale.offsetX
        val boardTop = scale.offsetY
        val boardRight = boardLeft + renderState.boardWidth * scale.cellSize
        val boardBottom = boardTop + renderState.boardHeight * scale.cellSize
        if (x < boardLeft || x > boardRight || y < boardTop || y > boardBottom) return null

        val tappedCol = floor((x - boardLeft) / scale.cellSize).toInt()
        val tappedRow = floor((y - boardTop) / scale.cellSize).toInt()
        if (!renderState.isPlayableCell(tappedRow, tappedCol)) return null

        val playerCenterX = boardLeft + (renderState.playerColumn + CELL_CENTER) * scale.cellSize
        val playerCenterY = boardTop + (renderState.playerRow + CELL_CENTER) * scale.cellSize
        val deltaX = x - playerCenterX
        val deltaY = y - playerCenterY
        if (abs(deltaX) < scale.cellSize * MIN_TAP_VECTOR_FACTOR &&
            abs(deltaY) < scale.cellSize * MIN_TAP_VECTOR_FACTOR
        ) {
            return null
        }

        return if (abs(deltaY) >= abs(deltaX)) {
            if (deltaY < 0f) GameDirection.UP else GameDirection.DOWN
        } else {
            if (deltaX < 0f) GameDirection.LEFT else GameDirection.RIGHT
        }
    }

    fun directionFromVelocity(velocityX: Float, velocityY: Float): GameDirection? {
        if (abs(velocityX) < FLING_THRESHOLD && abs(velocityY) < FLING_THRESHOLD) return null
        return if (abs(velocityX) > abs(velocityY)) {
            if (velocityX > 0f) GameDirection.RIGHT else GameDirection.LEFT
        } else {
            if (velocityY > 0f) GameDirection.DOWN else GameDirection.UP
        }
    }
}

internal class GameBoardTouchTracker(
    private val tapSlop: Float,
) {
    private var tapCandidate = false
    private var multiPointerGesture = false
    private var gestureDispatched = false
    private var downX = 0f
    private var downY = 0f

    fun onDown(x: Float, y: Float) {
        downX = x
        downY = y
        tapCandidate = true
        multiPointerGesture = false
        gestureDispatched = false
    }

    fun onPointerDown() {
        tapCandidate = false
        multiPointerGesture = true
    }

    fun onMove(x: Float, y: Float, pointerCount: Int) {
        if (pointerCount > 1) {
            multiPointerGesture = true
            tapCandidate = false
        }
        if (abs(x - downX) > tapSlop || abs(y - downY) > tapSlop) {
            tapCandidate = false
        }
    }

    fun onCancel() {
        tapCandidate = false
        multiPointerGesture = false
        gestureDispatched = false
    }

    fun onViewportGesture() {
        tapCandidate = false
        gestureDispatched = true
    }

    fun isMultiPointer(): Boolean = multiPointerGesture

    fun canDispatchFling(scaleInProgress: Boolean, viewportTransformed: Boolean): Boolean =
        !multiPointerGesture && !scaleInProgress && !viewportTransformed && !gestureDispatched

    fun markDispatched() {
        gestureDispatched = true
        tapCandidate = false
    }

    fun canDispatchTapOnUp(scaleInProgress: Boolean): Boolean =
        tapCandidate && !multiPointerGesture && !scaleInProgress && !gestureDispatched

    fun onUpComplete() {
        tapCandidate = false
        multiPointerGesture = false
        gestureDispatched = false
    }
}
