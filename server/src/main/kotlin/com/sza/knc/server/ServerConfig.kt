package com.sza.knc.server

import com.sza.knc.core.leaderboard.LeaderboardWire

/**
 * Leaderboard server configuration. The public listener ships OFF by default behind an explicit
 * operator opt-in (GAME-LEADERBOARD rule 2.7.4); every bound matches the contract constants.
 */
data class ServerConfig(
    val publicListenerEnabled: Boolean = false,
    val publicListenerHost: String = "127.0.0.1",
    val publicListenerPort: Int = 8090,
    val maxSubmissionBytes: Int = LeaderboardWire.MAX_SUBMISSION_BYTES,
    val maxLevels: Int = LeaderboardWire.MAX_LEVELS,
    val maxActions: Int = LeaderboardWire.MAX_ACTIONS,
    val rateWindowSeconds: Int = 60,
    val maxSubmissionsPerToken: Int = 5,
    val maxSubmissionsPerIp: Int = 30,
    val sessionTtlHours: Int = LeaderboardWire.SESSION_TTL_HOURS,
    val seasonLengthDays: Int = LeaderboardWire.SEASON_LENGTH_DAYS,
    val backupExpiryDays: Int = LeaderboardWire.BACKUP_EXPIRY_DAYS
) {
    init {
        require(publicListenerPort in 0..65535) { "publicListenerPort must be a valid port" }
        require(maxSubmissionBytes > 0) { "maxSubmissionBytes must be positive" }
        require(maxLevels > 0) { "maxLevels must be positive" }
        require(maxActions > 0) { "maxActions must be positive" }
        require(rateWindowSeconds > 0) { "rateWindowSeconds must be positive" }
        require(maxSubmissionsPerToken > 0) { "maxSubmissionsPerToken must be positive" }
        require(maxSubmissionsPerIp > 0) { "maxSubmissionsPerIp must be positive" }
        require(sessionTtlHours > 0) { "sessionTtlHours must be positive" }
        require(seasonLengthDays > 0) { "seasonLengthDays must be positive" }
        require(backupExpiryDays > 0) { "backupExpiryDays must be positive" }
    }

    companion object {
        val DEFAULT: ServerConfig = ServerConfig()

        /** The only way the public listener turns on: an explicit operator opt-in, never a default. */
        fun operatorOptIn(base: ServerConfig = DEFAULT, host: String, port: Int): ServerConfig =
            base.copy(publicListenerEnabled = true, publicListenerHost = host, publicListenerPort = port)
    }
}

/** Injectable time source; production uses the system clock, tests pin it. */
fun interface TimeSource {
    fun nowEpochMs(): Long
}

/** Injectable opaque-token issuer; production uses SecureRandom, tests make it deterministic. */
interface TokenIssuer {
    fun guestToken(): String
    fun sessionToken(): String

    companion object {
        const val GUEST_PREFIX: String = "glg_"
        const val SESSION_PREFIX: String = "gls_"
    }
}

/** SHA-256 helper shared by the guest store and the redacted logger. */
internal object Sha256 {
    fun hashOf(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { "%02x".format(it) }

    /** The short hashed prefix structured logs may carry; never a raw token. */
    fun logPrefix(value: String): String = hashOf(value).take(8)
}
