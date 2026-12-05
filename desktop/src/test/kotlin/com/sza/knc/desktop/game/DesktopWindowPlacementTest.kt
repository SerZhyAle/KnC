package com.sza.knc.desktop.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopWindowPlacementTest {
    private val primary = DesktopWindowBounds(0, 0, 1920, 1040)
    private val second = DesktopWindowBounds(1920, 0, 1280, 984)

    @Test
    fun firstLaunchOpensTheDefaultSizeCentredOnThePrimaryWorkArea() {
        val start = DesktopWindowPlacementPolicy.start(saved = null, workAreas = listOf(primary, second))

        assertEquals(DesktopWindowBounds(510, 160, 900, 720), start.bounds)
        assertFalse(start.maximized)
    }

    @Test
    fun savedRectangleInsideAWorkAreaIsKeptWithItsMaximizedFlag() {
        val saved = DesktopWindowPlacement(DesktopWindowBounds(2000, 100, 900, 700), maximized = true)

        val start = DesktopWindowPlacementPolicy.start(saved, listOf(primary, second))

        assertEquals(saved.normal, start.bounds)
        assertTrue(start.maximized)
    }

    @Test
    fun rectangleOfADisconnectedMonitorMovesToTheNearestWorkArea() {
        val saved = DesktopWindowPlacement(DesktopWindowBounds(4000, 200, 800, 600), maximized = false)

        val start = DesktopWindowPlacementPolicy.start(saved, listOf(primary, second))

        assertEquals(DesktopWindowBounds(2400, 200, 800, 600), start.bounds)
    }

    @Test
    fun oversizedRectangleShrinksToTheWorkArea() {
        val saved = DesktopWindowPlacement(DesktopWindowBounds(-50, -50, 2500, 1500), maximized = false)

        val start = DesktopWindowPlacementPolicy.start(saved, listOf(primary))

        assertEquals(primary, start.bounds)
    }

    @Test
    fun minimumSizeStaysWithinNinetyPercentOfASmallWorkArea() {
        val small = DesktopWindowBounds(0, 0, 600, 400)

        val start = DesktopWindowPlacementPolicy.start(saved = null, workAreas = listOf(small))

        assertEquals(540, start.minWidth)
        assertEquals(360, start.minHeight)
        assertEquals(small, start.bounds)
    }

    @Test
    fun unknownScreensKeepTheSavedRectangle() {
        val saved = DesktopWindowPlacement(DesktopWindowBounds(5, 6, 700, 500), maximized = false)

        assertEquals(saved.normal, DesktopWindowPlacementPolicy.start(saved, emptyList()).bounds)
    }

    @Test
    fun dialogRectangleIsPulledBackOntoTheScreen() {
        val clamped = DesktopWindowPlacementPolicy.clamp(DesktopWindowBounds(1800, 900, 500, 300), listOf(primary))

        assertEquals(DesktopWindowBounds(1420, 740, 500, 300), clamped)
    }
}
