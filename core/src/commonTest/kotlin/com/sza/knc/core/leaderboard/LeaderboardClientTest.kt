package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LeaderboardClientTest {

    private class FakeTransport(
        private val responder: (LeaderboardHttpRequest) -> LeaderboardHttpResult
    ) : LeaderboardHttpTransport {
        val requests = mutableListOf<LeaderboardHttpRequest>()

        override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
            requests += request
            onResult(responder(request))
        }
    }

    private fun playToLoss(
        gameType: GameType = GameType.SQUARE_GROWING,
        seed: Long = 101L,
        roundCompact: Boolean = false
    ): Pair<GameLevelState, GameLevelState> {
        val generator = GameBoardGenerator()
        val engine = GameRulesEngine()
        val initial = generator.createInitialState(
            GameLevelProgression.configFor(
                gameType = gameType,
                levelNumber = 1,
                seed = seed,
                roundCompact = roundCompact
            )
        )
        var current = initial
        var guard = 0
        while (current.status == GameStatus.PLAYING && guard < 200) {
            current = engine.applySkipTurn(current).state
            guard++
        }
        check(current.status == GameStatus.GAME_OVER) { "expected GAME_OVER within 200 skipped turns" }
        return initial to current
    }

    @Test
    fun disabledClientMakesZeroTransportCalls() {
        val storage = MemoryLeaderboardGuestStorage()
        val transport = FakeTransport { error("transport must not be called when disabled") }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = false, baseUrl = "https://example.invalid", edition = "android"),
            guestStorage = storage,
            transport = transport,
            idGenerator = { "sub-1" }
        )

        var guestOutcome: LeaderboardClientOutcome<LeaderboardGuestIdentity>? = null
        client.ensureGuest { guestOutcome = it }
        assertIs<LeaderboardClientOutcome.Disabled>(guestOutcome)

        var boardOutcome: LeaderboardClientOutcome<LeaderboardBoardResponse>? = null
        client.fetchBoard(GameType.SQUARE_GROWING, "square_growing", 1) { boardOutcome = it }
        assertIs<LeaderboardClientOutcome.Disabled>(boardOutcome)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun unrankedBoardRefusedLocallyWithoutNetworkCall() {
        val transport = FakeTransport { error("unranked board must be refused locally") }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "desktop"),
            guestStorage = MemoryLeaderboardGuestStorage(),
            transport = transport,
            idGenerator = { "sub-1" }
        )

        var sessionOutcome: LeaderboardClientOutcome<LeaderboardSessionResponse>? = null
        client.startRankedSession(
            gameType = GameType.SQUARE_GROWING,
            boardConfiguration = "square_custom_9x9",
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
        ) { sessionOutcome = it }

        val refused = assertIs<LeaderboardClientOutcome.Refused>(sessionOutcome)
        assertEquals(LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION, refused.envelope.code)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun onlineStartRecordsActionsAndSubmitsVerifiedRunOnGameOver() {
        val storage = MemoryLeaderboardGuestStorage()
        val feedback = mutableListOf<LeaderboardSubmissionFeedback>()
        val transport = FakeTransport { req ->
            when {
                req.method == "POST" && req.pathWithQuery == "/v1/sessions" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSessionResponse(
                            LeaderboardSessionResponse(1, "sess-1", 24, true, 99999999L)
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/guests" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestResponse(
                            LeaderboardGuestResponse(1, "guest-tok-1", "BraveOwl")
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/submissions" -> {
                    val decoded = LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(req.body!!))
                    val sub = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>>(decoded).value
                    val replay = LeaderboardRunReplayer().replayAndVerify(sub)
                    val accepted = assertIs<LeaderboardRunReplayer.ReplayOutcome.Accepted>(replay)
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSubmissionResponse(
                            LeaderboardSubmissionResponse(
                                schemaVersion = 1,
                                accepted = true,
                                entry = LeaderboardEntryDto(
                                    entryId = "gle_000001",
                                    score = accepted.score,
                                    moves = accepted.moves,
                                    acceptedAtEpochMs = 12345L,
                                    rankKey = sub.rankKey().wireRankKey(),
                                    pseudonym = "BraveOwl"
                                ),
                                created = true
                            )
                        )
                    )
                }
                else -> error("unexpected request: ${req.method} ${req.pathWithQuery}")
            }
        }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "web"),
            guestStorage = storage,
            transport = transport,
            idGenerator = { "sub-1" }
        )
        val tracker = LeaderboardRunTracker(
            client = client,
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
            onFeedback = { feedback += it }
        )

        val generator = GameBoardGenerator()
        val engine = GameRulesEngine()
        var current = generator.createInitialState(
            GameLevelProgression.configFor(GameType.SQUARE_GROWING, levelNumber = 1, seed = 101L)
        )
        tracker.onRunStarted(current, customBoard = false)
        var guard = 0
        while (current.status == GameStatus.PLAYING && guard < 200) {
            val result = engine.applySkipTurn(current)
            if (result.accepted) {
                tracker.onAction(LeaderboardMoveAction.SKIP)
                current = result.state
            }
            guard++
        }
        assertEquals(GameStatus.GAME_OVER, current.status)
        tracker.onRunEndedInLoss(current)

        val acceptedFeedback = assertIs<LeaderboardSubmissionFeedback.Accepted>(feedback.last())
        assertEquals("BraveOwl", acceptedFeedback.entry.pseudonym)
        assertEquals("BraveOwl", storage.loadGuest()?.pseudonym)
        assertEquals(listOf("/v1/sessions", "/v1/guests", "/v1/submissions"), transport.requests.map { it.pathWithQuery })
    }

    @Test
    fun offlineStartRestoredRunAndVoluntaryRestartNeverUpload() {
        val transport = FakeTransport { req ->
            when (req.pathWithQuery) {
                "/v1/sessions" -> LeaderboardHttpResult.Unavailable("offline")
                else -> error("unexpected call: ${req.pathWithQuery}")
            }
        }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "wear"),
            guestStorage = MemoryLeaderboardGuestStorage(),
            transport = transport,
            idGenerator = { "sub-offline" }
        )
        val feedback = mutableListOf<LeaderboardSubmissionFeedback>()
        val tracker = LeaderboardRunTracker(
            client = client,
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
            onFeedback = { feedback += it }
        )

        val (initial, lost) = playToLoss(GameType.ROUND_FIXED, seed = 77L, roundCompact = true)
        // Offline start: session fails, run continues locally and does not submit on loss.
        tracker.onRunStarted(initial, customBoard = false)
        repeat(lost.stats.turns) { tracker.onAction(LeaderboardMoveAction.SKIP) }
        tracker.onRunEndedInLoss(lost)
        assertTrue(feedback.isEmpty())
        assertEquals(1, transport.requests.size)

        // Restored run: zero session/submission calls.
        tracker.onRestoredRun()
        tracker.onAction(directionToLeaderboardAction(GameDirection.UP))
        tracker.onRunEndedInLoss(lost)
        assertEquals(1, transport.requests.size)

        // Voluntary restart invalidates ranked run.
        val onlineTransport = FakeTransport {
            LeaderboardHttpResult.Response(
                200,
                LeaderboardWireCodec.encodeSessionResponse(LeaderboardSessionResponse(1, "s-2", 24, true, 999L))
            )
        }
        val onlineTracker = LeaderboardRunTracker(
            client = LeaderboardClient(
                LeaderboardClientConfig(true, "https://lb.example", "android"),
                MemoryLeaderboardGuestStorage(),
                onlineTransport,
                { "sub-2" }
            ),
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
        )
        onlineTracker.onRunStarted(initial, customBoard = false)
        onlineTracker.onAction(LeaderboardMoveAction.SKIP)
        onlineTracker.onRunInvalidated()
        onlineTracker.onRunEndedInLoss(lost)
        assertEquals(listOf("/v1/sessions"), onlineTransport.requests.map { it.pathWithQuery })
    }

    @Test
    fun inactiveRulesVersionFetchBoardAndDeleteGuestRoundTrip() {
        val storage = MemoryLeaderboardGuestStorage(LeaderboardGuestIdentity("gt-1", "SwiftLynx"))
        var failInactive = true
        val transport = FakeTransport { req ->
            when {
                req.method == "POST" && req.pathWithQuery == "/v1/sessions" && failInactive ->
                    LeaderboardHttpResult.Response(
                        400,
                        LbJsonWriter.write(
                            LeaderboardWireCodec.encodeErrorEnvelope(
                                LeaderboardErrorEnvelope(
                                    schemaVersion = 1,
                                    code = LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                                    detail = "rules version 1 retired",
                                    activeRulesVersions = listOf(2),
                                    updateHint = "Update KnC to rules v2"
                                )
                            )
                        )
                    )
                req.method == "GET" && req.pathWithQuery.startsWith("/v1/boards?") ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeBoardResponse(
                            LeaderboardBoardResponse(
                                schemaVersion = 1,
                                rankKey = "ROUND_FIXED|round_12x11|1",
                                seasonId = "2026-Q4",
                                entries = listOf(
                                    LeaderboardEntryDto("e1", 1200, 14, 100L, "ROUND_FIXED|round_12x11|1", "SwiftLynx")
                                )
                            )
                        )
                    )
                req.method == "DELETE" && req.pathWithQuery == "/v1/guests/me" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestDeletionResponse(
                            LeaderboardDeleteGuestResponse(1, deleted = true, entriesRemoved = 2)
                        )
                    )
                else -> error("unexpected request: ${req.method} ${req.pathWithQuery}")
            }
        }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(true, "https://lb.example", "android"),
            guestStorage = storage,
            transport = transport,
            idGenerator = { "sub-3" }
        )

        var sessionOut: LeaderboardClientOutcome<LeaderboardSessionResponse>? = null
        client.startRankedSession(
            GameType.ROUND_FIXED,
            "round_12x11",
            1,
            1,
            LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
        ) { sessionOut = it }
        val inactive = assertIs<LeaderboardClientOutcome.InactiveRulesVersion>(sessionOut)
        assertEquals(listOf(2), inactive.activeRulesVersions)
        assertEquals("Update KnC to rules v2", inactive.updateHint)

        failInactive = false
        var boardOut: LeaderboardClientOutcome<LeaderboardBoardResponse>? = null
        client.fetchBoard(GameType.ROUND_FIXED, "round_12x11", 1) { boardOut = it }
        val board = assertIs<LeaderboardClientOutcome.Ok<LeaderboardBoardResponse>>(boardOut).value
        assertEquals("2026-Q4", board.seasonId)
        assertEquals(1, board.entries.size)

        var delOut: LeaderboardClientOutcome<LeaderboardDeleteGuestResponse>? = null
        client.deleteMyData { delOut = it }
        val deleted = assertIs<LeaderboardClientOutcome.Ok<LeaderboardDeleteGuestResponse>>(delOut).value
        assertTrue(deleted.deleted)
        assertEquals(2, deleted.entriesRemoved)
        assertNull(storage.loadGuest())
    }
}
