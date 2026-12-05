package com.sza.knc.desktop

import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.ContentStrings
import com.sza.knc.core.BuildStamp
import com.sza.knc.desktop.ui.AUTHOR_NAME
import com.sza.knc.desktop.ui.AUTHOR_SITE
import com.sza.knc.desktop.ui.runDesktopApp
import java.awt.GraphicsEnvironment
import kotlin.system.exitProcess

private const val ABOUT_DESCRIPTION = "Turn-based survival puzzle game based on the 1999 DOS original."
private const val USAGE_LINE = "Usage: knc-desktop [--about | --version]"
private const val VERSION_ARGUMENT = "--version"
private const val EXIT_NO_DISPLAY = 2
private val ABOUT_ARGUMENTS = setOf("about", "--about", "--help", "-h")

/** No arguments opens the game window; `--about` and `--version` print text and exit. */
fun main(args: Array<String>) {
    check(DesktopBuildInfo.CONTENT_MANIFEST_HASH == ContentBuildInfo.CONTENT_MANIFEST_HASH) {
        "Content manifest hash mismatch between DesktopBuildInfo and ContentBuildInfo."
    }
    val stamp = BuildStamp(
        appVersion = DesktopBuildInfo.APP_VERSION,
        rulesVersion = DesktopBuildInfo.RULES_VERSION,
        contentVersion = DesktopBuildInfo.CONTENT_VERSION,
        contentManifestHash = DesktopBuildInfo.CONTENT_MANIFEST_HASH,
    )
    val title = ContentStrings.getOrKey("game_title")
    when {
        args.any { it in ABOUT_ARGUMENTS } -> {
            println("$title Desktop")
            println(ABOUT_DESCRIPTION)
            println("Version: ${stamp.appVersion} (r${stamp.rulesVersion}/c${stamp.contentVersion})")
            println("Author: $AUTHOR_NAME - $AUTHOR_SITE")
            println(USAGE_LINE)
        }
        args.any { it == VERSION_ARGUMENT } -> println(
            "$title Desktop ${stamp.appVersion} " +
                "(r${stamp.rulesVersion}/c${stamp.contentVersion} ${stamp.contentManifestHash.take(8)})",
        )
        GraphicsEnvironment.isHeadless() -> {
            System.err.println("KnC desktop needs a display. $USAGE_LINE")
            exitProcess(EXIT_NO_DISPLAY)
        }
        else -> {
            val activation = when (val acquired = DesktopSingleInstance.acquireOrForward()) {
                DesktopSingleInstance.AcquireResult.ForwardedToPrimary -> exitProcess(0)
                is DesktopSingleInstance.AcquireResult.Primary -> acquired.handle
                is DesktopSingleInstance.AcquireResult.FallbackToNormal -> null
            }
            try {
                runDesktopApp(stamp, activation)
            } finally {
                activation?.close()
            }
            exitProcess(0)
        }
    }
}
