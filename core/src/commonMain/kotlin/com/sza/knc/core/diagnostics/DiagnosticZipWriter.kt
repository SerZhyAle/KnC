package com.sza.knc.core.diagnostics

/**
 * Pure Kotlin Multiplatform stored-entry ZIP writer (IEEE 802.3 CRC-32) and bundle assembler
 * conforming to DIAGNOSTIC-REPORT 0.16 across JVM, Android and JS.
 */
object DiagnosticZipWriter {
    private val CRC_TABLE: IntArray = IntArray(256) { n ->
        var c = n
        repeat(8) {
            c = if ((c and 1) != 0) {
                (c ushr 1) xor 0xEDB88320.toInt()
            } else {
                c ushr 1
            }
        }
        c
    }

    fun writeZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val localChunks = ArrayList<ByteArray>(entries.size)
        val centralChunks = ArrayList<ByteArray>(entries.size)
        var offset = 0

        for ((rawName, data) in entries) {
            val nameBytes = rawName.encodeToByteArray()
            val crc = crc32(data)
            val size = data.size

            val local = ByteArray(30 + nameBytes.size + size)
            putIntLE(local, 0, 0x04034B50)
            putShortLE(local, 4, 20)
            putShortLE(local, 6, 0x0800) // UTF-8 filename flag
            putShortLE(local, 8, 0)      // STORE
            putShortLE(local, 10, 0)
            putShortLE(local, 12, 0)
            putIntLE(local, 14, crc)
            putIntLE(local, 18, size)
            putIntLE(local, 22, size)
            putShortLE(local, 26, nameBytes.size)
            putShortLE(local, 28, 0)
            nameBytes.copyInto(local, 30)
            data.copyInto(local, 30 + nameBytes.size)
            localChunks.add(local)

            val central = ByteArray(46 + nameBytes.size)
            putIntLE(central, 0, 0x02014B50)
            putShortLE(central, 4, 20)
            putShortLE(central, 6, 20)
            putShortLE(central, 8, 0x0800)
            putShortLE(central, 10, 0)
            putShortLE(central, 12, 0)
            putShortLE(central, 14, 0)
            putIntLE(central, 16, crc)
            putIntLE(central, 20, size)
            putIntLE(central, 24, size)
            putShortLE(central, 28, nameBytes.size)
            putShortLE(central, 30, 0)
            putShortLE(central, 32, 0)
            putShortLE(central, 34, 0)
            putShortLE(central, 36, 0)
            putIntLE(central, 38, 0)
            putIntLE(central, 42, offset)
            nameBytes.copyInto(central, 46)
            centralChunks.add(central)

            offset += local.size
        }

        val centralDirSize = centralChunks.sumOf { it.size }
        val eocd = ByteArray(22)
        putIntLE(eocd, 0, 0x06054B50)
        putShortLE(eocd, 4, 0)
        putShortLE(eocd, 6, 0)
        putShortLE(eocd, 8, entries.size)
        putShortLE(eocd, 10, entries.size)
        putIntLE(eocd, 12, centralDirSize)
        putIntLE(eocd, 16, offset)
        putShortLE(eocd, 20, 0)

        val totalSize = offset + centralDirSize + eocd.size
        val result = ByteArray(totalSize)
        var pos = 0
        for (chunk in localChunks) {
            chunk.copyInto(result, pos)
            pos += chunk.size
        }
        for (chunk in centralChunks) {
            chunk.copyInto(result, pos)
            pos += chunk.size
        }
        eocd.copyInto(result, pos)
        return result
    }

    private fun crc32(data: ByteArray): Int {
        var crc = -1
        for (b in data) {
            val idx = (crc xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc ushr 8) xor CRC_TABLE[idx]
        }
        return crc.inv()
    }

    private fun putShortLE(buf: ByteArray, pos: Int, value: Int) {
        buf[pos] = (value and 0xFF).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putIntLE(buf: ByteArray, pos: Int, value: Int) {
        buf[pos] = (value and 0xFF).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[pos + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[pos + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}

object DiagnosticBundleBuilder {
    const val DEFAULT_MAIL_CEILING_BYTES: Int = 5 * 1024 * 1024
    const val DEFAULT_ARCHIVE_BUDGET_BYTES: Int = 4 * 1024 * 1024

    fun build(
        environment: DiagnosticEnvironment,
        metrics: DiagnosticVolumeMetrics,
        rawLogs: List<Pair<String, String>>,
        stampForFileName: String,
        context: RedactionContext = RedactionContext(),
        mailCeilingBytes: Int = DEFAULT_MAIL_CEILING_BYTES,
        archiveBudgetBytes: Int = DEFAULT_ARCHIVE_BUDGET_BYTES,
    ): DiagnosticBundle {
        // Redact serialized outputs themselves (SUPPORT_AND_FEEDBACK s3).
        val environmentTxt = DiagnosticRedactor.redact(renderEnvironmentTxt(environment, metrics), context)
        val envelopeJson = DiagnosticRedactor.redact(renderEnvelopeJson(environment, metrics), context)

        val envBytes = environmentTxt.encodeToByteArray()
        val envelopeBytes = envelopeJson.encodeToByteArray()

        val zipEntries = mutableListOf<Pair<String, ByteArray>>(
            "environment.txt" to envBytes,
            "diagnostic-envelope.json" to envelopeBytes,
        )
        val summaries = mutableListOf(
            DiagnosticEntrySummary(name = "environment.txt", byteSize = envBytes.size),
            DiagnosticEntrySummary(name = "diagnostic-envelope.json", byteSize = envelopeBytes.size),
        )

        var usedBytes = envBytes.size + envelopeBytes.size
        val previewSections = mutableListOf(environmentTxt.trimEnd())

        for ((entryName, rawLogText) in rawLogs) {
            val safeName = sanitizeEntryName(entryName)
            val compacted = DiagnosticRedactor.compactOrOmitLog(
                rawText = rawLogText,
                context = context,
                forArchive = true,
            )
            var finalText = compacted.text
            var finalBytes = finalText.encodeToByteArray()
            var omitted = compacted.omitted
            var truncated = compacted.truncated
            var note = compacted.note

            if (usedBytes + finalBytes.size > archiveBudgetBytes) {
                val sourceBytes = rawLogText.encodeToByteArray().size
                finalText = "[Diag] LOG OMITTED | reason=archive_cap | source_bytes=$sourceBytes"
                finalBytes = finalText.encodeToByteArray()
                omitted = true
                truncated = false
                note = "omitted (archive_cap)"
            }

            usedBytes += finalBytes.size
            zipEntries += safeName to finalBytes
            summaries += DiagnosticEntrySummary(
                name = safeName,
                byteSize = finalBytes.size,
                truncated = truncated,
                omitted = omitted,
                note = note,
            )

            val tailLines = finalText.trimEnd().lines().takeLast(20).joinToString("\n")
            if (tailLines.isNotBlank()) {
                previewSections += "--- $safeName ---\n$tailLines"
            }
        }

        val zipBytes = DiagnosticZipWriter.writeZip(zipEntries)
        val safeStamp = stampForFileName.replace(Regex("[^0-9A-Za-z_-]"), "")
            .ifBlank { "00000000-000000" }
        val fileName = "KnC-logs-${environment.appVersion}-$safeStamp.zip"

        return DiagnosticBundle(
            fileName = fileName,
            zipBytes = zipBytes,
            envelopeJson = envelopeJson,
            environmentTxt = environmentTxt,
            entries = summaries,
            previewText = previewSections.joinToString("\n\n"),
            totalBytes = zipBytes.size,
            exceedsMailCeiling = zipBytes.size > mailCeilingBytes,
            mailCeilingBytes = mailCeilingBytes,
        )
    }

    private fun sanitizeEntryName(rawName: String): String {
        val cleaned = rawName.replace('\\', '/').trimStart('/').substringAfterLast('/')
        return cleaned.ifBlank { "session.log" }
    }
}
