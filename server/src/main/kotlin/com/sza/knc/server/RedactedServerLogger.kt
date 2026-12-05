package com.sza.knc.server

/**
 * Redacted operational logging of the leaderboard service (GAME-LEADERBOARD rule 2.7.4): entries
 * carry only short hashed session and guest prefixes, never raw tokens, never move logs. The
 * default sink is java.util.logging; tests and quiet deployments use [NOOP].
 */
interface RedactedServerLogger {
    fun logEvent(event: String, tokenPrefix: String?)

    companion object {
        val NOOP: RedactedServerLogger = object : RedactedServerLogger {
            override fun logEvent(event: String, tokenPrefix: String?) = Unit
        }
    }
}

/** Production logger: one line per event with the short hashed prefix only. */
class JulRedactedServerLogger : RedactedServerLogger {
    private val sink = java.util.logging.Logger.getLogger("com.sza.knc.server")

    override fun logEvent(event: String, tokenPrefix: String?) {
        val prefix = tokenPrefix?.takeIf { it.isNotBlank() } ?: "anonymous"
        sink.info { "leaderboard $event guest=$prefix" }
    }
}
