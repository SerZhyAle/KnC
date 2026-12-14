package com.sza.knc.desktop.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import java.nio.file.Files
import java.nio.file.Path
import java.io.IOException
import java.time.LocalDateTime
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopStateStoreTest {
    private val stamp = BuildStamp(appVersion = "1.2.3-test")

    private fun withStore(block: (Path, DesktopStateStore) -> Unit) {
        val folder = Files.createTempDirectory("knc-desktop-store")
        try {
            val file = folder.resolve(DesktopStateStore.FILE_NAME)
            block(file, DesktopStateStore(file, stamp) { LocalDateTime.of(2026, 12, 3, 12, 0, 0) })
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private fun snapshot(rulesVersion: Int = stamp.rulesVersion): GameStateSnapshot =
        GameStateSnapshot.fromLevelState(
            state = GameBoardGenerator().createInitialState(
                GameLevelProgression.configFor(gameType = GameType.ROUND_FIXED, levelNumber = 2, seed = 99L),
            ),
            updatedAtEpochMillis = 5L,
            rulesVersion = rulesVersion,
            contentVersion = stamp.contentVersion,
        )

    @Test
    fun missingFileReadsAsMissing() = withStore { _, store ->
        assertEquals(DesktopStoreLoad.Missing, store.load())
    }

    @Test
    fun savedStateRoundTripsAndRecordsTheVersions() = withStore { file, store ->
        val saved = DesktopSavedState(
            snapshot = snapshot(),
            mode = GameMode.KRYVAVITSA,
            gameType = GameType.ROUND_FIXED,
            window = DesktopWindowPlacement(DesktopWindowBounds(10, 20, 800, 600), maximized = true),
            languageCode = "uk",
            themeMode = DesktopThemeMode.DARK,
            settingsPage = DesktopSettingsPage.GAMEPLAY,
            settingsWindow = DesktopWindowBounds(40, 60, 720, 540),
            soundEnabled = false,
        )

        store.write(saved)

        val loaded = assertIs<DesktopStoreLoad.Loaded>(store.load())
        assertEquals(saved, loaded.saved)
        val raw = Properties().apply { Files.newInputStream(file).use { load(it) } }
        assertEquals("1.2.3-test", raw.getProperty("appVersion"))
        assertEquals(stamp.rulesVersion.toString(), raw.getProperty("rulesVersion"))
        assertEquals(stamp.contentVersion.toString(), raw.getProperty("contentVersion"))
        assertFalse(Files.exists(file.resolveSibling("${file.fileName}${DesktopStateStore.TEMPORARY_SUFFIX}")))
    }

    @Test
    fun unreadableFileIsKeptAsABackup() = withStore { file, store ->
        Files.writeString(file, "format=1\nsnapshot=not-a-snapshot\n")

        val load = assertIs<DesktopStoreLoad.Unreadable>(store.load())

        val backup = assertNotNull(load.backup)
        assertEquals("knc-desktop.properties.unreadable-20261203-120000", backup.fileName.toString())
        assertTrue(Files.exists(backup))
        assertFalse(Files.exists(file))
    }

    @Test
    fun invalidBoardGeometryIsKeptAsABackup() = withStore { file, store ->
        // The area overflows Int, allowing an empty board to reach the storage decoder.
        val damaged = snapshot().copy(board = GameBoard(width = 65_536, height = 65_536, cells = emptyList()))
        store.write(DesktopSavedState(snapshot = damaged))
        val original = Files.readString(file)

        val load = assertIs<DesktopStoreLoad.Unreadable>(store.load())

        assertEquals(original, Files.readString(assertNotNull(load.backup)))
        assertFalse(Files.exists(file))
    }

    @Test
    fun failedBackupPreservesBothFilesOnLaterSave() = withStore { file, store ->
        val damaged = "format=1\nsnapshot=not-a-snapshot\n"
        val backup = file.resolveSibling("${file.fileName}.unreadable-20261203-120000")
        Files.writeString(file, damaged)
        Files.writeString(backup, "earlier backup")

        assertNull(assertIs<DesktopStoreLoad.Unreadable>(store.load()).backup)
        assertFailsWith<IOException> { store.write(DesktopSavedState()) }
        assertEquals(damaged, Files.readString(file))
        assertEquals("earlier backup", Files.readString(backup))
    }

    @Test
    fun newerFormatIsNotRead() = withStore { file, store ->
        Files.writeString(file, "format=${DesktopStateStore.FORMAT_VERSION + 1}\n")

        assertIs<DesktopStoreLoad.Unreadable>(store.load())
    }

    @Test
    fun levelFromNewerRulesIsNotRead() = withStore { _, store ->
        store.write(DesktopSavedState(snapshot = snapshot(rulesVersion = stamp.rulesVersion + 1)))

        assertIs<DesktopStoreLoad.Unreadable>(store.load())
    }

    @Test
    fun saveWithoutALevelKeepsModeAndBoardType() = withStore { file, store ->
        Files.writeString(file, "format=1\nmode=CONTRAST\ngameType=ROUND_FIXED\n")

        val loaded = assertIs<DesktopStoreLoad.Loaded>(store.load())

        assertNull(loaded.saved.snapshot)
        assertEquals(GameMode.CONTRAST, loaded.saved.mode)
        assertEquals(GameType.ROUND_FIXED, loaded.saved.gameType)
        assertNull(loaded.saved.window)
        assertNull(loaded.saved.languageCode)
        assertEquals(DesktopThemeMode.SYSTEM, loaded.saved.themeMode)
        assertEquals(DesktopSettingsPage.GENERAL, loaded.saved.settingsPage)
        assertNull(loaded.saved.settingsWindow)
        assertTrue(loaded.saved.soundEnabled)
    }
}
