package com.sza.knc.wear

import com.sza.knc.wear.diagnostics.WearDiagnosticsExporter
import com.sza.knc.wear.util.WearKncLogger
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearDiagnosticsExporterTest {
    @Test
    fun preparesRedactedWearBundleSavesCopyAndDiscardsTemp() {
        WearKncLogger.clearForTest()
        val scratch = Files.createTempDirectory("knc-wear-diag-test-").toFile()
        try {
            val cacheDiag = scratch.resolve("cache/diagnostics")
            val filesDiag = scratch.resolve("files/diagnostics")
            WearKncLogger.record("W/WearTest", "Path /data/user/0/com.sza.knc/files/prefs Password=WearSecret99")

            val prepared = WearDiagnosticsExporter.prepareForPaths(
                appId = "com.sza.knc",
                appVersion = "2.61.2040.350",
                rulesVersion = 1,
                contentVersion = 1,
                contentManifestHash = "0".repeat(64),
                osLabel = "Wear OS 5",
                arch = "arm64-v8a",
                dpiScale = 2.0,
                locale = "en-US",
                savedGamesCount = 1,
                appDataDirs = listOf("/data/user/0/com.sza.knc"),
                tempDiagDir = cacheDiag,
            )
            assertTrue(prepared.tempZipFile.isFile)
            ZipFile(prepared.tempZipFile).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                assertEquals(listOf("environment.txt", "diagnostic-envelope.json", "wear-session.log"), entries)
                val logText = zip.getInputStream(zip.getEntry("wear-session.log")).readBytes().decodeToString()
                assertFalse(logText.contains("WearSecret99"))
                assertFalse(logText.contains("/data/user/0/"))
                assertTrue(logText.contains("<APP_DATA>"))
            }

            val saved = WearDiagnosticsExporter.saveLocalCopy(prepared, filesDiag)
            assertTrue(saved.isFile)
            WearDiagnosticsExporter.discardTemp(prepared)
            assertFalse(prepared.tempZipFile.exists())
        } finally {
            scratch.deleteRecursively()
            WearKncLogger.clearForTest()
        }
    }
}
