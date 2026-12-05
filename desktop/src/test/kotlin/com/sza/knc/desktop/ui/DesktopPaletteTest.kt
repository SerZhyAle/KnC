package com.sza.knc.desktop.ui

import com.sza.knc.desktop.game.DesktopThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopPaletteTest {
    @Test
    fun lightAndDarkPalettesMeetWcagContrastMinimums() {
        listOf("LIGHT" to DesktopPalette.LIGHT, "DARK" to DesktopPalette.DARK).forEach { (name, palette) ->
            val surfaces = listOf(palette.background, palette.surface, palette.surfaceSunken, palette.surfaceSelected, palette.control)
            surfaces.forEach { surface ->
                assertTrue(
                    DesktopPalette.contrastRatio(palette.text, surface) >= 4.5,
                    "$name text contrast < 4.5 on $surface",
                )
                assertTrue(
                    DesktopPalette.contrastRatio(palette.mutedText, surface) >= 4.5,
                    "$name mutedText contrast < 4.5 on $surface",
                )
                assertTrue(
                    DesktopPalette.contrastRatio(palette.disabledText, surface) >= 3.0,
                    "$name disabledText contrast < 3.0 on $surface",
                )
            }
            assertTrue(DesktopPalette.contrastRatio(palette.onAccent, palette.accent) >= 4.5, "$name onAccent < 4.5")
            assertTrue(DesktopPalette.contrastRatio(palette.onDanger, palette.danger) >= 4.5, "$name onDanger < 4.5")
            assertTrue(DesktopPalette.contrastRatio(palette.link, palette.background) >= 4.5, "$name link < 4.5")
            assertTrue(DesktopPalette.contrastRatio(palette.outline, palette.surface) >= 3.0, "$name outline < 3.0")
            assertTrue(DesktopPalette.contrastRatio(palette.warning, palette.surface) >= 4.5, "$name warning < 4.5")
            assertTrue(DesktopPalette.contrastRatio(palette.success, palette.surface) >= 4.5, "$name success < 4.5")
        }
    }

    @Test
    fun themeSelectionRespectsSystemAndHighContrastPrecedence() {
        assertEquals(DesktopPalette.LIGHT, DesktopPalette.chrome(DesktopThemeMode.SYSTEM, systemDark = false, highContrast = false))
        assertEquals(DesktopPalette.DARK, DesktopPalette.chrome(DesktopThemeMode.SYSTEM, systemDark = true, highContrast = false))
        assertEquals(DesktopPalette.DARK, DesktopPalette.chrome(DesktopThemeMode.DARK, systemDark = false, highContrast = false))
        assertEquals(DesktopPalette.LIGHT, DesktopPalette.chrome(DesktopThemeMode.LIGHT, systemDark = true, highContrast = false))

        val hcSystem = DesktopPalette.chrome(DesktopThemeMode.SYSTEM, systemDark = false, highContrast = true)
        val hcLight = DesktopPalette.chrome(DesktopThemeMode.LIGHT, systemDark = false, highContrast = true)
        val hcDark = DesktopPalette.chrome(DesktopThemeMode.DARK, systemDark = true, highContrast = true)
        assertEquals(hcSystem, hcLight)
        assertEquals(hcSystem, hcDark)
    }
}
