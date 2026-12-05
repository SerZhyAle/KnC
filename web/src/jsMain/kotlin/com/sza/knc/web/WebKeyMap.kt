package com.sza.knc.web

import com.sza.knc.core.game.GameDirection

enum class WebKeyCommand(val isOneShot: Boolean = false) {
    MOVE_UP,
    MOVE_DOWN,
    MOVE_LEFT,
    MOVE_RIGHT,
    SKIP_TURN,
    CONTINUE(isOneShot = true),
    RESTART_LEVEL(isOneShot = true),
    NEW_GAME(isOneShot = true),
    MODE_CLASSIC(isOneShot = true),
    MODE_KRYVAVITSA(isOneShot = true),
    MODE_CONTRAST(isOneShot = true),
    HELP(isOneShot = true),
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
 * Browser keyboard bindings using physical [KeyboardEvent.code] so WASD, R, and N work across
 * keyboard layouts without hijacking browser Ctrl/Alt/Meta shortcuts.
 */
object WebKeyMap {
    fun commandFor(
        key: String,
        code: String,
        ctrl: Boolean,
        alt: Boolean,
        meta: Boolean,
        shift: Boolean = false,
    ): WebKeyCommand? {
        if (ctrl || alt || meta) return null
        if (key == "?") return WebKeyCommand.HELP
        if (shift && code != "Slash") return null

        val byCode = when (code) {
            "ArrowUp", "KeyW", "Numpad8" -> WebKeyCommand.MOVE_UP
            "ArrowDown", "KeyS", "Numpad2" -> WebKeyCommand.MOVE_DOWN
            "ArrowLeft", "KeyA", "Numpad4" -> WebKeyCommand.MOVE_LEFT
            "ArrowRight", "KeyD", "Numpad6" -> WebKeyCommand.MOVE_RIGHT
            "Space", "Numpad5" -> WebKeyCommand.SKIP_TURN
            "Enter", "NumpadEnter" -> WebKeyCommand.CONTINUE
            "KeyR" -> WebKeyCommand.RESTART_LEVEL
            "KeyN" -> WebKeyCommand.NEW_GAME
            "Digit1" -> WebKeyCommand.MODE_CLASSIC
            "Digit2" -> WebKeyCommand.MODE_KRYVAVITSA
            "Digit3" -> WebKeyCommand.MODE_CONTRAST
            "F1" -> WebKeyCommand.HELP
            else -> null
        }
        if (byCode != null) return byCode
        if (code.isNotEmpty()) return null

        return when (key) {
            "ArrowUp", "w", "W" -> WebKeyCommand.MOVE_UP
            "ArrowDown", "s", "S" -> WebKeyCommand.MOVE_DOWN
            "ArrowLeft", "a", "A" -> WebKeyCommand.MOVE_LEFT
            "ArrowRight", "d", "D" -> WebKeyCommand.MOVE_RIGHT
            " ", "Spacebar" -> WebKeyCommand.SKIP_TURN
            "Enter" -> WebKeyCommand.CONTINUE
            "r", "R" -> WebKeyCommand.RESTART_LEVEL
            "n", "N" -> WebKeyCommand.NEW_GAME
            "1" -> WebKeyCommand.MODE_CLASSIC
            "2" -> WebKeyCommand.MODE_KRYVAVITSA
            "3" -> WebKeyCommand.MODE_CONTRAST
            "F1" -> WebKeyCommand.HELP
            else -> null
        }
    }
}
