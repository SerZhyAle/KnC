package com.sza.knc.desktop.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.desktop.DesktopLog
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

/** Everything the desktop client keeps between launches. The file is private to this client. */
data class DesktopSavedState(
    val snapshot: GameStateSnapshot? = null,
    val mode: GameMode = GameMode.CLASSIC,
    val gameType: GameType = GameType.SQUARE_GROWING,
    val window: DesktopWindowPlacement? = null,
    val languageCode: String? = null,
    val themeMode: DesktopThemeMode = DesktopThemeMode.SYSTEM,
    val settingsPage: DesktopSettingsPage = DesktopSettingsPage.GENERAL,
    val settingsWindow: DesktopWindowBounds? = null,
    val leaderboardGuestToken: String? = null,
    val leaderboardGuestPseudonym: String? = null,
    val soundEnabled: Boolean = true,
    val personalRecords: PersonalRecordsStore = PersonalRecordsStore(),
    val personalRecordsReset: Boolean = false,
) {
    fun withGame(game: DesktopGameState, savedAtEpochMillis: Long): DesktopSavedState = copy(
        snapshot = GameStateSnapshot.fromLevelState(
            state = game.levelState,
            customBoard = game.customBoard,
            updatedAtEpochMillis = savedAtEpochMillis,
            rulesVersion = game.buildStamp.rulesVersion,
            contentVersion = game.buildStamp.contentVersion,
        ),
        mode = game.mode,
        gameType = game.gameType,
        personalRecords = game.personalRecords,
        personalRecordsReset = false,
    )
}

sealed interface DesktopStoreLoad {
    data object Missing : DesktopStoreLoad

    data class Loaded(val saved: DesktopSavedState) : DesktopStoreLoad

    /** The file could not be used; it was renamed to [backup] (null when even that failed). */
    data class Unreadable(val reason: String, val backup: Path?) : DesktopStoreLoad
}

/**
 * Reads and writes the save file: a properties file holding the core's [GameStateSnapshot] storage
 * string, the visual mode, the board type, the window placement, preferences and the versions that
 * wrote it. Writes go to a sibling temporary file first and replace the save in one move.
 */
class DesktopStateStore(
    private val file: Path,
    private val buildStamp: BuildStamp,
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    private var preserveUnreadableFile = false

    fun load(): DesktopStoreLoad {
        if (!Files.isRegularFile(file)) return DesktopStoreLoad.Missing
        val properties = Properties()
        val readFailure = try {
            Files.newInputStream(file).use { properties.load(it) }
            null
        } catch (exception: IOException) {
            "the file could not be read: ${exception.message}"
        } catch (exception: IllegalArgumentException) {
            "the file is malformed: ${exception.message}"
        }
        return when (val outcome = if (readFailure != null) Parse.Failed(readFailure) else parse(properties)) {
            is Parse.Read -> DesktopStoreLoad.Loaded(outcome.saved)
            is Parse.Failed -> {
                DesktopLog.warn("Saved game ignored: ${outcome.reason}")
                val backup = keepAsBackup()
                preserveUnreadableFile = backup == null
                DesktopStoreLoad.Unreadable(outcome.reason, backup)
            }
        }
    }

    @Throws(IOException::class)
    fun write(saved: DesktopSavedState) {
        if (preserveUnreadableFile) throw IOException("The unreadable save could not be backed up; it was not overwritten")
        val properties = Properties()
        properties.setProperty(KEY_FORMAT, FORMAT_VERSION.toString())
        properties.setProperty(KEY_APP_VERSION, buildStamp.appVersion)
        properties.setProperty(KEY_RULES_VERSION, buildStamp.rulesVersion.toString())
        properties.setProperty(KEY_CONTENT_VERSION, buildStamp.contentVersion.toString())
        properties.setProperty(KEY_MODE, saved.mode.name)
        properties.setProperty(KEY_GAME_TYPE, saved.gameType.name)
        saved.snapshot?.let { properties.setProperty(KEY_SNAPSHOT, it.toStorage()) }
        saved.window?.let { placement ->
            properties.setProperty(KEY_WINDOW_X, placement.normal.x.toString())
            properties.setProperty(KEY_WINDOW_Y, placement.normal.y.toString())
            properties.setProperty(KEY_WINDOW_WIDTH, placement.normal.width.toString())
            properties.setProperty(KEY_WINDOW_HEIGHT, placement.normal.height.toString())
            properties.setProperty(KEY_WINDOW_MAXIMIZED, placement.maximized.toString())
        }
        DesktopLanguageCatalog.normalizeCode(saved.languageCode)?.let {
            properties.setProperty(KEY_PREF_LANGUAGE, it)
        }
        properties.setProperty(KEY_PREF_THEME, saved.themeMode.name)
        properties.setProperty(KEY_PREF_SOUND, saved.soundEnabled.toString())
        properties.setProperty(KEY_SETTINGS_PAGE, saved.settingsPage.id)
        saved.settingsWindow?.let { bounds ->
            properties.setProperty(KEY_SETTINGS_X, bounds.x.toString())
            properties.setProperty(KEY_SETTINGS_Y, bounds.y.toString())
            properties.setProperty(KEY_SETTINGS_WIDTH, bounds.width.toString())
            properties.setProperty(KEY_SETTINGS_HEIGHT, bounds.height.toString())
        }
        saved.leaderboardGuestToken?.takeIf { it.isNotBlank() }?.let { guestToken ->
            saved.leaderboardGuestPseudonym?.takeIf { it.isNotBlank() }?.let { pseudonym ->
                properties.setProperty(KEY_LEADERBOARD_GUEST_TOKEN, guestToken)
                properties.setProperty(KEY_LEADERBOARD_PSEUDONYM, pseudonym)
            }
        }
        properties.setProperty(KEY_PERSONAL_RECORDS, saved.personalRecords.toStorage())
        file.parent?.let { Files.createDirectories(it) }
        val temporary = file.resolveSibling("${file.fileName}$TEMPORARY_SUFFIX")
        Files.newOutputStream(temporary).use { properties.store(it, FILE_COMMENT) }
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (exception: AtomicMoveNotSupportedException) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun parse(properties: Properties): Parse {
        val format = properties.getProperty(KEY_FORMAT)?.trim()?.toIntOrNull()
            ?: return Parse.Failed("the format version is missing")
        if (format < 1 || format > FORMAT_VERSION) {
            return Parse.Failed("format $format is not supported by this version (it reads $FORMAT_VERSION)")
        }
        val rawSnapshot = properties.getProperty(KEY_SNAPSHOT)
        val snapshot = if (rawSnapshot.isNullOrEmpty()) {
            null
        } else {
            try {
                GameStateSnapshot.fromStorage(rawSnapshot)
            } catch (exception: IndexOutOfBoundsException) {
                return Parse.Failed("the saved level contains invalid board geometry")
            } ?: return Parse.Failed("the saved level cannot be decoded")
        }
        if (snapshot != null) {
            if (snapshot.rulesVersion > buildStamp.rulesVersion) {
                return Parse.Failed(
                    "the saved level uses rules ${snapshot.rulesVersion}, newer than rules ${buildStamp.rulesVersion}",
                )
            }
            if (!snapshot.isPlayable()) return Parse.Failed("the saved level is not a valid level")
        }
        val gameType = GameType.entries.firstOrNull { it.name == properties.getProperty(KEY_GAME_TYPE) }
            ?: snapshot?.config?.gameType
            ?: GameType.SQUARE_GROWING
        val (personalRecords, personalRecordsReset) = when (
            val recordsLoad = PersonalRecordsStore.fromStorage(properties.getProperty(KEY_PERSONAL_RECORDS))
        ) {
            PersonalRecordsLoadResult.Missing -> PersonalRecordsStore() to false
            is PersonalRecordsLoadResult.Valid -> recordsLoad.store to false
            is PersonalRecordsLoadResult.Corrupted -> {
                DesktopLog.warn("Unreadable personal records reset: ${recordsLoad.reason}")
                PersonalRecordsStore() to true
            }
        }
        return Parse.Read(
            DesktopSavedState(
                snapshot = snapshot,
                mode = GameMode.fromStorageName(properties.getProperty(KEY_MODE)),
                gameType = gameType,
                window = readBounds(properties, KEY_WINDOW_X, KEY_WINDOW_Y, KEY_WINDOW_WIDTH, KEY_WINDOW_HEIGHT)
                    ?.let { bounds ->
                        val maximized = properties.getProperty(KEY_WINDOW_MAXIMIZED)?.trim() == true.toString()
                        DesktopWindowPlacement(bounds, maximized)
                    },
                languageCode = DesktopLanguageCatalog.normalizeCode(properties.getProperty(KEY_PREF_LANGUAGE)),
                themeMode = DesktopThemeMode.fromStorageName(properties.getProperty(KEY_PREF_THEME)),
                soundEnabled = properties.getProperty(KEY_PREF_SOUND)?.trim()?.toBooleanStrictOrNull() ?: true,
                settingsPage = DesktopSettingsPage.fromStorageId(properties.getProperty(KEY_SETTINGS_PAGE)),
                settingsWindow = readBounds(properties, KEY_SETTINGS_X, KEY_SETTINGS_Y, KEY_SETTINGS_WIDTH, KEY_SETTINGS_HEIGHT),
                leaderboardGuestToken = properties.getProperty(KEY_LEADERBOARD_GUEST_TOKEN)?.trim()?.takeIf { it.isNotBlank() },
                leaderboardGuestPseudonym = properties.getProperty(KEY_LEADERBOARD_PSEUDONYM)?.trim()?.takeIf { it.isNotBlank() },
                personalRecords = personalRecords,
                personalRecordsReset = personalRecordsReset,
            ),
        )
    }

    private fun GameStateSnapshot.isPlayable(): Boolean = try {
        toLevelState()
        true
    } catch (exception: IllegalArgumentException) {
        DesktopLog.warn("Saved level failed validation", exception)
        false
    }

    private fun readBounds(
        properties: Properties,
        xKey: String,
        yKey: String,
        widthKey: String,
        heightKey: String,
    ): DesktopWindowBounds? {
        val x = properties.getProperty(xKey)?.trim()?.toIntOrNull() ?: return null
        val y = properties.getProperty(yKey)?.trim()?.toIntOrNull() ?: return null
        val width = properties.getProperty(widthKey)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val height = properties.getProperty(heightKey)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return DesktopWindowBounds(x, y, width, height)
    }

    private fun keepAsBackup(): Path? {
        val backup = file.resolveSibling("${file.fileName}$BACKUP_INFIX${now().format(BACKUP_STAMP)}")
        return try {
            Files.move(file, backup)
            backup
        } catch (exception: IOException) {
            DesktopLog.warn("The unreadable save could not be kept as $backup", exception)
            null
        }
    }

    private sealed interface Parse {
        class Read(val saved: DesktopSavedState) : Parse

        class Failed(val reason: String) : Parse
    }

    companion object {
        const val FORMAT_VERSION = 1
        const val FILE_NAME = "knc-desktop.properties"
        const val BACKUP_INFIX = ".unreadable-"
        const val TEMPORARY_SUFFIX = ".tmp"
        private const val FILE_COMMENT = "KnC desktop save - written by the game, private to this client"
        private val BACKUP_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private const val KEY_FORMAT = "format"
        private const val KEY_APP_VERSION = "appVersion"
        private const val KEY_RULES_VERSION = "rulesVersion"
        private const val KEY_CONTENT_VERSION = "contentVersion"
        private const val KEY_MODE = "mode"
        private const val KEY_GAME_TYPE = "gameType"
        private const val KEY_SNAPSHOT = "snapshot"
        private const val KEY_WINDOW_X = "window.x"
        private const val KEY_WINDOW_Y = "window.y"
        private const val KEY_WINDOW_WIDTH = "window.width"
        private const val KEY_WINDOW_HEIGHT = "window.height"
        private const val KEY_WINDOW_MAXIMIZED = "window.maximized"
        private const val KEY_PREF_LANGUAGE = "pref.language"
        private const val KEY_PREF_THEME = "pref.theme"
        private const val KEY_PREF_SOUND = "pref.sound"
        private const val KEY_SETTINGS_PAGE = "settings.page"
        private const val KEY_SETTINGS_X = "settings.x"
        private const val KEY_SETTINGS_Y = "settings.y"
        private const val KEY_SETTINGS_WIDTH = "settings.width"
        private const val KEY_SETTINGS_HEIGHT = "settings.height"
        private const val KEY_LEADERBOARD_GUEST_TOKEN = "leaderboard.guestToken"
        private const val KEY_LEADERBOARD_PSEUDONYM = "leaderboard.pseudonym"
        private const val KEY_PERSONAL_RECORDS = "personalRecords"
    }
}
