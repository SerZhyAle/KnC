package com.sza.knc.desktop.ui

import com.sza.knc.content.ContentCatalog
import com.sza.knc.desktop.game.DesktopLanguageCatalog
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopStringsTest {
    @Test
    fun desktopTablesShareOneKeySet() {
        assertEquals(DesktopStrings.EN.keys, DesktopStrings.RU.keys)
        assertEquals(DesktopStrings.EN.keys, DesktopStrings.UK.keys)
    }

    @Test
    fun localeWithoutADesktopTableFallsBackToEnglish() {
        assertEquals(DesktopStrings.EN.getValue("menu_game"), DesktopStrings("de")["menu_game"])
    }

    @Test
    fun systemLocaleMapsToASupportedLocale() {
        assertEquals("uk", DesktopStrings.supportedLocale(Locale.forLanguageTag("uk-UA")))
        assertEquals("en", DesktopStrings.supportedLocale(Locale.forLanguageTag("xx")))
        assertEquals("ru", DesktopStrings.forPreference("ru").locale)
    }

    @Test
    fun arabicAndUrduReadRightToLeft() {
        assertTrue(DesktopStrings("ar").isRightToLeft)
        assertTrue(DesktopStrings("ur").isRightToLeft)
        assertFalse(DesktopStrings("ru").isRightToLeft)
    }

    @Test
    fun versionLineFillsItsPlaceholders() {
        assertEquals("Version 1.0 (rules 2, content 3)", DesktopStrings("en").format("about_version", "1.0", 2, 3))
    }

    @Test
    fun everyMenuTitleAndGameItemGetsAMnemonicInEveryTable() {
        DesktopStrings.TABLES.values.forEach { table ->
            val titles = listOf("menu_game", "menu_board", "menu_view", "menu_help").map { table.getValue(it) }
            val game = listOf("action_continue", "menu_settings", "action_exit").map { table.getValue(it) }
            val board = listOf("board_square", "board_round").map { table.getValue(it) }
            (DesktopMnemonics.assign(titles) + DesktopMnemonics.assign(game) + DesktopMnemonics.assign(board)).forEach { label ->
                assertNotNull(label.mnemonic, "No mnemonic for ${label.text}")
            }
        }
    }

    @Test
    fun allSupportedLocalesHaveNonBlankEndonyms() {
        val options = DesktopLanguageCatalog.supportedOptions
        assertEquals(ContentCatalog.LOCALES.size, options.size)
        options.forEach { option ->
            assertNotNull(option.code)
            assertTrue(option.endonym.isNotBlank())
        }
    }
}
