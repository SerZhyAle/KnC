package com.sza.knc.android.diagnostics

import com.sza.knc.core.game.GameMode
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidDiagnosticsExporterTest {
    @Test
    fun preparesRedactedBundleAndCleansTempArchiveOnDiscard() {
        AndroidDiagnosticsExporter.clearForTest()
        val scratch = Files.createTempDirectory("knc-android-diag-test-").toFile()
        try {
            val diagDir = scratch.resolve("diagnostics")
            AndroidDiagnosticsExporter.record(
                "WARN",
                "Failed reading /data/user/0/com.sza.knc/files/datastore/state.pb?token=SecretAndroidTok",
            )
            val prepared = AndroidDiagnosticsExporter.prepareForPaths(
                appId = "com.sza.knc",
                appVersion = "2.61.2040.350",
                rulesVersion = 1,
                contentVersion = 1,
                contentManifestHash = "0".repeat(64),
                osLabel = "Android 15 (API 35)",
                arch = "arm64-v8a",
                dpiScale = 2.0,
                locale = "en-US",
                mode = GameMode.CLASSIC,
                savedGamesCount = 1,
                appDataDirs = listOf("/data/user/0/com.sza.knc"),
                tempDiagDir = diagDir,
            )
            assertTrue(prepared.tempZipFile.isFile)
            ZipFile(prepared.tempZipFile).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                assertEquals(listOf("environment.txt", "diagnostic-envelope.json", "android-session.log"), entries)
                val logText = zip.getInputStream(zip.getEntry("android-session.log")).readBytes().decodeToString()
                assertFalse(logText.contains("SecretAndroidTok"))
                assertFalse(logText.contains("/data/user/0/"))
                assertTrue(logText.contains("<APP_DATA>"))
            }

            AndroidDiagnosticsExporter.discardTemp(prepared)
            assertFalse(prepared.tempZipFile.exists())
        } finally {
            scratch.deleteRecursively()
            AndroidDiagnosticsExporter.clearForTest()
        }
    }
}
