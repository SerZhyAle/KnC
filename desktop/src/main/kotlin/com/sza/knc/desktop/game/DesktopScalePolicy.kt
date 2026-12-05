package com.sza.knc.desktop.game

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, platform-neutral sizing and work-area policy (WINDOWS-SCALE 0.3 rules S1, S2 and S6).
 * Compose Desktop lays out in density-independent units (dp) and applies the window scale K once.
 */
object DesktopScalePolicy {
    const val BASE_DPI = 96.0
    const val NARROW_RAIL_BREAKPOINT_DP = 560
    const val SETTINGS_DEFAULT_WIDTH = 720
    const val SETTINGS_DEFAULT_HEIGHT = 540
    const val SETTINGS_MIN_WIDTH = 460
    const val SETTINGS_MIN_HEIGHT = 360
    private const val MIN_WORK_AREA_NUMERATOR = 9
    private const val MIN_WORK_AREA_DENOMINATOR = 10

    /** WINDOWS-SCALE S1: K = max(1, D / 96). */
    fun layoutFactor(dpi: Int): Double = max(1.0, dpi.toDouble() / BASE_DPI)

    /** WINDOWS-SCALE S1: M = U * T. */
    fun designMultiplier(userScale: Double = 1.0, textScale: Double = 1.0): Double =
        userScale.coerceAtLeast(0.5) * textScale.coerceAtLeast(0.5)

    /** WINDOWS-SCALE S2 (DIU/Compose variant): product resolves l * M once and leaves K to toolkit. */
    fun resolveLogical(lpx: Double, designMultiplier: Double = 1.0): Double = lpx * designMultiplier

    /** WINDOWS-SCALE S2 (pixel formula): Px(l) = floor(l * K * M + 0.5). */
    fun resolvePx(lpx: Double, dpi: Int, designMultiplier: Double = 1.0): Int =
        floor(lpx * layoutFactor(dpi) * designMultiplier + 0.5).toInt()

    /** WINDOWS-SCALE S6: effective work area in logical pixels is A / K. */
    fun effectiveWorkAreaLpx(widthPx: Int, heightPx: Int, dpi: Int): Pair<Int, Int> {
        val k = layoutFactor(dpi)
        return floor(widthPx / k).toInt().coerceAtLeast(1) to floor(heightPx / k).toInt().coerceAtLeast(1)
    }

    /** WINDOWS-SCALE S6 rule 1: minimum size capped at 90% of available work area. */
    fun capMinimumSize(
        minWidthLpx: Int,
        minHeightLpx: Int,
        workAreaWidthLpx: Int,
        workAreaHeightLpx: Int,
    ): Pair<Int, Int> {
        val capW = (workAreaWidthLpx * MIN_WORK_AREA_NUMERATOR / MIN_WORK_AREA_DENOMINATOR).coerceAtLeast(1)
        val capH = (workAreaHeightLpx * MIN_WORK_AREA_NUMERATOR / MIN_WORK_AREA_DENOMINATOR).coerceAtLeast(1)
        return min(minWidthLpx.coerceAtLeast(1), capW) to min(minHeightLpx.coerceAtLeast(1), capH)
    }

    /** WINDOWS-SCALE S6 rule 4 / SETTINGS-NAVIGATION §2 rule 6: switch rail to top view when narrow. */
    fun useCompactNavigation(windowWidthDp: Int): Boolean = windowWidthDp < NARROW_RAIL_BREAKPOINT_DP

    /**
     * Resolves initial Settings window placement: opens centred on [ownerBounds]'s monitor, keeps
     * remembered size when available, and clamps inside the active monitor work area.
     */
    fun settingsStartBounds(
        savedSize: DesktopWindowBounds?,
        ownerBounds: DesktopWindowBounds?,
        workAreas: List<DesktopWindowBounds>,
        defaultWidth: Int = SETTINGS_DEFAULT_WIDTH,
        defaultHeight: Int = SETTINGS_DEFAULT_HEIGHT,
    ): DesktopWindowStart {
        val targetArea = selectArea(ownerBounds, workAreas)
        val wantedW = savedSize?.width?.takeIf { it > 0 } ?: defaultWidth
        val wantedH = savedSize?.height?.takeIf { it > 0 } ?: defaultHeight
        val (minW, minH) = if (targetArea != null) {
            capMinimumSize(SETTINGS_MIN_WIDTH, SETTINGS_MIN_HEIGHT, targetArea.width, targetArea.height)
        } else {
            SETTINGS_MIN_WIDTH to SETTINGS_MIN_HEIGHT
        }
        val width = targetArea?.let { wantedW.coerceIn(minW, it.width) } ?: wantedW.coerceAtLeast(minW)
        val height = targetArea?.let { wantedH.coerceIn(minH, it.height) } ?: wantedH.coerceAtLeast(minH)
        val anchor = ownerBounds ?: targetArea ?: DesktopWindowBounds(0, 0, width, height)
        val centred = DesktopWindowBounds(
            x = anchor.x + (anchor.width - width) / 2,
            y = anchor.y + (anchor.height - height) / 2,
            width = width,
            height = height,
        )
        val clamped = if (targetArea != null) {
            DesktopWindowBounds(
                x = centred.x.coerceIn(targetArea.x, targetArea.right - width),
                y = centred.y.coerceIn(targetArea.y, targetArea.bottom - height),
                width = width,
                height = height,
            )
        } else {
            centred
        }
        return DesktopWindowStart(bounds = clamped, maximized = false, minWidth = minW, minHeight = minH)
    }

    private fun selectArea(
        ownerBounds: DesktopWindowBounds?,
        workAreas: List<DesktopWindowBounds>,
    ): DesktopWindowBounds? {
        if (workAreas.isEmpty()) return null
        if (ownerBounds == null) return workAreas.first()
        val overlapping = workAreas.maxByOrNull { it.intersectionArea(ownerBounds) }
        if (overlapping != null && overlapping.intersectionArea(ownerBounds) > 0L) return overlapping
        return workAreas.minByOrNull { it.distanceSquaredTo(ownerBounds) }
    }
}
