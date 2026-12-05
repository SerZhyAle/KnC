package com.sza.knc.android.diagnostics

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.sza.knc.android.BuildConfig
import com.sza.knc.core.diagnostics.DiagnosticBundle
import com.sza.knc.core.diagnostics.DiagnosticBundleBuilder
import com.sza.knc.core.diagnostics.DiagnosticEnvironment
import com.sza.knc.core.diagnostics.DiagnosticRedactor
import com.sza.knc.core.diagnostics.DiagnosticVolumeMetrics
import com.sza.knc.core.diagnostics.RedactionContext
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.core.game.GameMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PreparedAndroidDiagnostics(
    val bundle: DiagnosticBundle,
    val tempZipFile: File,
)

object AndroidDiagnosticsExporter {
    private const val MAX_LINES = 300
    private val lock = Any()
    private val logBuffer = ArrayDeque<String>(MAX_LINES)

    fun record(level: String, message: String) {
        val sanitized = DiagnosticRedactor.redact("$level: $message").replace('\r', ' ').replace('\n', ' ')
        synchronized(lock) {
            if (logBuffer.size >= MAX_LINES) {
                logBuffer.removeFirst()
            }
            logBuffer.addLast(sanitized)
        }
    }

    fun snapshotLines(): List<String> = synchronized(lock) { logBuffer.toList() }

    fun clearForTest() {
        synchronized(lock) { logBuffer.clear() }
    }

    fun prepare(
        context: Context,
        mode: GameMode,
        chooserTitle: String = SupportConfig.PUBLIC_APP_NAME,
    ): PreparedAndroidDiagnostics {
        val cacheDiagDir = File(context.cacheDir, "diagnostics")
        val dataPath = context.filesDir.parentFile?.absolutePath ?: context.filesDir.absolutePath
        val datastoreDir = File(context.filesDir, "datastore")
        val savedGamesCount = if (datastoreDir.isDirectory) {
            datastoreDir.listFiles()?.count { it.isFile } ?: 0
        } else {
            0
        }
        val locale = context.resources.configuration.locales.get(0)?.toLanguageTag()
            ?: Locale.getDefault().toLanguageTag()
        val dpiScale = context.resources.displayMetrics.density.toDouble()
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { System.getProperty("os.arch").orEmpty() }
        return prepareForPaths(
            appId = context.packageName,
            appVersion = BuildConfig.VERSION_NAME,
            rulesVersion = BuildConfig.RULES_VERSION,
            contentVersion = BuildConfig.CONTENT_VERSION,
            contentManifestHash = BuildConfig.CONTENT_MANIFEST_HASH,
            osLabel = "Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT} (API ${Build.VERSION.SDK_INT})",
            arch = abi,
            dpiScale = dpiScale,
            locale = locale,
            mode = mode,
            savedGamesCount = savedGamesCount,
            appDataDirs = listOf(dataPath, context.cacheDir.absolutePath, context.filesDir.absolutePath),
            tempDiagDir = cacheDiagDir,
            extraLogs = snapshotLines(),
        )
    }

    fun prepareForPaths(
        appId: String,
        appVersion: String,
        rulesVersion: Int,
        contentVersion: Int,
        contentManifestHash: String,
        osLabel: String,
        arch: String,
        dpiScale: Double,
        locale: String,
        mode: GameMode,
        savedGamesCount: Int,
        appDataDirs: List<String>,
        tempDiagDir: File,
        extraLogs: List<String> = snapshotLines(),
        now: Date = Date(),
    ): PreparedAndroidDiagnostics {
        val utcZone = TimeZone.getTimeZone("UTC")
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utcZone }
        val stampFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = utcZone }

        val env = DiagnosticEnvironment(
            appId = appId,
            appVersion = appVersion,
            build = "r$rulesVersion/c$contentVersion",
            edition = "android",
            rulesVersion = rulesVersion,
            contentVersion = contentVersion,
            contentManifestHash = contentManifestHash,
            os = osLabel,
            arch = arch,
            dpiScale = dpiScale,
            locale = locale,
            generatedUtc = isoFmt.format(now),
        )
        val metrics = DiagnosticVolumeMetrics(
            savedGamesCount = savedGamesCount,
            activeLevel = 1,
            activeGameType = "LOCAL",
            activeMode = mode.name,
            logEntriesCount = extraLogs.size,
            unreadableBackupsCount = 0,
        )
        val rawLog = if (extraLogs.isEmpty()) {
            "No diagnostic log events recorded in this session."
        } else {
            extraLogs.joinToString("\n")
        }
        val bundle = DiagnosticBundleBuilder.build(
            environment = env,
            metrics = metrics,
            rawLogs = listOf("android-session.log" to rawLog),
            stampForFileName = stampFmt.format(now),
            context = RedactionContext(appDataDirs = appDataDirs),
        )
        if (!tempDiagDir.exists()) {
            tempDiagDir.mkdirs()
        }
        val outFile = File(tempDiagDir, bundle.fileName)
        outFile.writeBytes(bundle.zipBytes)
        return PreparedAndroidDiagnostics(bundle = bundle, tempZipFile = outFile)
    }

    fun createShareOrEmailIntent(
        context: Context,
        prepared: PreparedAndroidDiagnostics,
        chooserTitle: String,
    ): Intent {
        val authority = "${context.packageName}.diagnostics.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, prepared.tempZipFile)
        val subject = SupportConfig.diagnosticSubject("Android", BuildConfig.VERSION_NAME)

        val mailSelector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        val hasMailApp = mailSelector.resolveActivity(context.packageManager) != null

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_EMAIL, arrayOf(SupportConfig.SUPPORT_EMAIL))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (hasMailApp) {
                selector = mailSelector
            }
        }
        return Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun discardTemp(prepared: PreparedAndroidDiagnostics?) {
        val file = prepared?.tempZipFile ?: return
        if (file.exists()) {
            file.delete()
        }
    }
}
