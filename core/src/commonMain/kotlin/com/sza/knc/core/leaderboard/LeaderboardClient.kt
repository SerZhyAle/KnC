package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType

/** Per-edition capability flag and service endpoint configuration; disabled by default. */
data class LeaderboardClientConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val edition: String
) {
    val isActive: Boolean get() = enabled && baseUrl.isNotBlank()
}

/** Opaque guest token and server-assigned pseudonym persisted locally per edition. */
data class LeaderboardGuestIdentity(
    val guestToken: String,
    val pseudonym: String
) {
    init {
        require(guestToken.isNotBlank()) { "guestToken must not be blank" }
        require(pseudonym.isNotBlank()) { "pseudonym must not be blank" }
    }
}

/** Local storage boundary for the edition's guest identity. */
interface LeaderboardGuestStorage {
    fun loadGuest(): LeaderboardGuestIdentity?
    fun saveGuest(identity: LeaderboardGuestIdentity)
    fun clearGuest()
}

/** In-memory guest storage for unit tests and ephemeral defaults. */
class MemoryLeaderboardGuestStorage(
    initial: LeaderboardGuestIdentity? = null
) : LeaderboardGuestStorage {
    private var stored: LeaderboardGuestIdentity? = initial

    override fun loadGuest(): LeaderboardGuestIdentity? = stored

    override fun saveGuest(identity: LeaderboardGuestIdentity) {
        stored = identity
    }

    override fun clearGuest() {
        stored = null
    }
}

/** Shared singleton guest storage when no persistent backing store is wired. */
object InMemoryLeaderboardGuestStorage : LeaderboardGuestStorage {
    private var stored: LeaderboardGuestIdentity? = null

    override fun loadGuest(): LeaderboardGuestIdentity? = stored

    override fun saveGuest(identity: LeaderboardGuestIdentity) {
        stored = identity
    }

    override fun clearGuest() {
        stored = null
    }
}

/** HTTP request description passed to the edition-specific transport. */
data class LeaderboardHttpRequest(
    val method: String,
    val pathWithQuery: String,
    val body: String? = null
)

/** HTTP transport response or connectivity failure outcome. */
sealed interface LeaderboardHttpResult {
    data class Response(val statusCode: Int, val body: String) : LeaderboardHttpResult
    data class Unavailable(val reason: String) : LeaderboardHttpResult
}

/** Platform-neutral transport abstraction implemented per edition without external HTTP libraries. */
interface LeaderboardHttpTransport {
    fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit)
}

/** Default transport used when ranking is disabled; never opens a network socket. */
object NoOpLeaderboardHttpTransport : LeaderboardHttpTransport {
    override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
        onResult(LeaderboardHttpResult.Unavailable("leaderboard disabled"))
    }
}

/** Typed outcome returned to client editions for every leaderboard call. */
sealed interface LeaderboardClientOutcome<out T> {
    data class Ok<out T>(val value: T) : LeaderboardClientOutcome<T>
    data class InactiveRulesVersion(val activeRulesVersions: List<Int>, val updateHint: String) :
        LeaderboardClientOutcome<Nothing>
    data class Refused(val envelope: LeaderboardErrorEnvelope) : LeaderboardClientOutcome<Nothing>
    data class Unavailable(val reason: String) : LeaderboardClientOutcome<Nothing>
    data object Disabled : LeaderboardClientOutcome<Nothing>
}

/** UI load status for the native Rankings view on each edition. */
enum class LeaderboardPanelLoadStatus {
    IDLE,
    LOADING,
    READY,
    UNAVAILABLE,
    UPDATE_REQUIRED,
    UNRANKED_BOARD,
    DISABLED
}

/** Submission outcome feedback surfaced to client views after a ranked run ends in loss. */
sealed interface LeaderboardSubmissionFeedback {
    data object None : LeaderboardSubmissionFeedback
    data object Submitting : LeaderboardSubmissionFeedback
    data class Accepted(val entry: LeaderboardEntryDto) : LeaderboardSubmissionFeedback
    data class UpdateRequired(val activeRulesVersions: List<Int>, val updateHint: String) :
        LeaderboardSubmissionFeedback
    data class Unavailable(val reason: String) : LeaderboardSubmissionFeedback
    data class Refused(val code: LeaderboardRefusalCode) : LeaderboardSubmissionFeedback
}

/** Observable state for an edition's Rankings surface, scoped to one rank key. */
data class LeaderboardPanelState(
    val enabled: Boolean = false,
    val gameType: GameType = GameType.SQUARE_GROWING,
    val boardConfiguration: String = "square_growing",
    val rulesVersion: Int = 1,
    val status: LeaderboardPanelLoadStatus = LeaderboardPanelLoadStatus.DISABLED,
    val seasonId: String = "",
    val entries: List<LeaderboardEntryDto> = emptyList(),
    val guestPseudonym: String? = null,
    val updateHint: String? = null,
    val activeRulesVersions: List<Int> = emptyList(),
    val deletionRemovedCount: Int? = null,
    val lastSubmission: LeaderboardSubmissionFeedback = LeaderboardSubmissionFeedback.None
)

/** Converts a [GameDirection] into the wire [LeaderboardMoveAction]. */
fun directionToLeaderboardAction(direction: GameDirection): LeaderboardMoveAction = when (direction) {
    GameDirection.UP -> LeaderboardMoveAction.UP
    GameDirection.DOWN -> LeaderboardMoveAction.DOWN
    GameDirection.LEFT -> LeaderboardMoveAction.LEFT
    GameDirection.RIGHT -> LeaderboardMoveAction.RIGHT
}

/**
 * Shared KMP client for the GAME-LEADERBOARD wire (carrier schemaVersion 1).
 * When [config.isActive] is false, every call resolves immediately with [LeaderboardClientOutcome.Disabled]
 * without invoking [transport].
 */
class LeaderboardClient(
    val config: LeaderboardClientConfig,
    private val guestStorage: LeaderboardGuestStorage,
    private val transport: LeaderboardHttpTransport,
    private val idGenerator: () -> String
) {
    fun cachedGuest(): LeaderboardGuestIdentity? =
        if (!config.isActive) null else guestStorage.loadGuest()

    fun ensureGuest(onComplete: (LeaderboardClientOutcome<LeaderboardGuestIdentity>) -> Unit) {
        if (!config.isActive) {
            onComplete(LeaderboardClientOutcome.Disabled)
            return
        }
        val cached = guestStorage.loadGuest()
        if (cached != null) {
            onComplete(LeaderboardClientOutcome.Ok(cached))
            return
        }
        val body = LeaderboardWireCodec.encodeGuestRequest(
            LeaderboardGuestRequest(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                edition = config.edition
            )
        )
        sendAndDecode(
            request = LeaderboardHttpRequest("POST", "/v1/guests", body),
            decode = LeaderboardWireCodec::decodeGuestResponse
        ) { outcome ->
            when (outcome) {
                is LeaderboardClientOutcome.Ok -> {
                    val identity = LeaderboardGuestIdentity(
                        guestToken = outcome.value.guestToken,
                        pseudonym = outcome.value.pseudonym
                    )
                    guestStorage.saveGuest(identity)
                    onComplete(LeaderboardClientOutcome.Ok(identity))
                }
                is LeaderboardClientOutcome.InactiveRulesVersion -> onComplete(outcome)
                is LeaderboardClientOutcome.Refused -> onComplete(outcome)
                is LeaderboardClientOutcome.Unavailable -> onComplete(outcome)
                LeaderboardClientOutcome.Disabled -> onComplete(LeaderboardClientOutcome.Disabled)
            }
        }
    }

    fun startRankedSession(
        gameType: GameType,
        boardConfiguration: String,
        rulesVersion: Int,
        contentVersion: Int,
        rulesContentHash: String,
        onComplete: (LeaderboardClientOutcome<LeaderboardSessionResponse>) -> Unit
    ) {
        if (!config.isActive) {
            onComplete(LeaderboardClientOutcome.Disabled)
            return
        }
        if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
            onComplete(
                LeaderboardClientOutcome.Refused(
                    LeaderboardErrorEnvelope(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        code = LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION,
                        detail = "custom or non-canonical boards are unranked"
                    )
                )
            )
            return
        }
        val body = LeaderboardWireCodec.encodeSessionRequest(
            LeaderboardSessionRequest(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                gameType = gameType,
                boardConfiguration = boardConfiguration,
                rulesVersion = rulesVersion,
                contentVersion = contentVersion,
                rulesContentHash = rulesContentHash
            )
        )
        sendAndDecode(
            request = LeaderboardHttpRequest("POST", "/v1/sessions", body),
            decode = LeaderboardWireCodec::decodeSessionResponse,
            onComplete = onComplete
        )
    }

    fun submitFinishedRun(
        sessionToken: String,
        moveLog: LeaderboardRunMoveLog,
        rulesVersion: Int,
        contentVersion: Int,
        rulesContentHash: String,
        reportedScore: Int,
        reportedMoves: Int,
        submissionId: String = idGenerator(),
        onComplete: (LeaderboardClientOutcome<LeaderboardSubmissionResponse>) -> Unit
    ) {
        if (!config.isActive) {
            onComplete(LeaderboardClientOutcome.Disabled)
            return
        }
        ensureGuest { guestOutcome ->
            when (guestOutcome) {
                is LeaderboardClientOutcome.Ok -> {
                    val requestPayload = LeaderboardSubmissionRequest(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        submissionId = submissionId,
                        sessionToken = sessionToken,
                        playerToken = guestOutcome.value.guestToken,
                        gameType = moveLog.gameType,
                        boardConfiguration = moveLog.boardConfiguration,
                        rulesVersion = rulesVersion,
                        contentVersion = contentVersion,
                        rulesContentHash = rulesContentHash,
                        reportedScore = reportedScore,
                        reportedMoves = reportedMoves,
                        levels = moveLog.levels
                    )
                    val encoded = LeaderboardWireCodec.encodeSubmissionRequest(requestPayload)
                    if (encoded.encodeToByteArray().size > LeaderboardWire.MAX_SUBMISSION_BYTES) {
                        onComplete(
                            LeaderboardClientOutcome.Refused(
                                LeaderboardErrorEnvelope(
                                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                                    code = LeaderboardRefusalCode.PAYLOAD_TOO_LARGE,
                                    detail = "submission exceeds maximum payload size"
                                )
                            )
                        )
                        return@ensureGuest
                    }
                    sendAndDecode(
                        request = LeaderboardHttpRequest("POST", "/v1/submissions", encoded),
                        decode = LeaderboardWireCodec::decodeSubmissionResponse
                    ) { subOutcome ->
                        if (subOutcome is LeaderboardClientOutcome.Ok && !subOutcome.value.accepted) {
                            val envelope = subOutcome.value.errorEnvelope
                            if (envelope != null) {
                                onComplete(mapEnvelopeOutcome(envelope))
                            } else {
                                onComplete(LeaderboardClientOutcome.Unavailable("missing refusal envelope"))
                            }
                        } else {
                            onComplete(subOutcome)
                        }
                    }
                }
                is LeaderboardClientOutcome.InactiveRulesVersion -> onComplete(guestOutcome)
                is LeaderboardClientOutcome.Refused -> onComplete(guestOutcome)
                is LeaderboardClientOutcome.Unavailable -> onComplete(guestOutcome)
                LeaderboardClientOutcome.Disabled -> onComplete(LeaderboardClientOutcome.Disabled)
            }
        }
    }

    fun fetchBoard(
        gameType: GameType,
        boardConfiguration: String,
        rulesVersion: Int,
        offset: Int = 0,
        onComplete: (LeaderboardClientOutcome<LeaderboardBoardResponse>) -> Unit
    ) {
        if (!config.isActive) {
            onComplete(LeaderboardClientOutcome.Disabled)
            return
        }
        if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
            onComplete(
                LeaderboardClientOutcome.Refused(
                    LeaderboardErrorEnvelope(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        code = LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION,
                        detail = "custom or non-canonical boards are unranked"
                    )
                )
            )
            return
        }
        val query = buildString {
            append("/v1/boards?gameType=").append(urlEncodeComponent(gameType.name))
            append("&boardConfiguration=").append(urlEncodeComponent(boardConfiguration))
            append("&rulesVersion=").append(rulesVersion)
            append("&offset=").append(offset.coerceAtLeast(0))
        }
        sendAndDecode(
            request = LeaderboardHttpRequest("GET", query, null),
            decode = LeaderboardWireCodec::decodeBoardResponse,
            onComplete = onComplete
        )
    }

    fun deleteMyData(onComplete: (LeaderboardClientOutcome<LeaderboardDeleteGuestResponse>) -> Unit) {
        if (!config.isActive) {
            onComplete(LeaderboardClientOutcome.Disabled)
            return
        }
        val cached = guestStorage.loadGuest()
        if (cached == null) {
            onComplete(
                LeaderboardClientOutcome.Ok(
                    LeaderboardDeleteGuestResponse(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        deleted = true,
                        entriesRemoved = 0
                    )
                )
            )
            return
        }
        val body = LeaderboardWireCodec.encodeGuestDeletion(cached.guestToken)
        sendAndDecode(
            request = LeaderboardHttpRequest("DELETE", "/v1/guests/me", body),
            decode = LeaderboardWireCodec::decodeGuestDeletionResponse
        ) { outcome ->
            if (outcome is LeaderboardClientOutcome.Ok) {
                guestStorage.clearGuest()
            }
            onComplete(outcome)
        }
    }

    private fun <T> sendAndDecode(
        request: LeaderboardHttpRequest,
        decode: (LbJson) -> LeaderboardWireCodec.DecodeOutcome<T>,
        onComplete: (LeaderboardClientOutcome<T>) -> Unit
    ) {
        transport.send(request) { httpResult ->
            when (httpResult) {
                is LeaderboardHttpResult.Unavailable ->
                    onComplete(LeaderboardClientOutcome.Unavailable(httpResult.reason))
                is LeaderboardHttpResult.Response ->
                    onComplete(parseHttpResponse(httpResult, decode))
            }
        }
    }

    private fun <T> parseHttpResponse(
        response: LeaderboardHttpResult.Response,
        decode: (LbJson) -> LeaderboardWireCodec.DecodeOutcome<T>
    ): LeaderboardClientOutcome<T> {
        val parsed = try {
            LbJsonParser.parse(response.body)
        } catch (exception: Exception) {
            return LeaderboardClientOutcome.Unavailable(exception.message ?: "invalid JSON response")
        }
        if (response.statusCode in 200..299) {
            return try {
                when (val decoded = decode(parsed)) {
                    is LeaderboardWireCodec.DecodeOutcome.Decoded ->
                        LeaderboardClientOutcome.Ok(decoded.value)
                    is LeaderboardWireCodec.DecodeOutcome.Refused ->
                        mapEnvelopeOutcome(decoded.envelope)
                }
            } catch (exception: Exception) {
                LeaderboardClientOutcome.Unavailable(exception.message ?: "invalid response payload")
            }
        }
        val envelope = try {
            LeaderboardWireCodec.decodeErrorEnvelope(parsed)
        } catch (_: Exception) {
            null
        }
        return if (envelope != null) {
            mapEnvelopeOutcome(envelope)
        } else {
            LeaderboardClientOutcome.Unavailable("HTTP ${response.statusCode}")
        }
    }

    private fun mapEnvelopeOutcome(envelope: LeaderboardErrorEnvelope): LeaderboardClientOutcome<Nothing> =
        when (envelope.code) {
            LeaderboardRefusalCode.INACTIVE_RULES_VERSION ->
                LeaderboardClientOutcome.InactiveRulesVersion(
                    activeRulesVersions = envelope.activeRulesVersions.orEmpty(),
                    updateHint = envelope.updateHint ?: envelope.detail.orEmpty()
                )
            else -> LeaderboardClientOutcome.Refused(envelope)
        }

    private fun urlEncodeComponent(value: String): String {
        val sb = StringBuilder(value.length)
        for (byte in value.encodeToByteArray()) {
            val code = byte.toInt() and 0xFF
            val ch = code.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                sb.append(ch)
            } else {
                sb.append('%')
                val hex = "0123456789ABCDEF"
                sb.append(hex[(code ushr 4) and 0xF])
                sb.append(hex[code and 0xF])
            }
        }
        return sb.toString()
    }
}

/**
 * Tracks one active game run for ranked submission:
 * - Only fresh level-1 runs started while online obtain a single-use `sessionToken`.
 * - Restored saves and offline starts remain local with zero upload queue (Q-RNK-04).
 * - Voluntary level restarts invalidate ranked eligibility.
 */
class LeaderboardRunTracker(
    private val client: LeaderboardClient,
    private val rulesVersion: Int,
    private val contentVersion: Int,
    private val rulesContentHash: String,
    private val onFeedback: (LeaderboardSubmissionFeedback) -> Unit = {}
) {
    private data class PendingSubmission(
        val moveLog: LeaderboardRunMoveLog,
        val reportedScore: Int,
        val reportedMoves: Int
    )

    private var activeRunId: Long = 0L
    private var sessionToken: String? = null
    private var sessionInFlight: Boolean = false
    private var recorder: LeaderboardMoveLogRecorder? = null
    private var pendingSubmission: PendingSubmission? = null

    fun onRunStarted(levelState: GameLevelState, customBoard: Boolean) {
        activeRunId += 1L
        val runId = activeRunId
        sessionToken = null
        sessionInFlight = false
        recorder = null
        pendingSubmission = null

        val boardConfiguration = levelState.config.boardConfigurationId()
        if (!client.config.isActive ||
            customBoard ||
            levelState.config.levelNumber != 1 ||
            !LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)
        ) {
            return
        }

        val moveRecorder = LeaderboardMoveLogRecorder(
            gameType = levelState.config.gameType,
            boardConfiguration = boardConfiguration
        )
        moveRecorder.startLevel(levelState.config.levelNumber, levelState.config.seed)
        recorder = moveRecorder
        sessionInFlight = true

        client.startRankedSession(
            gameType = levelState.config.gameType,
            boardConfiguration = boardConfiguration,
            rulesVersion = rulesVersion,
            contentVersion = contentVersion,
            rulesContentHash = rulesContentHash
        ) { outcome ->
            if (runId != activeRunId) return@startRankedSession
            sessionInFlight = false
            when (outcome) {
                is LeaderboardClientOutcome.Ok -> {
                    sessionToken = outcome.value.sessionToken
                    val pending = pendingSubmission
                    if (pending != null) {
                        pendingSubmission = null
                        submitWithSession(runId, outcome.value.sessionToken, pending)
                    }
                }
                is LeaderboardClientOutcome.InactiveRulesVersion -> {
                    recorder = null
                    pendingSubmission = null
                    onFeedback(
                        LeaderboardSubmissionFeedback.UpdateRequired(
                            activeRulesVersions = outcome.activeRulesVersions,
                            updateHint = outcome.updateHint
                        )
                    )
                }
                is LeaderboardClientOutcome.Refused -> {
                    recorder = null
                    pendingSubmission = null
                    onFeedback(LeaderboardSubmissionFeedback.Refused(outcome.envelope.code))
                }
                is LeaderboardClientOutcome.Unavailable -> {
                    // Offline/unavailable start stays local with zero queued upload.
                    recorder = null
                    pendingSubmission = null
                }
                LeaderboardClientOutcome.Disabled -> {
                    recorder = null
                    pendingSubmission = null
                }
            }
        }
    }

    fun onRestoredRun() {
        activeRunId += 1L
        sessionToken = null
        sessionInFlight = false
        recorder = null
        pendingSubmission = null
    }

    fun onAction(action: LeaderboardMoveAction) {
        recorder?.record(action)
    }

    fun onLevelAdvanced(nextLevelState: GameLevelState) {
        val currentRecorder = recorder ?: return
        if (nextLevelState.config.levelNumber != currentRecorder.currentLevelNumber() + 1) {
            onRunInvalidated()
            return
        }
        currentRecorder.startLevel(nextLevelState.config.levelNumber, nextLevelState.config.seed)
    }

    fun onRunInvalidated() {
        activeRunId += 1L
        sessionToken = null
        sessionInFlight = false
        recorder = null
        pendingSubmission = null
    }

    fun onRunEndedInLoss(finalState: GameLevelState) {
        if (finalState.status != GameStatus.GAME_OVER) return
        val currentRecorder = recorder ?: return
        recorder = null
        val moveLog = currentRecorder.build()
        val pending = PendingSubmission(
            moveLog = moveLog,
            reportedScore = finalState.stats.score,
            reportedMoves = moveLog.totalActions()
        )
        val token = sessionToken
        if (token != null) {
            sessionToken = null
            submitWithSession(activeRunId, token, pending)
        } else if (sessionInFlight) {
            pendingSubmission = pending
        }
    }

    private fun submitWithSession(runId: Long, token: String, pending: PendingSubmission) {
        onFeedback(LeaderboardSubmissionFeedback.Submitting)
        client.submitFinishedRun(
            sessionToken = token,
            moveLog = pending.moveLog,
            rulesVersion = rulesVersion,
            contentVersion = contentVersion,
            rulesContentHash = rulesContentHash,
            reportedScore = pending.reportedScore,
            reportedMoves = pending.reportedMoves
        ) { outcome ->
            if (runId != activeRunId) return@submitFinishedRun
            when (outcome) {
                is LeaderboardClientOutcome.Ok -> {
                    val entry = outcome.value.entry
                    if (outcome.value.accepted && entry != null) {
                        onFeedback(LeaderboardSubmissionFeedback.Accepted(entry))
                    } else {
                        val code = outcome.value.errorEnvelope?.code ?: LeaderboardRefusalCode.SCHEMA_UNSUPPORTED
                        onFeedback(LeaderboardSubmissionFeedback.Refused(code))
                    }
                }
                is LeaderboardClientOutcome.InactiveRulesVersion ->
                    onFeedback(
                        LeaderboardSubmissionFeedback.UpdateRequired(
                            activeRulesVersions = outcome.activeRulesVersions,
                            updateHint = outcome.updateHint
                        )
                    )
                is LeaderboardClientOutcome.Unavailable ->
                    onFeedback(LeaderboardSubmissionFeedback.Unavailable(outcome.reason))
                is LeaderboardClientOutcome.Refused ->
                    onFeedback(LeaderboardSubmissionFeedback.Refused(outcome.envelope.code))
                LeaderboardClientOutcome.Disabled -> Unit
            }
        }
    }
}
