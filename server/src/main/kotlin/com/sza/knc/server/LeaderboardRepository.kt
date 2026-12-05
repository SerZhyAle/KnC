package com.sza.knc.server

import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LeaderboardBoardResponse
import com.sza.knc.core.leaderboard.LeaderboardEntryDto
import com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope
import com.sza.knc.core.leaderboard.LeaderboardGuestResponse
import com.sza.knc.core.leaderboard.LeaderboardRefusalCode
import com.sza.knc.core.leaderboard.LeaderboardRunReplayer
import com.sza.knc.core.leaderboard.LeaderboardSessionRequest
import com.sza.knc.core.leaderboard.LeaderboardSessionResponse
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse
import com.sza.knc.core.leaderboard.LeaderboardWire

/**
 * Entry storage of the leaderboard: ranked entries per rank key and season, idempotent
 * `submissionId` handling, immediate discard of the raw move log after replay verification, and
 * 90-day season expiry (GAME-LEADERBOARD rules 2.4, 2.7). The raw move log never reaches this
 * repository: it lives in the request object only and is not part of the stored row.
 */
class LeaderboardRepository(
    private val config: ServerConfig,
    private val timeSource: TimeSource,
    private val adminStore: ServerAdminStore
) {
    data class RankedEntry(
        val entryId: String,
        val score: Int,
        val moves: Int,
        val acceptedAtEpochMs: Long,
        val rankKey: String,
        val guestHash: String,
        val pseudonym: String,
        val seasonId: String,
        val expiresAtEpochMs: Long
    ) {
        fun toDto(): LeaderboardEntryDto = LeaderboardEntryDto(
            entryId = entryId,
            score = score,
            moves = moves,
            acceptedAtEpochMs = acceptedAtEpochMs,
            rankKey = rankKey,
            pseudonym = pseudonym
        )
    }

    data class SessionRecord(
        val gameType: GameType,
        val boardConfiguration: String,
        val rulesVersion: Int,
        val issuedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
        var used: Boolean = false
    )

    private val entries = mutableListOf<RankedEntry>()
    private val sessions = mutableMapOf<String, SessionRecord>()
    private val acceptedSubmissionIds = mutableMapOf<String, RankedEntry>()
    private var entrySequence = 0L

    fun storeSession(sessionToken: String, record: SessionRecord) {
        sessions[Sha256.hashOf(sessionToken)] = record
    }

    fun findSession(sessionToken: String): SessionRecord? =
        sessions[Sha256.hashOf(sessionToken)]

    fun isSubmissionAccepted(guestHash: String, submissionId: String): RankedEntry? =
        acceptedSubmissionIds["$guestHash|$submissionId"]

    /** Stores the verified entry; the move log is not a parameter and is never persisted. */
    fun storeEntry(
        guestHash: String,
        submissionId: String,
        score: Int,
        moves: Int,
        rankKey: String,
        pseudonym: String
    ): RankedEntry {
        val now = timeSource.nowEpochMs()
        val season = adminStore.seasonOf(now, config.seasonLengthDays)
        entrySequence += 1
        val entry = RankedEntry(
            entryId = "gle_%06d".format(entrySequence),
            score = score,
            moves = moves,
            acceptedAtEpochMs = now,
            rankKey = rankKey,
            guestHash = guestHash,
            pseudonym = pseudonym,
            seasonId = season.seasonId,
            expiresAtEpochMs = season.endEpochMs
        )
        entries += entry
        acceptedSubmissionIds["$guestHash|$submissionId"] = entry
        return entry
    }

    fun boardPage(rankKey: String, offset: Int, limit: Int): List<LeaderboardEntryDto> {
        sweepExpiredSeasons()
        return entries
            .filter { it.rankKey == rankKey }
            .map { it.toDto() }
            .sortedWith(com.sza.knc.core.leaderboard.LeaderboardRankComparator)
            .drop(offset)
            .take(limit)
    }

    fun removeEntriesOfGuest(guestHash: String): Int {
        sweepExpiredSeasons()
        val removed = entries.filter { it.guestHash == guestHash }
        entries.removeAll(removed.toSet())
        return removed.size
    }

    fun entryCount(): Int = entries.size

    /** Removes entries whose season has ended; returns how many expired. */
    fun sweepExpiredSeasons(): Int {
        val now = timeSource.nowEpochMs()
        val expired = entries.filter { it.expiresAtEpochMs <= now }
        entries.removeAll(expired.toSet())
        return expired.size
    }
}

/**
 * The service behind the public endpoints: it owns the refusal order of the submission flow, the
 * single-use 24 h session handshake, per-token and per-IP rate limits, and the update hint of an
 * inactive rules version. The raw move log is request-scoped here and dropped with the request.
 */
class LeaderboardService(
    private val config: ServerConfig,
    private val timeSource: TimeSource,
    private val tokenIssuer: TokenIssuer,
    private val adminStore: ServerAdminStore,
    private val guestStore: GuestIdentityStore,
    private val repository: LeaderboardRepository,
    private val replayer: LeaderboardRunReplayer = LeaderboardRunReplayer(),
    private val logger: RedactedServerLogger = RedactedServerLogger.NOOP
) {
    sealed interface Outcome<out T> {
        data class Ok<out T>(val value: T) : Outcome<T>
        data class Refused(val envelope: LeaderboardErrorEnvelope) : Outcome<Nothing>
    }

    private val perTokenLimiter = RateLimiter(config.rateWindowSeconds, config.maxSubmissionsPerToken, timeSource)
    private val perIpLimiter = RateLimiter(config.rateWindowSeconds, config.maxSubmissionsPerIp, timeSource)

    fun createGuest(): LeaderboardGuestResponse {
        val issued = guestStore.createGuest()
        logger.logEvent("guest-created", Sha256.logPrefix(issued.guestToken))
        return LeaderboardGuestResponse(
            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
            guestToken = issued.guestToken,
            pseudonym = issued.pseudonym
        )
    }

    fun openSession(request: LeaderboardSessionRequest): Outcome<LeaderboardSessionResponse> {
        if (!LeaderboardWire.isRankedBoardConfiguration(request.boardConfiguration)) {
            return refused(LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION)
        }
        if (!adminStore.isActive(request.gameType, request.rulesVersion)) {
            return refused(
                LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                activeRulesVersions = adminStore.activeRulesVersions(request.gameType)
            )
        }
        if (!adminStore.isApprovedRulesContentHash(request.rulesVersion, request.contentVersion, request.rulesContentHash)) {
            return refused(LeaderboardRefusalCode.UNAPPROVED_RULES_HASH)
        }
        val now = timeSource.nowEpochMs()
        val token = tokenIssuer.sessionToken()
        repository.storeSession(
            token,
            LeaderboardRepository.SessionRecord(
                gameType = request.gameType,
                boardConfiguration = request.boardConfiguration,
                rulesVersion = request.rulesVersion,
                issuedAtEpochMs = now,
                expiresAtEpochMs = now + config.sessionTtlHours * 60L * 60L * 1000L
            )
        )
        return Outcome.Ok(
            LeaderboardSessionResponse(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                sessionToken = token,
                ttlHours = config.sessionTtlHours,
                singleUse = true,
                expiresAtEpochMs = now + config.sessionTtlHours * 60L * 60L * 1000L
            )
        )
    }

    fun submit(request: LeaderboardSubmissionRequest, clientIp: String? = null): Outcome<LeaderboardSubmissionResponse> {
        val guestHash = guestStore.authenticate(request.playerToken)
            ?: return refused(LeaderboardRefusalCode.INVALID_SESSION)
        // Idempotency first: a retried accepted submissionId returns the existing entry even
        // though its single-use session token was consumed by the first delivery (rule 2.4.3).
        repository.isSubmissionAccepted(guestHash, request.submissionId)?.let { existing ->
            return Outcome.Ok(
                LeaderboardSubmissionResponse(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    accepted = true,
                    entry = existing.toDto(),
                    created = false
                )
            )
        }
        if (!perTokenLimiter.allow(request.playerToken)) {
            return refused(LeaderboardRefusalCode.RATE_LIMITED)
        }
        if (clientIp != null && !perIpLimiter.allow(clientIp)) {
            return refused(LeaderboardRefusalCode.RATE_LIMITED)
        }
        if (request.levels.size > config.maxLevels || request.totalActions() > config.maxActions) {
            return refused(LeaderboardRefusalCode.PAYLOAD_TOO_LARGE)
        }
        val session = repository.findSession(request.sessionToken)
            ?: return refused(LeaderboardRefusalCode.INVALID_SESSION)
        if (session.used || session.expiresAtEpochMs <= timeSource.nowEpochMs()) {
            return refused(LeaderboardRefusalCode.INVALID_SESSION)
        }
        if (session.gameType != request.gameType ||
            session.boardConfiguration != request.boardConfiguration ||
            session.rulesVersion != request.rulesVersion
        ) {
            return refused(LeaderboardRefusalCode.INVALID_SESSION)
        }
        if (!LeaderboardWire.isRankedBoardConfiguration(request.boardConfiguration)) {
            return refused(LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION)
        }
        if (!adminStore.isActive(request.gameType, request.rulesVersion)) {
            return refused(
                LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                activeRulesVersions = adminStore.activeRulesVersions(request.gameType)
            )
        }
        if (!adminStore.isApprovedRulesContentHash(request.rulesVersion, request.contentVersion, request.rulesContentHash)) {
            return refused(LeaderboardRefusalCode.UNAPPROVED_RULES_HASH)
        }
        val replay = replayer.replayAndVerify(request)
        when (replay) {
            is LeaderboardRunReplayer.ReplayOutcome.Refused -> {
                logger.logEvent("submission-refused", Sha256.logPrefix(request.playerToken))
                return refused(replay.code, detail = replay.detail)
            }
            is LeaderboardRunReplayer.ReplayOutcome.Accepted -> {
                session.used = true
                val entry = repository.storeEntry(
                    guestHash = guestHash,
                    submissionId = request.submissionId,
                    score = replay.score,
                    moves = replay.moves,
                    rankKey = request.rankKey().wireRankKey(),
                    pseudonym = guestStore.pseudonymOf(guestHash) ?: ""
                )
                logger.logEvent("submission-accepted", Sha256.logPrefix(request.playerToken))
                return Outcome.Ok(
                    LeaderboardSubmissionResponse(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        accepted = true,
                        entry = entry.toDto(),
                        created = true
                    )
                )
            }
        }
    }

    fun boardPage(
        gameType: GameType,
        boardConfiguration: String,
        rulesVersion: Int,
        offset: Int = 0,
        limit: Int = BOARD_PAGE_SIZE
    ): LeaderboardBoardResponse {
        val rankKey = com.sza.knc.core.leaderboard.LeaderboardRankKeyDto(
            gameType, boardConfiguration, rulesVersion
        ).wireRankKey()
        val now = timeSource.nowEpochMs()
        val season = adminStore.seasonOf(now, config.seasonLengthDays)
        return LeaderboardBoardResponse(
            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
            rankKey = rankKey,
            seasonId = season.seasonId,
            entries = repository.boardPage(rankKey, offset, limit)
        )
    }

    fun deleteGuest(playerToken: String): Outcome<Int> {
        val removed = repository.removeEntriesOfGuest(Sha256.hashOf(playerToken))
        if (!guestStore.deleteGuest(playerToken)) {
            return refused(LeaderboardRefusalCode.INVALID_SESSION)
        }
        logger.logEvent("guest-deleted", Sha256.logPrefix(playerToken))
        return Outcome.Ok(removed)
    }

    private fun refused(
        code: LeaderboardRefusalCode,
        detail: String? = null,
        activeRulesVersions: Set<Int>? = null
    ): Outcome.Refused = Outcome.Refused(
        LeaderboardErrorEnvelope(
            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
            code = code,
            detail = detail ?: detailOf(code),
            activeRulesVersions = activeRulesVersions?.sorted()?.toList(),
            updateHint = if (code == LeaderboardRefusalCode.INACTIVE_RULES_VERSION) UPDATE_HINT else null
        )
    )

    private fun detailOf(code: LeaderboardRefusalCode): String = when (code) {
        LeaderboardRefusalCode.SCORE_MISMATCH -> "reported score does not match the authoritative replay"
        LeaderboardRefusalCode.ILLEGAL_MOVE -> "the move log is not a legal deterministic replay"
        LeaderboardRefusalCode.RUN_NOT_ENDED_IN_LOSS -> "a ranked unit is one run ending in GAME_OVER (loss)"
        LeaderboardRefusalCode.UNAPPROVED_RULES_HASH ->
            "the submitted rules content hash is not approved for this rules and content version"
        LeaderboardRefusalCode.INACTIVE_RULES_VERSION -> "the submitted rules version is inactive for this game type"
        LeaderboardRefusalCode.INVALID_SESSION -> "no valid ranked-run session for this submission"
        LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION -> "the board configuration is not a ranked configuration"
        LeaderboardRefusalCode.PAYLOAD_TOO_LARGE ->
            "the submission exceeds a payload bound and is never partially read"
        LeaderboardRefusalCode.RATE_LIMITED -> "too many submissions from this identity in the window"
        LeaderboardRefusalCode.SCHEMA_UNSUPPORTED -> "this schemaVersion is not supported; update the client"
    }

    companion object {
        const val BOARD_PAGE_SIZE = 50
        const val UPDATE_HINT = "update the client to an active rules version"
    }
}

/** Sliding-window rate limiter for the per-IP and per-token submission limits (rule 2.7.4). */
internal class RateLimiter(
    private val windowSeconds: Int,
    private val maxPerKey: Int,
    private val timeSource: TimeSource
) {
    private val hits = mutableMapOf<String, MutableList<Long>>()

    fun allow(key: String): Boolean {
        val now = timeSource.nowEpochMs()
        val windowMs = windowSeconds * 1000L
        val list = hits.getOrPut(key) { mutableListOf() }
        list.removeAll { now - it >= windowMs }
        if (list.size >= maxPerKey) return false
        list += now
        return true
    }
}
