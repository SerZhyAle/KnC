package com.sza.knc.wear

import com.sza.knc.core.game.GameDirection
import com.sza.knc.wear.ui.game.WearSwipeGestureClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearSwipeGestureClassifierTest {

    @Test
    fun returnsNullBelowThreshold() {
        assertNull(WearSwipeGestureClassifier.directionOf(15.9f, 5f, 16f))
        assertNull(WearSwipeGestureClassifier.directionOf(0f, -15.9f, 16f))
        assertNull(WearSwipeGestureClassifier.directionOf(30f, 0f, 0f))
    }

    @Test
    fun resolvesAllFourDirections() {
        assertEquals(GameDirection.RIGHT, WearSwipeGestureClassifier.directionOf(24f, 4f, 16f))
        assertEquals(GameDirection.LEFT, WearSwipeGestureClassifier.directionOf(-24f, -4f, 16f))
        assertEquals(GameDirection.DOWN, WearSwipeGestureClassifier.directionOf(4f, 24f, 16f))
        assertEquals(GameDirection.UP, WearSwipeGestureClassifier.directionOf(-4f, -24f, 16f))
    }

    @Test
    fun diagonalTieFavorsHorizontalAxis() {
        assertEquals(GameDirection.RIGHT, WearSwipeGestureClassifier.directionOf(20f, 20f, 16f))
        assertEquals(GameDirection.LEFT, WearSwipeGestureClassifier.directionOf(-20f, 20f, 16f))
    }
}
