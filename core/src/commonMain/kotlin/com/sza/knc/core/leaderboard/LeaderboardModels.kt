package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameType

/**
 * Wire and policy constants of the GAME-LEADERBOARD contract, carrier `schemaVersion` 1.
 * Every bound here is normative contract text; changing one is a contract version change.
 */
object LeaderboardWire {
    const val SCHEMA_VERSION: Int = 1
    const val MAX_SUBMISSION_BYTES: Int = 262144
    const val MAX_LEVELS: Int = 256
    const val MAX_ACTIONS: Int = 10000
    const val SESSION_TTL_HOURS: Int = 24
    const val SEASON_LENGTH_DAYS: Int = 90
    const val BACKUP_EXPIRY_DAYS: Int = 30
    const val RANK_KEY_SEPARATOR: String = "|"

    /** Approved rules content hash for (rulesVersion 1, contentVersion 1) per contract rule 2.3.5. */
    const val APPROVED_RULES_CONTENT_HASH_V1: String =
        "f06e6819d711de3310e9c0f851dd5178ee35d2796b1c91b837057eb244615d35"

    /** The ranked board configurations per contract rule 2.1.3; every other id is unranked. */
    val RANKED_BOARD_CONFIGURATIONS: Set<String> = setOf(
        "square_growing",
        "round_12x11",
        "round_10x9"
    )

    fun isRankedBoardConfiguration(boardConfiguration: String): Boolean =
        boardConfiguration in RANKED_BOARD_CONFIGURATIONS
}

/** The complete refusal taxonomy of contract rule 2.4; no other code exists at carrier 1. */
enum class LeaderboardRefusalCode(val wireName: String) {
    SCORE_MISMATCH("score_mismatch"),
    ILLEGAL_MOVE("illegal_move"),
    RUN_NOT_ENDED_IN_LOSS("run_not_ended_in_loss"),
    UNAPPROVED_RULES_HASH("unapproved_rules_hash"),
    INACTIVE_RULES_VERSION("inactive_rules_version"),
    INVALID_SESSION("invalid_session"),
    INVALID_BOARD_CONFIGURATION("invalid_board_configuration"),
    PAYLOAD_TOO_LARGE("payload_too_large"),
    RATE_LIMITED("rate_limited"),
    SCHEMA_UNSUPPORTED("schema_unsupported");

    companion object {
        fun fromWireName(name: String): LeaderboardRefusalCode? =
            entries.firstOrNull { it.wireName == name }
    }
}

/** Structured error envelope of contract rule 2.4.1. */
data class LeaderboardErrorEnvelope(
    val schemaVersion: Int,
    val code: LeaderboardRefusalCode,
    val detail: String? = null,
    val activeRulesVersions: List<Int>? = null,
    val updateHint: String? = null
)

/** One action of the ordered per-level move log (contract rule 2.2.5). */
enum class LeaderboardMoveAction(val wireName: String) {
    UP("UP"),
    DOWN("DOWN"),
    LEFT("LEFT"),
    RIGHT("RIGHT"),
    SKIP("SKIP");

    companion object {
        fun fromWireName(name: String): LeaderboardMoveAction? =
            entries.firstOrNull { it.wireName == name }
    }
}

/** One level of the ordered move log: sequential `levelNumber` from 1, the level seed, ordered actions. */
data class LeaderboardLevelMoveLog(
    val levelNumber: Int,
    val seed: Long,
    val actions: List<LeaderboardMoveAction>
)

/** Board identity: the rank key tuple of contract rule 2.1. */
data class LeaderboardRankKeyDto(
    val gameType: GameType,
    val boardConfiguration: String,
    val rulesVersion: Int
) {
    init {
        require(rulesVersion >= 1) { "rulesVersion must be >= 1" }
    }

    fun wireRankKey(): String = listOf(
        gameType.name,
        boardConfiguration,
        rulesVersion.toString()
    ).joinToString(LeaderboardWire.RANK_KEY_SEPARATOR)

    companion object {
        fun fromWireRankKey(wireRankKey: String): LeaderboardRankKeyDto? {
            val parts = wireRankKey.split(LeaderboardWire.RANK_KEY_SEPARATOR)
            if (parts.size != 3) return null
            val gameType = GameType.entries.firstOrNull { it.name == parts[0] } ?: return null
            val rulesVersion = parts[2].toIntOrNull() ?: return null
            return LeaderboardRankKeyDto(gameType, parts[1], rulesVersion)
        }
    }
}

/** The public ranking row of contract rule 2.7.4; raw move logs are never persisted beside it. */
data class LeaderboardEntryDto(
    val entryId: String,
    val score: Int,
    val moves: Int,
    val acceptedAtEpochMs: Long,
    val rankKey: String,
    val pseudonym: String
)

/** `POST /v1/guests` request (contract rule 2.2.3). */
data class LeaderboardGuestRequest(
    val schemaVersion: Int,
    val edition: String
)

/** `POST /v1/guests` response: an opaque server-issued token and a server-assigned pseudonym. */
data class LeaderboardGuestResponse(
    val schemaVersion: Int,
    val guestToken: String,
    val pseudonym: String
)

/** `POST /v1/sessions` request: the ranked-run session handshake. */
data class LeaderboardSessionRequest(
    val schemaVersion: Int,
    val gameType: GameType,
    val boardConfiguration: String,
    val rulesVersion: Int,
    val contentVersion: Int,
    val rulesContentHash: String
)

/** `POST /v1/sessions` response: a single-use, short-lived ranked-run session token. */
data class LeaderboardSessionResponse(
    val schemaVersion: Int,
    val sessionToken: String,
    val ttlHours: Int,
    val singleUse: Boolean,
    val expiresAtEpochMs: Long
)

/** `POST /v1/submissions` payload (contract rule 2.2.5). */
data class LeaderboardSubmissionRequest(
    val schemaVersion: Int,
    val submissionId: String,
    val sessionToken: String,
    val playerToken: String,
    val gameType: GameType,
    val boardConfiguration: String,
    val rulesVersion: Int,
    val contentVersion: Int,
    val rulesContentHash: String,
    val reportedScore: Int,
    val reportedMoves: Int,
    val levels: List<LeaderboardLevelMoveLog>
) {
    init {
        require(submissionId.isNotBlank()) { "submissionId must not be blank" }
        require(sessionToken.isNotBlank()) { "sessionToken must not be blank" }
        require(playerToken.isNotBlank()) { "playerToken must not be blank" }
    }

    fun rankKey(): LeaderboardRankKeyDto = LeaderboardRankKeyDto(
        gameType = gameType,
        boardConfiguration = boardConfiguration,
        rulesVersion = rulesVersion
    )

    fun totalActions(): Int = levels.sumOf { it.actions.size }
}

/** `POST /v1/submissions` response: the accepted entry with idempotency flag, or the refusal envelope. */
data class LeaderboardSubmissionResponse(
    val schemaVersion: Int,
    val accepted: Boolean,
    val entry: LeaderboardEntryDto? = null,
    val created: Boolean = false,
    val errorEnvelope: LeaderboardErrorEnvelope? = null
) {
    init {
        require(accepted || errorEnvelope != null) { "a refusal carries an error envelope" }
        require(!accepted || entry != null) { "an acceptance carries the ranking entry" }
    }
}

/** `GET /v1/boards` response: one page of a season board in the deterministic rank order. */
data class LeaderboardBoardResponse(
    val schemaVersion: Int,
    val rankKey: String,
    val seasonId: String,
    val entries: List<LeaderboardEntryDto>
)

/** `DELETE /v1/guests/me` response (contract rule 2.7.2). */
data class LeaderboardDeleteGuestResponse(
    val schemaVersion: Int,
    val deleted: Boolean,
    val entriesRemoved: Int
)
