package com.sza.knc.desktop.diagnostics

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameType
import com.sza.knc.desktop.DesktopLog
import com.sza.knc.desktop.game.DesktopGameState
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopDiagnosticsExporterTest {
    @Test
    fun preparesRedactedArchiveSavesCopyAndCleansUpTempOnCancel() {
        DesktopLog.clearForTest()
        val scratchRoot = Files.createTempDirectory("knc-desktop-diag-test-")
        try {
            val fakeSaveDir = scratchRoot.resolve("Users\\Alice\\AppData\\Roaming\\KnC")
            Files.createDirectories(fakeSaveDir)
            Files.writeString(fakeSaveDir.resolve("knc-desktop.properties"), "format=1\n")
            val tempRoot = scratchRoot.resolve("temp")
            val saveTarget = scratchRoot.resolve("exported.zip")

            DesktopLog.warn("Read failed at ${fakeSaveDir.resolve("knc-desktop.properties")} token=SecretTok123")
            val level = GameBoardGenerator().createInitialState(
                GameLevelProgression.configFor(gameType = GameType.SQUARE_GROWING, levelNumber = 1, seed = 42L),
            )
            val stamp = BuildStamp("26.1204.0350", 1, 1, "0".repeat(64))
            val game = DesktopGameState(
                levelState = level,
                mode = GameMode.CLASSIC,
                buildStamp = stamp,
            )

            val prepared = DesktopDiagnosticsExporter.prepare(
                stamp = stamp,
                game = game,
                locale = "en",
                saveDir = fakeSaveDir,
                tempRoot = tempRoot,
            )
            assertTrue(Files.isRegularFile(prepared.tempZipPath))

            ZipFile(prepared.tempZipPath.toFile()).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                assertTrue("environment.txt" in entries)
                assertTrue("diagnostic-envelope.json" in entries)
                assertTrue("desktop-session.log" in entries)
                val logText = zip.getInputStream(zip.getEntry("desktop-session.log")).readBytes().decodeToString()
                assertFalse(logText.contains("Alice"), logText)
                assertFalse(logText.contains("SecretTok123"), logText)
                assertTrue(logText.contains("<APP_DATA>") || logText.contains("<USER>"), logText)
            }

            DesktopDiagnosticsExporter.saveCopyTo(prepared, saveTarget)
            assertTrue(Files.isRegularFile(saveTarget))

            DesktopDiagnosticsExporter.discardTemp(prepared)
            assertFalse(Files.exists(prepared.tempZipPath))
            assertEquals(0, Files.list(tempRoot).use { it.count() })
        } finally {
            scratchRoot.toFile().deleteRecursively()
            DesktopLog.clearForTest()
        }
    }
}
