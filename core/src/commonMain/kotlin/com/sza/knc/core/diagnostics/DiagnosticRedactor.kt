package com.sza.knc.core.diagnostics

data class RedactionContext(
    val appDataDirs: List<String> = emptyList(),
    val userHomeDirs: List<String> = emptyList(),
    val maxLineLength: Int = 65_536,
)

data class RedactedLogResult(
    val text: String,
    val byteSize: Int,
    val truncated: Boolean,
    val omitted: Boolean,
    val note: String? = null,
)

/**
 * Single authoritative redaction and compaction implementation across all KnC editions
 * (DIAGNOSTIC-REPORT 0.16, SECURITY_AND_PRIVACY s4, SUPPORT_AND_FEEDBACK s3).
 */
object DiagnosticRedactor {
    private const val REDACTED = "[REDACTED]"
    private const val PLACEHOLDER_APP_DATA = "<APP_DATA>"
    private const val PLACEHOLDER_USER = "<USER>"

    private val PEM_PRIVATE_KEY_REGEX = Regex(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----",
    )

    private val JSON_SECRET_REGEX = Regex(
        "\"(accessPin|password|pass|pwd|pin|secret|token|apiKey|api_key|client_secret|refresh_token|auth|salt|deviceToken|pairingCode|certFingerprint|exchangeLogin|exchangeServer)\"\\s*:\\s*\"[^\"]*\"",
        RegexOption.IGNORE_CASE,
    )

    private val QUERY_SECRET_REGEX = Regex(
        "(\\?|&amp;|&)(X-Amz-Signature|X-Amz-Credential|X-Amz-Security-Token|wmsAuthSign|hdnts|hdnea|Policy|Key-Pair-Id|api_key|client_secret|refresh_token|token|password|pass|auth|deviceToken|pairingCode|certFingerprint)=([^&\\s\"'<>#]*)",
        RegexOption.IGNORE_CASE,
    )

    private val KV_SECRET_REGEX = Regex(
        "(?<=^|[\\s;,&\"'=])(Password|Pwd|Secret|Token|ApiKey|api_key|client_secret|refresh_token|accessPin|deviceToken|pairingCode|certFingerprint|exchangeLogin|exchangeServer|salt)=([^;\\r\\n&\\s\"']+)",
        RegexOption.IGNORE_CASE,
    )

    private val AUTH_HEADER_REGEX = Regex(
        "(Authorization\\s*:\\s*(?:Bearer|Basic|Token)\\s+)[^\\r\\n\"']+",
        RegexOption.IGNORE_CASE,
    )

    private val URL_USERINFO_REGEX = Regex(
        "(https?://)([^\\s\"'<>]+)@([A-Za-z0-9.-]+(?::\\d+)?)(?=[/?#\\s\"'<>]|$)",
        RegexOption.IGNORE_CASE,
    )

    private val XTREAM_PATH_REGEX = Regex(
        "/(live|movie|series)/([^/\\s\"']+)/([^/\\s\"']+)/([^/\\s\"']+)",
        RegexOption.IGNORE_CASE,
    )

    // Generic OS profile paths so synthetic or alternate-spelling paths are always stripped.
    // More specific <APP_DATA> patterns run BEFORE <USER> patterns.
    private val GENERIC_APP_DATA_REGEXES = listOf(
        Regex("file:///+[A-Za-z]:/(?:Users|Documents(?:%20| )and(?:%20| )Settings)/[^/\"'\\s,;]+/AppData/(?:Local|LocalLow|Roaming)", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:\\\\\\\\(?:Users|Documents and Settings)\\\\\\\\[^\\\\/\"'\\s,;]+\\\\\\\\AppData\\\\\\\\(?:Local|LocalLow|Roaming)", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:\\\\(?:Users|Documents and Settings)\\\\[^\\\\/\"'\\s,;]+\\\\AppData\\\\(?:Local|LocalLow|Roaming)", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:/(?:Users|Documents and Settings)/[^/\"'\\s,;]+/AppData/(?:Local|LocalLow|Roaming)", RegexOption.IGNORE_CASE),
        Regex("/data/(?:user/\\d+|data)/[A-Za-z0-9._-]+"),
    )

    private val GENERIC_USER_REGEXES = listOf(
        Regex("file:///+[A-Za-z]:/(?:Users|Documents(?:%20| )and(?:%20| )Settings)/[^/\"'\\s,;]+", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:\\\\\\\\(?:Users|Documents and Settings)\\\\\\\\[^\\\\/\"'\\s,;]+", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:\\\\(?:Users|Documents and Settings)\\\\[^\\\\/\"'\\s,;]+", RegexOption.IGNORE_CASE),
        Regex("[A-Za-z]:/(?:Users|Documents and Settings)/[^/\"'\\s,;]+", RegexOption.IGNORE_CASE),
        Regex("/(?:Users|home)/[^/\"'\\s,;]+"),
    )

    fun redact(input: String, context: RedactionContext = RedactionContext()): String {
        if (input.isEmpty()) return input

        // Redact multi-line private key blocks before line-by-line processing.
        val withoutKeys = PEM_PRIVATE_KEY_REGEX.replace(input, REDACTED)

        val explicitAppDataVariants = buildPathVariants(context.appDataDirs)
        val explicitUserVariants = buildPathVariants(context.userHomeDirs)

        val normalized = withoutKeys.replace("\r\n", "\n")
        val lines = normalized.split('\n')
        val out = StringBuilder(normalized.length)
        lines.forEachIndexed { index, rawLine ->
            if (index > 0) out.append('\n')
            if (rawLine.length > context.maxLineLength) {
                val bytes = rawLine.encodeToByteArray().size
                out.append("[Diag] PATH REDACTION TIMEOUT | dropped_line_bytes=").append(bytes)
            } else {
                out.append(redactSingleLine(rawLine, explicitAppDataVariants, explicitUserVariants))
            }
        }
        return out.toString()
    }

    fun compactOrOmitLog(
        rawText: String,
        context: RedactionContext = RedactionContext(),
        rawSafetyCapBytes: Int = 2 * 1024 * 1024,
        maxRetainedBytes: Int = 256 * 1024,
        headBytes: Int = 32 * 1024,
        tailBytes: Int = 192 * 1024,
        forArchive: Boolean = false,
    ): RedactedLogResult {
        val rawBytes = rawText.encodeToByteArray().size
        if (rawBytes > rawSafetyCapBytes) {
            val omittedLine = "[Diag] LOG OMITTED | reason=oversized_untrusted | source_bytes=$rawBytes"
            return RedactedLogResult(
                text = omittedLine,
                byteSize = omittedLine.encodeToByteArray().size,
                truncated = false,
                omitted = true,
                note = "omitted (oversized_untrusted)",
            )
        }

        // Redaction always precedes truncation.
        val redacted = redact(rawText, context)
        val redactedBytes = redacted.encodeToByteArray()
        if (redactedBytes.size <= maxRetainedBytes) {
            return RedactedLogResult(
                text = redacted,
                byteSize = redactedBytes.size,
                truncated = false,
                omitted = false,
            )
        }

        val safeHead = sliceUtf8Prefix(redactedBytes, headBytes)
        val safeTail = sliceUtf8Suffix(redactedBytes, tailBytes)
        val keptHead = safeHead.size
        val keptTail = safeTail.size
        val dropped = (redactedBytes.size - keptHead - keptTail).coerceAtLeast(0)
        val markerVerb = if (forArchive) "LOG TRUNCATED" else "LOG COMPACTED"
        val marker = "\n[Diag] $markerVerb | dropped_middle_bytes=$dropped | kept_head_bytes=$keptHead | kept_tail_bytes=$keptTail\n"
        val combined = buildString {
            if (keptHead > 0) append(safeHead.decodeToString())
            append(marker)
            if (keptTail > 0) append(safeTail.decodeToString())
        }
        return RedactedLogResult(
            text = combined,
            byteSize = combined.encodeToByteArray().size,
            truncated = true,
            omitted = false,
            note = "truncated ($dropped middle bytes dropped)",
        )
    }

    private fun redactSingleLine(
        line: String,
        explicitAppDataVariants: List<String>,
        explicitUserVariants: List<String>,
    ): String {
        var current = line

        // 1. Explicit <APP_DATA> then <USER> path spellings (longest first).
        for (variant in explicitAppDataVariants) {
            current = replaceLiteral(current, variant, PLACEHOLDER_APP_DATA, ignoreCase = isWindowsPathVariant(variant))
        }
        for (regex in GENERIC_APP_DATA_REGEXES) {
            current = regex.replace(current, PLACEHOLDER_APP_DATA)
        }
        for (variant in explicitUserVariants) {
            current = replaceLiteral(current, variant, PLACEHOLDER_USER, ignoreCase = isWindowsPathVariant(variant))
        }
        for (regex in GENERIC_USER_REGEXES) {
            current = regex.replace(current, PLACEHOLDER_USER)
        }

        // 2. Structured JSON secret fields, query parameters, connection strings, auth headers, URL userinfo, Xtream paths.
        current = JSON_SECRET_REGEX.replace(current) { match ->
            "\"${match.groupValues[1]}\":\"$REDACTED\""
        }
        current = QUERY_SECRET_REGEX.replace(current) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}=$REDACTED"
        }
        current = KV_SECRET_REGEX.replace(current) { match ->
            "${match.groupValues[1]}=$REDACTED"
        }
        current = AUTH_HEADER_REGEX.replace(current) { match ->
            "${match.groupValues[1]}$REDACTED"
        }
        current = URL_USERINFO_REGEX.replace(current) { match ->
            "${match.groupValues[1]}$REDACTED@${match.groupValues[3]}"
        }
        current = XTREAM_PATH_REGEX.replace(current) { match ->
            "/${match.groupValues[1]}/$REDACTED/$REDACTED/${match.groupValues[4]}"
        }

        return current
    }

    private fun buildPathVariants(roots: List<String>): List<String> {
        val variants = linkedSetOf<String>()
        for (raw in roots) {
            val trimmed = raw.trim().trimEnd('/', '\\')
            if (trimmed.isEmpty()) continue
            val forward = trimmed.replace('\\', '/')
            val nativeWin = forward.replace('/', '\\')
            val jsonEscaped = nativeWin.replace("\\", "\\\\")
            variants += trimmed
            variants += nativeWin
            variants += jsonEscaped
            variants += forward
            variants += toFileUri(forward)
        }
        return variants.sortedByDescending { it.length }
    }

    private fun toFileUri(forwardPath: String): String {
        val prefix = if (forwardPath.startsWith("/")) "file://" else "file:///"
        val encoded = buildString(forwardPath.length + 16) {
            for (ch in forwardPath) {
                when (ch) {
                    ' ' -> append("%20")
                    '#' -> append("%23")
                    '%' -> append("%25")
                    '?' -> append("%3F")
                    else -> append(ch)
                }
            }
        }
        return prefix + encoded
    }

    private fun isWindowsPathVariant(value: String): Boolean =
        (value.length >= 2 && value[1] == ':') || value.startsWith("file:///", ignoreCase = true)

    private fun replaceLiteral(text: String, target: String, replacement: String, ignoreCase: Boolean): String {
        if (target.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var cursor = 0
        while (cursor < text.length) {
            val idx = text.indexOf(target, startIndex = cursor, ignoreCase = ignoreCase)
            if (idx < 0) {
                sb.append(text, cursor, text.length)
                break
            }
            sb.append(text, cursor, idx)
            sb.append(replacement)
            cursor = idx + target.length
        }
        return sb.toString()
    }

    private fun sliceUtf8Prefix(bytes: ByteArray, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        var end = maxBytes.coerceAtMost(bytes.size)
        while (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
        }
        if (end > 0 && (bytes[end - 1].toInt() and 0x80) != 0) {
            val lead = bytes[end - 1].toInt() and 0xFF
            val expectedLen = when {
                (lead and 0xE0) == 0xC0 -> 2
                (lead and 0xF0) == 0xE0 -> 3
                (lead and 0xF8) == 0xF0 -> 4
                else -> 1
            }
            if (expectedLen > 1) end--
        }
        return bytes.copyOfRange(0, end)
    }

    private fun sliceUtf8Suffix(bytes: ByteArray, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        var start = (bytes.size - maxBytes).coerceAtLeast(0)
        while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) {
            start++
        }
        return bytes.copyOfRange(start, bytes.size)
    }
}
