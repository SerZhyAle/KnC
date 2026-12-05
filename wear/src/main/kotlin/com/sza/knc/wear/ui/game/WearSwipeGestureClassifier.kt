package com.sza.knc.wear.ui.game

import com.sza.knc.core.game.GameDirection
import kotlin.math.abs

/**
 * Dominant-axis swipe classifier with a 16 dp base threshold and horizontal tie-breaking (W02).
 */
object WearSwipeGestureClassifier {
    const val MIN_SWIPE_TRAVEL_DP = 16

    fun directionOf(travelX: Float, travelY: Float, thresholdPx: Float): GameDirection? {
        if (thresholdPx <= 0f) return null
        val absX = abs(travelX)
        val absY = abs(travelY)
        val horizontal = absX >= absY
        val distance = if (horizontal) absX else absY
        return when {
            distance < thresholdPx -> null
            horizontal && travelX > 0f -> GameDirection.RIGHT
            horizontal -> GameDirection.LEFT
            travelY > 0f -> GameDirection.DOWN
            else -> GameDirection.UP
        }
    }
}
