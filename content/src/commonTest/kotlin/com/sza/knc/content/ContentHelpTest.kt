package com.sza.knc.content

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContentHelpTest {
    @Test
    fun pickersUseAnchorsOnTheirParentHelp() {
        assertEquals(HelpTarget("android-game", "mode"), ContentHelp.resolve("android.game_mode_picker_title"))
        assertEquals(HelpTarget("android-game", "board"), ContentHelp.resolve("android.game_type_picker_title"))
        assertEquals(HelpTarget("wear-game", "mode"), ContentHelp.resolve("wear.SKIN_PICKER"))
        assertEquals(HelpTarget("wear-game", "board"), ContentHelp.resolve("wear.BOARD_TYPE_PICKER"))
    }

    @Test
    fun settingsPagesAndFocusedControlsUseTheirOwnAnchors() {
        assertEquals(HelpTarget("desktop-settings", "about"), ContentHelp.resolve("desktop.settings.about"))
        assertEquals(HelpTarget("desktop-settings", "language"), ContentHelp.resolve("desktop.DesktopSettingsWindow", "language"))
        assertEquals(HelpTarget("desktop-game", "board"), ContentHelp.resolve("desktop.DesktopGameWindow", "board"))
        assertEquals(HelpTarget("web-game", "board"), ContentHelp.resolve("web.knc-root", "board"))
        assertEquals(HelpTarget("web-diagnostics", "preview"), ContentHelp.resolve("web.knc-diag-dialog", "preview"))
        assertEquals(HelpTarget("android-game", "skip"), ContentHelp.resolve("android.MainActivity", "skip"))
        assertEquals(HelpTarget("android-about", "version"), ContentHelp.resolve("android.GameAboutActivity", "version"))
        assertEquals(HelpTarget("android-diagnostics", "save"), ContentHelp.resolve("android.diag_title", "save"))
        assertEquals(HelpTarget("desktop-diagnostics", "copy"), ContentHelp.resolve("desktop.DesktopDiagnosticsDialog", "copy"))
        assertEquals(HelpTarget("wear-about", "diagnostics"), ContentHelp.resolve("wear.game_about", "diagnostics"))
        assertEquals(HelpTarget("web-game", null), ContentHelp.resolve("web.knc-root", "missing"))
    }

    @Test
    fun absentAndConfirmationSurfacesHaveNoTarget() {
        assertNull(ContentHelp.resolve("web.knc-confirm-dialog"))
        assertNull(ContentHelp.resolve("wear.missing"))
    }
}
