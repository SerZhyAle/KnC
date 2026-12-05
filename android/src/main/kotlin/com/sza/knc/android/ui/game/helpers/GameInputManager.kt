package com.sza.knc.android.ui.game.helpers

import android.view.KeyEvent
import android.view.View
import com.sza.knc.android.ui.game.GameBoardView
import com.sza.knc.core.game.GameDirection

class GameInputManager(
    private val onDirection: (GameDirection) -> Unit,
    private val onPrimaryAction: () -> Unit,
    private val onRestartLevel: () -> Unit,
    private val onBack: () -> Unit,
    private val isBoardMovementFocused: () -> Boolean = { false },
    private val onToggleBoardMovementFocus: () -> Unit = {},
    private val onExitBoardMovementFocus: () -> Unit = {},
    private val isBoardFocused: () -> Boolean = { false },
    private val isAnyControlFocused: () -> Boolean = { false },
) {

    fun attachBoard(boardView: GameBoardView) {
        boardView.onSwipeDirection = onDirection
        boardView.onTapDirection = onDirection
        boardView.isFocusable = true
        boardView.isFocusableInTouchMode = true
    }

    fun bindDirectionControls(up: View, down: View, left: View, right: View) {
        up.setOnClickListener { onDirection(GameDirection.UP) }
        down.setOnClickListener { onDirection(GameDirection.DOWN) }
        left.setOnClickListener { onDirection(GameDirection.LEFT) }
        right.setOnClickListener { onDirection(GameDirection.RIGHT) }
    }

    fun bindPrimaryAction(view: View) {
        view.setOnClickListener { onPrimaryAction() }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean =
        handleKey(event.action, event.keyCode, event.repeatCount)

    fun handleKey(action: Int, keyCode: Int, repeatCount: Int): Boolean {
        if (action == KeyEvent.ACTION_UP) return isConsumedKey(keyCode)
        if (action != KeyEvent.ACTION_DOWN) return false
        if (repeatCount > 0) return isConsumedKey(keyCode)

        val dpadDirection = dpadDirectionOrNull(keyCode)
        if (dpadDirection != null) {
            return if (isBoardMovementFocused()) {
                onDirection(dpadDirection)
                true
            } else {
                false
            }
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_NUMPAD_8 -> {
                onDirection(GameDirection.UP)
                true
            }
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_NUMPAD_2 -> {
                onDirection(GameDirection.DOWN)
                true
            }
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_NUMPAD_4 -> {
                onDirection(GameDirection.LEFT)
                true
            }
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_NUMPAD_6 -> {
                onDirection(GameDirection.RIGHT)
                true
            }
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_A -> when {
                isBoardFocused() -> {
                    onToggleBoardMovementFocus()
                    true
                }
                isAnyControlFocused() -> false
                else -> {
                    onPrimaryAction()
                    true
                }
            }
            KeyEvent.KEYCODE_R,
            KeyEvent.KEYCODE_BUTTON_Y -> {
                onRestartLevel()
                true
            }
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (isBoardMovementFocused()) {
                    onExitBoardMovementFocus()
                } else {
                    onBack()
                }
                true
            }
            else -> false
        }
    }

    private fun isConsumedKey(keyCode: Int): Boolean {
        if (dpadDirectionOrNull(keyCode) != null) return isBoardMovementFocused()
        return when (keyCode) {
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_NUMPAD_8,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_NUMPAD_2,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_NUMPAD_4,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_NUMPAD_6,
            KeyEvent.KEYCODE_R,
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BUTTON_B -> true
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_A -> isBoardFocused() || !isAnyControlFocused()
            else -> false
        }
    }

    private fun dpadDirectionOrNull(keyCode: Int): GameDirection? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> GameDirection.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> GameDirection.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> GameDirection.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> GameDirection.RIGHT
        else -> null
    }
}
