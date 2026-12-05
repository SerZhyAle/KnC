package com.sza.knc.wear.util

import android.util.Log
import com.sza.knc.core.diagnostics.DiagnosticRedactor

/**
 * Single logging abstraction for the Wear client so no other class calls android.util.Log directly.
 */
object WearKncLogger {
    private const val DEFAULT_TAG = "KnCWear"
    private const val MAX_LINES = 200
    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)

    fun d(tag: String = DEFAULT_TAG, message: String) {
        record("D/$tag", message)
        Log.d(tag, message)
    }

    fun w(tag: String = DEFAULT_TAG, message: String, throwable: Throwable? = null) {
        val cause = throwable?.let { " (${it.javaClass.simpleName}: ${it.message})" }.orEmpty()
        record("W/$tag", "$message$cause")
        if (throwable != null) {
            Log.w(tag, message, throwable)
        } else {
            Log.w(tag, message)
        }
    }

    fun e(tag: String = DEFAULT_TAG, message: String, throwable: Throwable? = null) {
        val cause = throwable?.let { " (${it.javaClass.simpleName}: ${it.message})" }.orEmpty()
        record("E/$tag", "$message$cause")
        if (throwable != null) {
            Log.e(tag, message, throwable)
        } else {
            Log.e(tag, message)
        }
    }

    fun record(level: String, message: String) {
        val sanitized = DiagnosticRedactor.redact("$level: $message").replace('\r', ' ').replace('\n', ' ')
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
