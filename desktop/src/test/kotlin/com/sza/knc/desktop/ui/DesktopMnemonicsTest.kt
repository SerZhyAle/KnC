package com.sza.knc.desktop.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopMnemonicsTest {
    @Test
    fun markedLettersComeFirstAndOtherLabelsTakeAFreeLetter() {
        val labels = DesktopMnemonics.assign(listOf("&Game", "Go", "&Board", "Exit"))

        assertEquals(
            listOf(
                DesktopMenuLabel("Game", 'G'),
                DesktopMenuLabel("Go", 'o'),
                DesktopMenuLabel("Board", 'B'),
                DesktopMenuLabel("Exit", 'E'),
            ),
            labels,
        )
    }

    @Test
    fun cyrillicMarkersAreStrippedAndHonoured() {
        val labels = DesktopMnemonics.assign(listOf("В&ыход", "Выбор"))

        assertEquals(DesktopMenuLabel("Выход", 'ы'), labels[0])
        assertEquals(DesktopMenuLabel("Выбор", 'В'), labels[1])
    }

    @Test
    fun labelWithNoFreeLetterHasNoMnemonic() {
        val labels = DesktopMnemonics.assign(listOf("&Ab", "&Ba", "AB"))

        assertEquals("AB", labels[2].text)
        assertNull(labels[2].mnemonic)
    }
}
