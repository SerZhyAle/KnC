package com.sza.knc.desktop.ui

import com.sza.knc.desktop.game.DesktopWindowBounds
import com.sza.knc.desktop.game.DesktopWindowPlacementPolicy
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.Window

/** The monitors as the window system reports them, in logical pixels. */
object DesktopScreens {
    /** The work area (screen minus taskbars) of every monitor, the primary one first. */
    fun workAreas(): List<DesktopWindowBounds> {
        if (GraphicsEnvironment.isHeadless()) return emptyList()
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val primary = environment.defaultScreenDevice
        val toolkit = Toolkit.getDefaultToolkit()
        val devices = listOf(primary) + environment.screenDevices.filter { it != primary }
        return devices.map { device ->
            val configuration = device.defaultConfiguration
            val screen = configuration.bounds
            val insets = toolkit.getScreenInsets(configuration)
            DesktopWindowBounds(
                x = screen.x + insets.left,
                y = screen.y + insets.top,
                width = screen.width - insets.left - insets.right,
                height = screen.height - insets.top - insets.bottom,
            )
        }.filter { it.width > 0 && it.height > 0 }
    }

    /** A [width] by [height] rectangle centred on [owner] and kept inside a work area. */
    fun centredOn(owner: Window?, width: Int, height: Int): DesktopWindowBounds {
        val areas = workAreas()
        val anchor = owner?.bounds?.let { DesktopWindowBounds(it.x, it.y, it.width, it.height) }
            ?: areas.firstOrNull()
            ?: DesktopWindowBounds(0, 0, width, height)
        val centred = DesktopWindowBounds(
            x = anchor.x + (anchor.width - width) / 2,
            y = anchor.y + (anchor.height - height) / 2,
            width = width,
            height = height,
        )
        return if (areas.isEmpty()) centred else DesktopWindowPlacementPolicy.clamp(centred, areas)
    }
}
