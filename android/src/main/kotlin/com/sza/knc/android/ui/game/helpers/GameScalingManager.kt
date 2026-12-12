package com.sza.knc.android.ui.game.helpers

import kotlin.math.max
import kotlin.math.min

class GameScalingManager {

    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var panningEnabled = false
    private var lastScale = GameBoardScale.EMPTY
    private var lastViewWidth = 0
    private var lastViewHeight = 0
    private var lastBoardWidth = 0
    private var lastBoardHeight = 0

    /** Space kept free on each side of the cells, so the board frame never covers the outer ones. */
    var framePx = 0f

    fun reset() {
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    fun compute(
        viewWidth: Int,
        viewHeight: Int,
        boardWidth: Int,
        boardHeight: Int,
        largeBoard: Boolean,
    ): GameBoardScale {
        if (viewWidth <= 0 || viewHeight <= 0 || boardWidth <= 0 || boardHeight <= 0) {
            return GameBoardScale.EMPTY
        }

        lastViewWidth = viewWidth
        lastViewHeight = viewHeight
        lastBoardWidth = boardWidth
        lastBoardHeight = boardHeight
        panningEnabled = largeBoard
        if (!largeBoard) reset()

        val cellsAreaWidth = cellsArea(viewWidth)
        val cellsAreaHeight = cellsArea(viewHeight)
        val fitCellSize = min(cellsAreaWidth / boardWidth, cellsAreaHeight / boardHeight)
        val cellSize = fitCellSize * if (largeBoard) zoom else 1f
        val boardPixelWidth = cellSize * boardWidth
        val boardPixelHeight = cellSize * boardHeight
        clampPan(cellsAreaWidth, cellsAreaHeight, boardPixelWidth, boardPixelHeight)

        val offsetX = (viewWidth - boardPixelWidth) / 2f + panX
        val offsetY = (viewHeight - boardPixelHeight) / 2f + panY
        val previous = lastScale
        val unchanged = previous.cellSize == cellSize && previous.offsetX == offsetX && previous.offsetY == offsetY
        if (!unchanged) lastScale = GameBoardScale(cellSize, offsetX, offsetY)
        return lastScale
    }

    fun zoomBy(scaleFactor: Float): Boolean {
        if (!panningEnabled) return false
        val nextZoom = (zoom * scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (nextZoom == zoom) return false
        zoom = nextZoom
        clampCurrentPan()
        return true
    }

    fun panBy(deltaX: Float, deltaY: Float): Boolean {
        if (!panningEnabled) return false
        val previousPanX = panX
        val previousPanY = panY
        panX += deltaX
        panY += deltaY
        clampCurrentPan()
        return panX != previousPanX || panY != previousPanY
    }

    fun isViewportTransformed(): Boolean = panningEnabled && (zoom > MIN_ZOOM || panX != 0f || panY != 0f)

    fun currentZoom(): Float = if (panningEnabled) zoom else MIN_ZOOM

    private fun clampCurrentPan() {
        if (lastViewWidth <= 0 || lastViewHeight <= 0 || lastBoardWidth <= 0 || lastBoardHeight <= 0) {
            return
        }
        val cellsAreaWidth = cellsArea(lastViewWidth)
        val cellsAreaHeight = cellsArea(lastViewHeight)
        val fitCellSize = min(cellsAreaWidth / lastBoardWidth, cellsAreaHeight / lastBoardHeight)
        val cellSize = fitCellSize * if (panningEnabled) zoom else MIN_ZOOM
        clampPan(cellsAreaWidth, cellsAreaHeight, cellSize * lastBoardWidth, cellSize * lastBoardHeight)
    }

    private fun cellsArea(viewSide: Int): Float = max(0f, viewSide - framePx * 2)

    private fun clampPan(areaWidth: Float, areaHeight: Float, boardPixelWidth: Float, boardPixelHeight: Float) {
        val maxPanX = max(0f, (boardPixelWidth - areaWidth) / 2f)
        val maxPanY = max(0f, (boardPixelHeight - areaHeight) / 2f)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
    }
}

data class GameBoardScale(
    val cellSize: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    companion object {
        val EMPTY = GameBoardScale(0f, 0f, 0f)
    }
}
