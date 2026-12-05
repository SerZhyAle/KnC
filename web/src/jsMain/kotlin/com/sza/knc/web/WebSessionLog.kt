package com.sza.knc.web

import kotlin.js.Date

/** Bounded in-memory log ring for the web session's non-PII diagnostic export. */
class WebSessionLog(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val lines = ArrayDeque<String>()

    fun append(message: String) {
        if (lines.size >= maxEntries) {
            lines.removeFirst()
        }
        val stamp = Date().toISOString()
        lines.addLast("[$stamp] $message")
    }

    fun entries(): List<String> = lines.toList()

    fun count(): Int = lines.size

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 200
    }
}
