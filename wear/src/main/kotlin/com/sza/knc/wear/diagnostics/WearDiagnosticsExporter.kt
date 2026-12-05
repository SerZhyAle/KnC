package com.sza.knc.wear.diagnostics

import android.content.Context
import android.os.Build
import com.sza.knc.core.diagnostics.DiagnosticBundle
import com.sza.knc.core.diagnostics.DiagnosticBundleBuilder
import com.sza.knc.core.diagnostics.DiagnosticEnvironment
import com.sza.knc.core.diagnostics.DiagnosticVolumeMetrics
import com.sza.knc.core.diagnostics.RedactionContext
import com.sza.knc.wear.BuildConfig
import com.sza.knc.wear.util.WearKncLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PreparedWearDiagnostics(
    val bundle: DiagnosticBundle,
    val tempZipFile: File,
)

object WearDiagnosticsExporter {
    fun prepare(context: Context): PreparedWearDiagnostics {
        val tempDiagDir = File(context.cacheDir, "diagnostics")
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
            osLabel = "Wear OS / Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT} (API ${Build.VERSION.SDK_INT})",
            arch = abi,
            dpiScale = dpiScale,
            locale = locale,
            savedGamesCount = savedGamesCount,
            appDataDirs = listOf(dataPath, context.cacheDir.absolutePath, context.filesDir.absolutePath),
            tempDiagDir = tempDiagDir,
            extraLogs = WearKncLogger.snapshotLines(),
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
        savedGamesCount: Int,
        appDataDirs: List<String>,
        tempDiagDir: File,
        extraLogs: List<String> = WearKncLogger.snapshotLines(),
        now: Date = Date(),
    ): PreparedWearDiagnostics {
        val utcZone = TimeZone.getTimeZone("UTC")
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = utcZone }
        val stampFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = utcZone }

        val env = DiagnosticEnvironment(
            appId = appId,
            appVersion = appVersion,
            build = "r$rulesVersion/c$contentVersion",
            edition = "wear",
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
            activeMode = "CLASSIC",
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
            rawLogs = listOf("wear-session.log" to rawLog),
            stampForFileName = stampFmt.format(now),
            context = RedactionContext(appDataDirs = appDataDirs),
        )
        if (!tempDiagDir.exists()) {
            tempDiagDir.mkdirs()
        }
        val tempFile = File(tempDiagDir, bundle.fileName)
        tempFile.writeBytes(bundle.zipBytes)
        return PreparedWearDiagnostics(bundle = bundle, tempZipFile = tempFile)
    }

    fun saveLocalCopy(prepared: PreparedWearDiagnostics, destinationDir: File): File {
        if (!destinationDir.exists()) {
            destinationDir.mkdirs()
        }
        val target = File(destinationDir, prepared.bundle.fileName)
        prepared.tempZipFile.copyTo(target, overwrite = true)
        return target
    }

    fun discardTemp(prepared: PreparedWearDiagnostics?) {
        val file = prepared?.tempZipFile ?: return
        if (file.exists()) {
            file.delete()
        }
    }
}
