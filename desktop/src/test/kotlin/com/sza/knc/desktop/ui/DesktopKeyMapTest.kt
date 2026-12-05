package com.sza.knc.desktop.ui

import androidx.compose.ui.input.key.Key
import com.sza.knc.core.game.GameDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopKeyMapTest {
    private fun plain(key: Key) = DesktopKeyMap.commandFor(key, ctrl = false, alt = false, meta = false)

    private fun ctrl(key: Key) = DesktopKeyMap.commandFor(key, ctrl = true, alt = false, meta = false)

    @Test
    fun arrowsLettersAndNumpadMove() {
        listOf(Key.DirectionUp, Key.W, Key.NumPad8).forEach { assertEquals(GameDirection.UP, plain(it)?.direction) }
        listOf(Key.DirectionDown, Key.S, Key.NumPad2).forEach { assertEquals(GameDirection.DOWN, plain(it)?.direction) }
        listOf(Key.DirectionLeft, Key.A, Key.NumPad4).forEach { assertEquals(GameDirection.LEFT, plain(it)?.direction) }
        listOf(Key.DirectionRight, Key.D, Key.NumPad6).forEach { assertEquals(GameDirection.RIGHT, plain(it)?.direction) }
    }

    @Test
    fun commandKeys() {
        assertEquals(DesktopKeyCommand.SKIP_TURN, plain(Key.Spacebar))
        assertEquals(DesktopKeyCommand.SKIP_TURN, plain(Key.NumPad5))
        assertEquals(DesktopKeyCommand.CONTINUE, plain(Key.Enter))
        assertEquals(DesktopKeyCommand.CONTINUE, plain(Key.NumPadEnter))
        assertEquals(DesktopKeyCommand.RESTART_LEVEL, plain(Key.R))
        assertEquals(DesktopKeyCommand.SETTINGS, ctrl(Key.Comma))
        assertEquals(DesktopKeyCommand.HELP, plain(Key.F1))
        assertEquals(DesktopKeyCommand.NEW_GAME, ctrl(Key.N))
        assertEquals(DesktopKeyCommand.RESTART_LEVEL, ctrl(Key.R))
        assertEquals(DesktopKeyCommand.MODE_CLASSIC, ctrl(Key.One))
        assertEquals(DesktopKeyCommand.MODE_KRYVAVITSA, ctrl(Key.Two))
        assertEquals(DesktopKeyCommand.MODE_CONTRAST, ctrl(Key.Three))
    }

    @Test
    fun altWindowsKeyAndUnmappedKeysStayWithTheSystem() {
        assertNull(DesktopKeyMap.commandFor(Key.G, ctrl = false, alt = true, meta = false))
        assertNull(DesktopKeyMap.commandFor(Key.W, ctrl = false, alt = false, meta = true))
        assertNull(plain(Key.N))
        assertNull(ctrl(Key.W))
    }
}
