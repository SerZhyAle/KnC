package com.sza.knc.desktop.game

/** A rectangle in logical pixels (dp, 96 DPI basis), the unit the window state reports. */
data class DesktopWindowBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height

    fun intersectionArea(other: DesktopWindowBounds): Long {
        val overlapWidth = minOf(right, other.right) - maxOf(x, other.x)
        val overlapHeight = minOf(bottom, other.bottom) - maxOf(y, other.y)
        return if (overlapWidth <= 0 || overlapHeight <= 0) 0L else overlapWidth.toLong() * overlapHeight.toLong()
    }

    /** Squared distance from the centre of [other] to the nearest point of this rectangle. */
    fun distanceSquaredTo(other: DesktopWindowBounds): Long {
        val centreX = other.x + other.width / 2
        val centreY = other.y + other.height / 2
        val dx = when {
            centreX < x -> x - centreX
            centreX > right -> centreX - right
            else -> 0
        }.toLong()
        val dy = when {
            centreY < y -> y - centreY
            centreY > bottom -> centreY - bottom
            else -> 0
        }.toLong()
        return dx * dx + dy * dy
    }
}

/** The remembered window: the normal (restored) rectangle and whether the window was maximized. */
data class DesktopWindowPlacement(val normal: DesktopWindowBounds, val maximized: Boolean)

/** Where and how large the window opens, and the minimum size it accepts. */
data class DesktopWindowStart(
    val bounds: DesktopWindowBounds,
    val maximized: Boolean,
    val minWidth: Int,
    val minHeight: Int,
)

/**
 * Window geometry (APP-BEHAVIOUR rule 10, WINDOWS-SCALE S6): the normal rectangle is kept in
 * logical pixels, restored onto the work area that holds most of it - or onto the nearest one when
 * its monitor is gone - and clamped to that work area; the minimum size never exceeds 90 percent of it.
 */
object DesktopWindowPlacementPolicy {
    const val DEFAULT_WIDTH = 900
    const val DEFAULT_HEIGHT = 720
    const val MIN_WIDTH = 560
    const val MIN_HEIGHT = 420
    private const val MIN_SHARE_NUMERATOR = 9
    private const val MIN_SHARE_DENOMINATOR = 10

    /**
     * [workAreas] lists the work area of every monitor, the primary one first; an empty list means
     * the screens are unknown and the saved rectangle is used as it is.
     */
    fun start(saved: DesktopWindowPlacement?, workAreas: List<DesktopWindowBounds>): DesktopWindowStart {
        val primary = workAreas.firstOrNull()
        val wanted = saved?.normal ?: defaultBounds(primary)
        val area = areaFor(wanted, workAreas)
        val minWidth = area?.let { minimumWithin(MIN_WIDTH, it.width) } ?: MIN_WIDTH
        val minHeight = area?.let { minimumWithin(MIN_HEIGHT, it.height) } ?: MIN_HEIGHT
        val bounds = area?.let { clampInto(wanted, it, minWidth, minHeight) } ?: wanted
        return DesktopWindowStart(
            bounds = bounds,
            maximized = saved?.maximized == true,
            minWidth = minWidth,
            minHeight = minHeight,
        )
    }

    /** Clamps [bounds] onto the best work area; used for windows and for owned dialogs alike. */
    fun clamp(bounds: DesktopWindowBounds, workAreas: List<DesktopWindowBounds>): DesktopWindowBounds {
        val area = areaFor(bounds, workAreas) ?: return bounds
        return clampInto(bounds, area, minWidth = 1, minHeight = 1)
    }

    private fun defaultBounds(primary: DesktopWindowBounds?): DesktopWindowBounds {
        if (primary == null) return DesktopWindowBounds(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT)
        val width = minOf(DEFAULT_WIDTH, primary.width)
        val height = minOf(DEFAULT_HEIGHT, primary.height)
        return DesktopWindowBounds(
            x = primary.x + (primary.width - width) / 2,
            y = primary.y + (primary.height - height) / 2,
            width = width,
            height = height,
        )
    }

    private fun areaFor(bounds: DesktopWindowBounds, workAreas: List<DesktopWindowBounds>): DesktopWindowBounds? {
        if (workAreas.isEmpty()) return null
        val overlapping = workAreas.maxByOrNull { it.intersectionArea(bounds) }
        if (overlapping != null && overlapping.intersectionArea(bounds) > 0L) return overlapping
        return workAreas.minByOrNull { it.distanceSquaredTo(bounds) }
    }

    private fun minimumWithin(minimum: Int, available: Int): Int =
        minOf(minimum, available * MIN_SHARE_NUMERATOR / MIN_SHARE_DENOMINATOR).coerceAtLeast(1)

    private fun clampInto(
        bounds: DesktopWindowBounds,
        area: DesktopWindowBounds,
        minWidth: Int,
        minHeight: Int,
    ): DesktopWindowBounds {
        val width = bounds.width.coerceAtLeast(minWidth).coerceAtMost(area.width)
        val height = bounds.height.coerceAtLeast(minHeight).coerceAtMost(area.height)
        return DesktopWindowBounds(
            x = bounds.x.coerceIn(area.x, area.right - width),
            y = bounds.y.coerceIn(area.y, area.bottom - height),
            width = width,
            height = height,
        )
    }
}
