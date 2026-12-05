package com.sza.knc.server

import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LeaderboardWire

/**
 * The local administration channel, isolated from the public listener (GAME-LEADERBOARD rule
 * 2.7.4): active rules versions per game type with rollback, the approved rules content hash
 * table, and 90-day season windows. It is a plain in-process API an operator script drives;
 * no public endpoint ever reaches it.
 */
class ServerAdminStore(
    private val seasonAnchorEpochMs: Long = 0L
) {
    private val activeRulesVersions = mutableMapOf(
        GameType.SQUARE_GROWING to mutableSetOf(1),
        GameType.ROUND_FIXED to mutableSetOf(1)
    )
    private val approvedRulesContentHashes = mutableMapOf(
        (1 to 1) to LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
    )

    /** Publishes or rolls back the active rules version set for one game type (rule 2.5). */
    fun setActiveRulesVersions(gameType: GameType, versions: Set<Int>) {
        require(versions.isNotEmpty()) { "the active set is never empty" }
        versions.forEach { require(it >= 1) { "rulesVersion must be >= 1" } }
        activeRulesVersions[gameType] = versions.toMutableSet()
    }

    fun activeRulesVersions(gameType: GameType): Set<Int> =
        activeRulesVersions[gameType]?.toSet() ?: emptySet()

    fun isActive(gameType: GameType, rulesVersion: Int): Boolean =
        rulesVersion in activeRulesVersions(gameType)

    fun approveRulesContentHash(rulesVersion: Int, contentVersion: Int, sha256Hex: String) {
        require(sha256Hex.matches(Regex("^[0-9a-f]{64}$"))) { "rulesContentHash must be 64 lowercase hex characters" }
        approvedRulesContentHashes[rulesVersion to contentVersion] = sha256Hex
    }

    fun isApprovedRulesContentHash(rulesVersion: Int, contentVersion: Int, sha256Hex: String): Boolean =
        approvedRulesContentHashes[rulesVersion to contentVersion] == sha256Hex

    /**
     * 90-day season windows anchored at the configured epoch: entries of one season expire
     * together at the window end (rule 2.7.1).
     */
    fun seasonOf(acceptedAtEpochMs: Long, seasonLengthDays: Int): Season {
        val lengthMs = seasonLengthDays * 24L * 60L * 60L * 1000L
        val offset = acceptedAtEpochMs - seasonAnchorEpochMs
        val window = if (offset < 0) 0 else offset / lengthMs
        val start = seasonAnchorEpochMs + window * lengthMs
        return Season(
            seasonId = "season-" + java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneOffset.UTC)
                .toLocalDate().toString(),
            startEpochMs = start,
            endEpochMs = start + lengthMs
        )
    }

    data class Season(
        val seasonId: String,
        val startEpochMs: Long,
        val endEpochMs: Long
    )
}
