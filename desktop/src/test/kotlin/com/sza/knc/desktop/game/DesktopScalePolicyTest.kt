package com.sza.knc.desktop.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopScalePolicyTest {
    @Test
    fun layoutFactorAndPixelResolutionFollowWindowsScaleFormulas() {
        assertEquals(1.0, DesktopScalePolicy.layoutFactor(96))
        assertEquals(1.5, DesktopScalePolicy.layoutFactor(144))
        assertEquals(2.25, DesktopScalePolicy.layoutFactor(216))

        assertEquals(18, DesktopScalePolicy.resolvePx(12.0, dpi = 144, designMultiplier = 1.0))
        assertEquals(27, DesktopScalePolicy.resolvePx(12.0, dpi = 144, designMultiplier = 1.5))
        assertEquals(18.0, DesktopScalePolicy.resolveLogical(12.0, designMultiplier = 1.5))
    }

    @Test
    fun workAreaLogicalSizeAndNinetyPercentMinimumCapHoldOnSmallScreens() {
        val (wLpx, hLpx) = DesktopScalePolicy.effectiveWorkAreaLpx(1366, 768, dpi = 144)
        assertEquals(910, wLpx)
        assertEquals(512, hLpx)

        val (capW, capH) = DesktopScalePolicy.capMinimumSize(900, 600, wLpx, hLpx)
        assertEquals(819, capW)
        assertEquals(460, capH)
    }

    @Test
    fun narrowRailBreakpointSwitchesBelow560Dp() {
        assertTrue(DesktopScalePolicy.useCompactNavigation(559))
        assertFalse(DesktopScalePolicy.useCompactNavigation(560))
    }

    @Test
    fun settingsWindowOpensOnOwnersMonitorAndClampsToWorkArea() {
        val primary = DesktopWindowBounds(0, 0, 1920, 1040)
        val second = DesktopWindowBounds(1920, 0, 1280, 984)
        val ownerOnSecond = DesktopWindowBounds(2000, 80, 900, 720)

        val start = DesktopScalePolicy.settingsStartBounds(
            savedSize = DesktopWindowBounds(50, 50, 760, 580),
            ownerBounds = ownerOnSecond,
            workAreas = listOf(primary, second),
        )

        assertTrue(start.bounds.x >= second.x)
        assertTrue(start.bounds.right <= second.right)
        assertEquals(760, start.bounds.width)
        assertEquals(580, start.bounds.height)
    }
}
