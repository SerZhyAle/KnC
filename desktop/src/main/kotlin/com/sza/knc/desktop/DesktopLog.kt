package com.sza.knc.desktop

import com.sza.knc.core.diagnostics.DiagnosticRedactor

/** The single logging point of the desktop client; warnings go to standard error and a bounded redacted buffer. */
object DesktopLog {
    private const val MAX_LINES = 500
    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)

    fun warn(message: String, error: Throwable? = null) {
        val cause = error?.let { " (${it.javaClass.simpleName}: ${it.message})" }.orEmpty()
        val line = "KnC desktop warning: $message$cause"
        record(line)
        System.err.println(line)
    }

    fun record(message: String) {
        val sanitized = DiagnosticRedactor.redact(message).replace('\r', ' ').replace('\n', ' ')
        synchronized(lock) {
            if (buffer.size >= MAX_LINES) {
                buffer.removeFirst()
            }
            buffer.addLast(sanitized)
        }
    }

    fun snapshotLines(): List<String> = synchronized(lock) { buffer.toList() }

    fun clearForTest() {
        synchronized(lock) { buffer.clear() }
    }
}
