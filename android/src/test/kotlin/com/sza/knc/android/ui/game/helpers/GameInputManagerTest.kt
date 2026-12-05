package com.sza.knc.android.ui.game.helpers

import android.view.KeyEvent
import com.sza.knc.core.game.GameDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameInputManagerTest {

    @Test
    fun dpadNavigation_respectsBoardMovementFocusModeAndIgnoresHeldRepeats() {
        val directions = mutableListOf<GameDirection>()
        var boardMovementFocused = false
        var boardFocused = true
        var toggleCount = 0
        var exitCount = 0
        var backCount = 0
        var restartCount = 0
        var primaryCount = 0

        val manager = GameInputManager(
            onDirection = { directions += it },
            onPrimaryAction = { primaryCount += 1 },
            onRestartLevel = { restartCount += 1 },
            onBack = { backCount += 1 },
            isBoardMovementFocused = { boardMovementFocused },
            onToggleBoardMovementFocus = {
                boardMovementFocused = !boardMovementFocused
                toggleCount += 1
            },
            onExitBoardMovementFocus = {
                boardMovementFocused = false
                exitCount += 1
            },
            isBoardFocused = { boardFocused },
            isAnyControlFocused = { false },
        )

        // D-pad left does not move player while TV focus traversal is active.
        assertFalse(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, repeatCount = 0))
        assertTrue(directions.isEmpty())

        // Enter on focused board toggles movement mode.
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, repeatCount = 0))
        assertEquals(1, toggleCount)
        assertTrue(boardMovementFocused)

        // D-pad now moves the player once; held repeatCount > 0 is consumed without re-dispatching.
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, repeatCount = 1))
        assertTrue(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP, repeatCount = 0))
        assertEquals(listOf(GameDirection.UP), directions)

        // Escape exits movement focus without leaving screen; repeats and key-up are consumed.
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, repeatCount = 0))
        assertFalse(boardMovementFocused)
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, repeatCount = 1))
        assertTrue(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, repeatCount = 0))
        assertEquals(1, exitCount)
        assertEquals(0, backCount)

        // Outside board movement focus, D-pad repeats stay unconsumed for normal UI focus traversal.
        assertFalse(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, repeatCount = 1))

        // WASD, numpad, R, and Escape outside movement focus work as expected without repeat duplication.
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W, repeatCount = 1))
        assertTrue(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_W, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_NUMPAD_6, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_R, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_R, repeatCount = 1))
        assertTrue(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_R, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, repeatCount = 0))

        assertEquals(listOf(GameDirection.UP, GameDirection.UP, GameDirection.RIGHT), directions)
        assertEquals(1, restartCount)
        assertEquals(1, backCount)

        boardFocused = false
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, repeatCount = 0))
        assertTrue(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, repeatCount = 0))
        assertEquals(1, primaryCount)
    }

    @Test
    fun actionControlsAndGamepadButtons_respectFocusedControlVsBoardOwnership() {
        var boardMovementFocused = false
        var boardFocused = false
        var anyControlFocused = true
        var primaryCount = 0
        var restartCount = 0
        var backCount = 0

        val manager = GameInputManager(
            onDirection = {},
            onPrimaryAction = { primaryCount += 1 },
            onRestartLevel = { restartCount += 1 },
            onBack = { backCount += 1 },
            isBoardMovementFocused = { boardMovementFocused },
            onToggleBoardMovementFocus = { boardMovementFocused = !boardMovementFocused },
            onExitBoardMovementFocus = { boardMovementFocused = false },
            isBoardFocused = { boardFocused },
            isAnyControlFocused = { anyControlFocused },
        )

        // Focused UI controls receive Enter and Space on both down and up instead of triggering primary action.
        assertFalse(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, repeatCount = 0))
        assertFalse(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, repeatCount = 0))
        assertFalse(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, repeatCount = 0))
        assertFalse(manager.handleKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, repeatCount = 0))
        assertEquals(0, primaryCount)

        // Gamepad A toggles board focus when board is focused; Y restarts; B exits board focus then screen.
        anyControlFocused = false
        boardFocused = true
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, repeatCount = 0))
        assertTrue(boardMovementFocused)
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_Y, repeatCount = 0))
        assertEquals(1, restartCount)
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B, repeatCount = 0))
        assertFalse(boardMovementFocused)
        assertEquals(0, backCount)
        assertTrue(manager.handleKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B, repeatCount = 0))
        assertEquals(1, backCount)
    }
}
