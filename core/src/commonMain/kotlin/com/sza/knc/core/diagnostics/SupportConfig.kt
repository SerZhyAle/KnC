package com.sza.knc.core.diagnostics

/**
 * Single declared support and public-presence constants for KnC (SUPPORT_AND_FEEDBACK s7.4).
 * Public policy and issue tracker links are shown in-app only when PUBLIC_SURFACES_LIVE is true.
 */
object SupportConfig {
    const val PUBLIC_APP_NAME: String = "KnC: Kryvavitsa and the Monster"
    const val SUPPORT_EMAIL: String = "SZA@ukr.net"
    const val ISSUE_TRACKER_URL: String = "https://github.com/SerZhyAle/knc/issues"
    const val PRIVACY_POLICY_URL: String = "https://knc.sza.od.ua/privacy/"
    const val WEB_ORIGIN: String = "https://knc.sza.od.ua"
    const val RESPONSE_EXPECTATION: String = "Best-effort, usually within a few days"
    const val RETENTION_DAYS: Int = 90

    fun diagnosticSubject(edition: String, version: String): String =
        "KnC $edition $version diagnostic report"

    fun mailtoUri(edition: String, version: String, bodyHint: String = ""): String {
        val encodedSubject = encodeUriComponent(diagnosticSubject(edition, version))
        return if (bodyHint.isBlank()) {
            "mailto:$SUPPORT_EMAIL?subject=$encodedSubject"
        } else {
            "mailto:$SUPPORT_EMAIL?subject=$encodedSubject&body=${encodeUriComponent(bodyHint)}"
        }
    }

    private fun encodeUriComponent(value: String): String {
        val sb = StringBuilder(value.length * 2)
        for (byte in value.encodeToByteArray()) {
            val code = byte.toInt() and 0xFF
            val ch = code.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                sb.append(ch)
            } else if (ch == ' ') {
                sb.append("%20")
            } else {
                sb.append('%')
                sb.append(HEX_DIGITS[code ushr 4])
                sb.append(HEX_DIGITS[code and 0x0F])
            }
        }
        return sb.toString()
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"
}
