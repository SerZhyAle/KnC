package com.sza.knc.web

import com.sza.knc.core.game.GameMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebKeyMapAndStringsTest {
    @Test
    fun keyMapHandlesGameControlsWithoutHijackingBrowserModifiers() {
        assertEquals(WebKeyCommand.MOVE_UP, WebKeyMap.commandFor("w", "KeyW", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.MOVE_LEFT, WebKeyMap.commandFor("ArrowLeft", "ArrowLeft", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.SKIP_TURN, WebKeyMap.commandFor(" ", "Space", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.CONTINUE, WebKeyMap.commandFor("Enter", "Enter", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.RESTART_LEVEL, WebKeyMap.commandFor("r", "KeyR", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.NEW_GAME, WebKeyMap.commandFor("n", "KeyN", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.MODE_CONTRAST, WebKeyMap.commandFor("3", "Digit3", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.HELP, WebKeyMap.commandFor("F1", "F1", ctrl = false, alt = false, meta = false))
        assertEquals(WebKeyCommand.HELP, WebKeyMap.commandFor("?", "Slash", ctrl = false, alt = false, meta = false, shift = true))

        assertNull(WebKeyMap.commandFor("r", "KeyR", ctrl = true, alt = false, meta = false))
        assertNull(WebKeyMap.commandFor("n", "KeyN", ctrl = true, alt = false, meta = false))
        assertNull(WebKeyMap.commandFor("1", "Digit1", ctrl = false, alt = true, meta = false))
    }

    @Test
    fun stringsHaveEqualKeysHouseStyleAndRtlResolution() {
        assertEquals(WebStrings.EN.keys, WebStrings.RU.keys)
        assertEquals(WebStrings.EN.keys, WebStrings.UK.keys)

        for ((locale, table) in WebStrings.TABLES) {
            for ((key, value) in table) {
                assertFalse(value.contains("..."), "Ellipsis violation in $locale/$key")
                assertFalse(value.contains('\u2014') || value.contains('\u2013'), "Long dash violation in $locale/$key")
            }
        }

        assertEquals("ru", WebStrings.supportedLocale("ru-RU"))
        assertEquals("uk", WebStrings.supportedLocale("uk_UA"))
        assertEquals("uk", WebStrings.supportedLocale("ua"))
        assertEquals("en", WebStrings.supportedLocale("xx-UNKNOWN"))
        assertEquals("ru", WebStrings.queryLocale("?lang=ru"))
        assertEquals("uk", WebStrings.queryLocale("?foo=1&lang=ua"))
        assertEquals("uk", WebStrings.queryLocale("?l=ua"))
        assertEquals("ru", WebStrings.queryLocale("?l=uk&lang=ru"))
        assertNull(WebStrings.queryLocale("?lang=unknown"))
        assertTrue(WebStrings("ar").isRightToLeft)
        assertTrue(WebStrings("ur").isRightToLeft)
        assertFalse(WebStrings("en").isRightToLeft)
    }

    @Test
    fun paletteResolvesAllThreeVisualModes() {
        val classic = WebPalette.board(GameMode.CLASSIC)
        val kryvavitsa = WebPalette.board(GameMode.KRYVAVITSA)
        val contrast = WebPalette.board(GameMode.CONTRAST)

        assertFalse(classic.filledActors)
        assertTrue(kryvavitsa.stomp)
        assertTrue(contrast.filledActors)
        assertTrue(contrast.steppedMove)
    }
}
