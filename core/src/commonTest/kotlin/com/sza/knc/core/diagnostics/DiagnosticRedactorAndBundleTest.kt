package com.sza.knc.core.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticRedactorAndBundleTest {
    @Test
    fun redactsCatalogStructuredValueVectors() {
        val jsonInput = """folderParams={"folders":[{"label":"Family","accessPin":"4821","slideshowInterval":15}]}"""
        val jsonOut = DiagnosticRedactor.redact(jsonInput)
        assertTrue(jsonOut.contains("\"accessPin\":\"[REDACTED]\""), jsonOut)
        assertFalse(jsonOut.contains("4821"), jsonOut)

        val queryInput = "lastOpened=https://media.example.test/play?id=17&token=Zk93mQ&lang=en"
        val queryOut = DiagnosticRedactor.redact(queryInput)
        assertTrue(queryOut.contains("token=[REDACTED]"), queryOut)
        assertFalse(queryOut.contains("Zk93mQ"), queryOut)

        val connInput = "source=Host=nas.example.test;Port=22;User=guest;Password=Hq7-pL2x;Timeout=15"
        val connOut = DiagnosticRedactor.redact(connInput)
        assertTrue(connOut.contains("Password=[REDACTED]"), connOut)
        assertFalse(connOut.contains("Hq7-pL2x"), connOut)
    }

    @Test
    fun redactsAlternatePathSpellingsAndAppDataBeforeUser() {
        val context = RedactionContext(
            appDataDirs = listOf("C:\\Users\\Alice Smith\\AppData\\Roaming\\KnC"),
            userHomeDirs = listOf("C:\\Users\\Alice Smith"),
        )
        val input = listOf(
            "native=C:\\Users\\Alice Smith\\AppData\\Roaming\\KnC\\knc-desktop.properties",
            """escaped={"p":"C:\\Users\\Alice Smith\\AppData\\Roaming\\KnC\\knc-desktop.properties"}""",
            "forward=C:/Users/Alice Smith/AppData/Roaming/KnC/knc-desktop.properties",
            "uri=file:///C:/Users/Alice%20Smith/AppData/Roaming/KnC/knc-desktop.properties",
            "android=/data/user/0/com.sza.knc/files/datastore/state.pb",
        ).joinToString("\n")

        val out = DiagnosticRedactor.redact(input, context)
        assertFalse(out.contains("Alice"), out)
        assertFalse(out.contains("/data/user/0/"), out)
        assertTrue(out.lines().all { it.contains("<APP_DATA>") }, out)
    }

    @Test
    fun redactsUrlUserinfoHtmlEscapedQueryXtreamExchangeAndPemKeys() {
        val input = listOf(
            "url1=https://bob:p@ss/1?a#b@stream.example.test/feed",
            "url2=https://cdn.example.test/v?item=1&amp;X-Amz-Signature=deadbeef&amp;api_key=k999",
            "url3=https://panel.example.test/live/alice/s3cr3t/42.ts",
            "ex=deviceToken=dt-9911 pairingCode=842190 certFingerprint=AA:BB:CC exchangeLogin=u1 exchangeServer=https://ex.local",
            "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQCsecret\n-----END PRIVATE KEY-----",
        ).joinToString("\n")

        val out = DiagnosticRedactor.redact(input)
        assertTrue(out.contains("https://[REDACTED]@stream.example.test/feed"), out)
        assertTrue(out.contains("X-Amz-Signature=[REDACTED]"), out)
        assertTrue(out.contains("api_key=[REDACTED]"), out)
        assertTrue(out.contains("/live/[REDACTED]/[REDACTED]/42.ts"), out)
        assertTrue(out.contains("deviceToken=[REDACTED]"), out)
        assertTrue(out.contains("pairingCode=[REDACTED]"), out)
        assertFalse(out.contains("deadbeef"), out)
        assertFalse(out.contains("s3cr3t"), out)
        assertFalse(out.contains("dt-9911"), out)
        assertFalse(out.contains("MIIEvQIBADAN"), out)
    }

    @Test
    fun redactsBeforeTruncationAndEmitsOmissionMarkers() {
        val bigRaw = "x".repeat(300)
        val omitted = DiagnosticRedactor.compactOrOmitLog(
            rawText = bigRaw,
            rawSafetyCapBytes = 100,
        )
        assertTrue(omitted.omitted)
        assertEquals("[Diag] LOG OMITTED | reason=oversized_untrusted | source_bytes=300", omitted.text)

        val secretHead = "token=TopSecret123 " + "a".repeat(200) + " Password=TailSecret99"
        val compacted = DiagnosticRedactor.compactOrOmitLog(
            rawText = secretHead,
            rawSafetyCapBytes = 10_000,
            maxRetainedBytes = 120,
            headBytes = 40,
            tailBytes = 40,
            forArchive = true,
        )
        assertTrue(compacted.truncated)
        assertTrue(compacted.text.contains("[Diag] LOG TRUNCATED | dropped_middle_bytes="), compacted.text)
        assertFalse(compacted.text.contains("TopSecret123"), compacted.text)
        assertFalse(compacted.text.contains("TailSecret99"), compacted.text)
    }

    @Test
    fun buildsValidStoredZipAndRespectsArchiveCap() {
        val env = DiagnosticEnvironment(
            appId = "com.sza.knc",
            appVersion = "26.1204.0350",
            build = "r1/c1",
            edition = "desktop",
            rulesVersion = 1,
            contentVersion = 1,
            contentManifestHash = "0".repeat(64),
            os = "Windows 11",
            arch = "amd64",
            dpiScale = 1.0,
            locale = "en",
            generatedUtc = "2026-12-04T03:50:00Z",
        )
        val metrics = DiagnosticVolumeMetrics(
            savedGamesCount = 1,
            activeLevel = 3,
            activeGameType = "SQUARE_GROWING",
            activeMode = "CLASSIC",
            logEntriesCount = 2,
            unreadableBackupsCount = 0,
        )
        val bundle = DiagnosticBundleBuilder.build(
            environment = env,
            metrics = metrics,
            rawLogs = listOf(
                "session.log" to "Password=secret-pass\nline2",
                "overflow.log" to "y".repeat(400),
            ),
            stampForFileName = "20261204-035000",
            archiveBudgetBytes = 1200,
        )
        assertEquals("KnC-logs-26.1204.0350-20261204-035000.zip", bundle.fileName)
        assertTrue(bundle.zipBytes.size > 4)
        assertEquals(0x50.toByte(), bundle.zipBytes[0])
        assertEquals(0x4B.toByte(), bundle.zipBytes[1])
        assertEquals(0x03.toByte(), bundle.zipBytes[2])
        assertEquals(0x04.toByte(), bundle.zipBytes[3])
        assertTrue(bundle.environmentTxt.contains("schema_version=1"))
        assertTrue(bundle.envelopeJson.contains("\"schemaVersion\": 1"))
        val overflowEntry = bundle.entries.first { it.name == "overflow.log" }
        assertTrue(overflowEntry.omitted)
        assertFalse(bundle.zipBytes.decodeToString().contains("secret-pass"))
    }
}
