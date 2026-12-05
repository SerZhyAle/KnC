package com.sza.knc.desktop.ui

import androidx.compose.ui.input.key.Key
import com.sza.knc.core.game.GameDirection

enum class DesktopKeyCommand {
    MOVE_UP,
    MOVE_DOWN,
    MOVE_LEFT,
    MOVE_RIGHT,
    SKIP_TURN,
    CONTINUE,
    RESTART_LEVEL,
    NEW_GAME,
    MODE_CLASSIC,
    MODE_KRYVAVITSA,
    MODE_CONTRAST,
    SETTINGS,
    HELP,
    ;

    val direction: GameDirection?
        get() = when (this) {
            MOVE_UP -> GameDirection.UP
            MOVE_DOWN -> GameDirection.DOWN
            MOVE_LEFT -> GameDirection.LEFT
            MOVE_RIGHT -> GameDirection.RIGHT
            else -> null
        }
}

/**
 * Every game key, handled by the window before the board and consumed there. The menu shows the
 * same keys as accelerators; because the window consumes them, Swing never runs a command twice.
 * Alt and the Windows key stay with the menu bar and the system.
 */
object DesktopKeyMap {
    fun commandFor(key: Key, ctrl: Boolean, alt: Boolean, meta: Boolean): DesktopKeyCommand? = when {
        alt || meta -> null
        ctrl -> ctrlCommand(key)
        else -> plainCommand(key)
    }

    private fun ctrlCommand(key: Key): DesktopKeyCommand? = when (key) {
        Key.N -> DesktopKeyCommand.NEW_GAME
        Key.R -> DesktopKeyCommand.RESTART_LEVEL
        Key.Comma -> DesktopKeyCommand.SETTINGS
        Key.One -> DesktopKeyCommand.MODE_CLASSIC
        Key.Two -> DesktopKeyCommand.MODE_KRYVAVITSA
        Key.Three -> DesktopKeyCommand.MODE_CONTRAST
        else -> null
    }

    private fun plainCommand(key: Key): DesktopKeyCommand? = when (key) {
        Key.DirectionUp, Key.W, Key.NumPad8 -> DesktopKeyCommand.MOVE_UP
        Key.DirectionDown, Key.S, Key.NumPad2 -> DesktopKeyCommand.MOVE_DOWN
        Key.DirectionLeft, Key.A, Key.NumPad4 -> DesktopKeyCommand.MOVE_LEFT
        Key.DirectionRight, Key.D, Key.NumPad6 -> DesktopKeyCommand.MOVE_RIGHT
        Key.Spacebar, Key.NumPad5 -> DesktopKeyCommand.SKIP_TURN
        Key.Enter, Key.NumPadEnter -> DesktopKeyCommand.CONTINUE
        Key.R -> DesktopKeyCommand.RESTART_LEVEL
        Key.F1 -> DesktopKeyCommand.HELP
        else -> null
    }
}
