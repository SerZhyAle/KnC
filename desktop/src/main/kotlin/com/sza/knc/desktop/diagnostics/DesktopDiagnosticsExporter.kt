package com.sza.knc.desktop.diagnostics

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.diagnostics.DiagnosticBundle
import com.sza.knc.core.diagnostics.DiagnosticBundleBuilder
import com.sza.knc.core.diagnostics.DiagnosticEnvironment
import com.sza.knc.core.diagnostics.DiagnosticVolumeMetrics
import com.sza.knc.core.diagnostics.RedactionContext
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.desktop.DesktopLog
import com.sza.knc.desktop.game.DesktopGameState
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class PreparedDesktopDiagnostics(
    val bundle: DiagnosticBundle,
    val tempZipPath: Path,
)

data class DesktopHandoffResult(
    val copiedToClipboard: Boolean,
    val revealedFile: Boolean,
    val openedMailComposer: Boolean,
)

object DesktopDiagnosticsExporter {
    private val FILE_STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    fun prepare(
        stamp: BuildStamp,
        game: DesktopGameState,
        locale: String,
        saveDir: Path? = defaultSaveDir(),
        tempRoot: Path? = null,
        extraLogs: List<String> = DesktopLog.snapshotLines(),
    ): PreparedDesktopDiagnostics {
        val now = Instant.now()
        val userHome = System.getProperty("user.home").orEmpty()
        val appDataDirs = listOfNotNull(
            saveDir?.toAbsolutePath()?.toString(),
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() },
            System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() },
        ).distinct()
        val userHomeDirs = listOfNotNull(userHome.takeIf { it.isNotBlank() }).distinct()
        val context = RedactionContext(appDataDirs = appDataDirs, userHomeDirs = userHomeDirs)

        val saveMetrics = countSaveFiles(saveDir)
        val env = DiagnosticEnvironment(
            appId = "SZA.KnC",
            appVersion = stamp.appVersion,
            build = "r${stamp.rulesVersion}/c${stamp.contentVersion}",
            edition = "desktop-windows-x64",
            rulesVersion = stamp.rulesVersion,
            contentVersion = stamp.contentVersion,
            contentManifestHash = stamp.contentManifestHash,
            os = "${System.getProperty("os.name").orEmpty()} ${System.getProperty("os.version").orEmpty()}".trim(),
            arch = System.getProperty("os.arch").orEmpty(),
            dpiScale = detectDpiScale(),
            locale = locale,
            generatedUtc = DateTimeFormatter.ISO_INSTANT.format(now),
        )
        val metrics = DiagnosticVolumeMetrics(
            savedGamesCount = saveMetrics.first,
            activeLevel = game.levelNumber,
            activeGameType = game.gameType.name,
            activeMode = game.mode.name,
            logEntriesCount = extraLogs.size,
            unreadableBackupsCount = saveMetrics.second,
        )

        val rawSessionLog = if (extraLogs.isEmpty()) {
            "No desktop warnings recorded in this session."
        } else {
            extraLogs.joinToString("\n")
        }

        val bundle = DiagnosticBundleBuilder.build(
            environment = env,
            metrics = metrics,
            rawLogs = listOf("desktop-session.log" to rawSessionLog),
            stampForFileName = FILE_STAMP_FORMAT.format(now),
            context = context,
        )

        val dir = tempRoot?.also { Files.createDirectories(it) }
            ?: Files.createTempDirectory("knc-diag-")
        val tempZipPath = dir.resolve(bundle.fileName)
        Files.write(tempZipPath, bundle.zipBytes)
        return PreparedDesktopDiagnostics(bundle = bundle, tempZipPath = tempZipPath)
    }

    fun saveCopyTo(prepared: PreparedDesktopDiagnostics, destination: Path): Path {
        destination.parent?.let { Files.createDirectories(it) }
        Files.copy(prepared.tempZipPath, destination, StandardCopyOption.REPLACE_EXISTING)
        return destination
    }

    fun discardTemp(prepared: PreparedDesktopDiagnostics) {
        try {
            Files.deleteIfExists(prepared.tempZipPath)
            val parent = prepared.tempZipPath.parent
            if (parent != null && parent.fileName?.toString()?.startsWith("knc-diag-") == true) {
                Files.deleteIfExists(parent)
            }
        } catch (exception: IOException) {
            DesktopLog.warn("Could not delete temporary diagnostic archive", exception)
        }
    }

    fun copyTextToClipboard(text: String): Boolean = try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        clipboard.setContents(StringSelection(text), null)
        true
    } catch (exception: Exception) {
        DesktopLog.warn("Could not copy diagnostic text to clipboard", exception)
        false
    }

    fun handoffMailOrReveal(
        stamp: BuildStamp,
        savedPath: Path,
    ): DesktopHandoffResult {
        val copied = copyTextToClipboard(savedPath.toAbsolutePath().toString())
        val revealed = revealFile(savedPath)
        val openedMail = tryOpenMailComposer(stamp)
        return DesktopHandoffResult(
            copiedToClipboard = copied,
            revealedFile = revealed,
            openedMailComposer = openedMail,
        )
    }

    private fun revealFile(path: Path): Boolean {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        if (osName.contains("win")) {
            try {
                ProcessBuilder("explorer.exe", "/select,${path.toAbsolutePath()}").start()
                return true
            } catch (_: IOException) {
                // Fall back to Desktop directory browse below.
            }
        }
        return try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                Desktop.getDesktop().browseFileDirectory(path.toFile())
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun tryOpenMailComposer(stamp: BuildStamp): Boolean {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MAIL)) {
            return false
        }
        return try {
            Desktop.getDesktop().mail(URI(SupportConfig.mailtoUri("Desktop", stamp.appVersion)))
            true
        } catch (exception: Exception) {
            DesktopLog.warn("Could not open system mail composer", exception)
            false
        }
    }

    private fun countSaveFiles(saveDir: Path?): Pair<Int, Int> {
        if (saveDir == null || !Files.isDirectory(saveDir)) return 0 to 0
        var savedCount = 0
        var backupCount = 0
        try {
            Files.list(saveDir).use { stream ->
                stream.forEach { entry ->
                    val name = entry.fileName?.toString().orEmpty()
                    if (name == "knc-desktop.properties") savedCount++
                    if (name.contains(".unreadable-")) backupCount++
                }
            }
        } catch (_: IOException) {
            return 0 to 0
        }
        return savedCount to backupCount
    }

    private fun defaultSaveDir(): Path? {
        val roaming = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
            ?: System.getProperty("user.home")?.takeIf { it.isNotBlank() }?.let { Path.of(it, "AppData", "Roaming") }
        return roaming?.resolve("KnC")
    }

    private fun detectDpiScale(): Double = try {
        Toolkit.getDefaultToolkit().screenResolution / 96.0
    } catch (_: Exception) {
        1.0
    }
}
