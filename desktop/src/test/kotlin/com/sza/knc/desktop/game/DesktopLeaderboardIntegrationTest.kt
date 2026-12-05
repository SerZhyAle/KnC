package com.sza.knc.desktop.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LbJsonParser
import com.sza.knc.core.leaderboard.LbJsonWriter
import com.sza.knc.core.leaderboard.LeaderboardBoardResponse
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardClientOutcome
import com.sza.knc.core.leaderboard.LeaderboardDeleteGuestResponse
import com.sza.knc.core.leaderboard.LeaderboardEntryDto
import com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope
import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import com.sza.knc.core.leaderboard.LeaderboardGuestResponse
import com.sza.knc.core.leaderboard.LeaderboardHttpRequest
import com.sza.knc.core.leaderboard.LeaderboardHttpResult
import com.sza.knc.core.leaderboard.LeaderboardHttpTransport
import com.sza.knc.core.leaderboard.LeaderboardRefusalCode
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.LeaderboardSessionResponse
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import com.sza.knc.core.leaderboard.MemoryLeaderboardGuestStorage
import com.sza.knc.desktop.DesktopBuildInfo
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopLeaderboardIntegrationTest {

    private val stamp = BuildStamp(
        appVersion = "26.1204.1500",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    private class FakeTransport(
        var handler: (LeaderboardHttpRequest) -> LeaderboardHttpResult
    ) : LeaderboardHttpTransport {
        val requests = mutableListOf<LeaderboardHttpRequest>()
        override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
            requests += request
            onResult(handler(request))
        }
    }

    @Test
    fun buildFlagDefaultsToFalseAndDisabledMakesZeroCalls() {
        assertFalse(DesktopBuildInfo.LEADERBOARD_ENABLED)
        val transport = FakeTransport { error("transport must not be called") }
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = false, baseUrl = "https://lb.example", edition = "desktop"),
            guestStorage = MemoryLeaderboardGuestStorage(),
            transport = transport,
            idGenerator = { "sub-d0" },
        )
        val tracker = LeaderboardRunTracker(
            client = client,
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
        )
        val session = DesktopGameSession(
            restore = DesktopSessionRestore(snapshot = null, mode = com.sza.knc.core.game.GameMode.CLASSIC, gameType = GameType.SQUARE_GROWING),
            buildStamp = stamp,
            persist = {},
            seedSource = GameSeedSource { 101L },
            leaderboardTracker = tracker,
        )
        session.skipTurn()
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun enabledSessionSubmitsLossHandlesFallbackInactiveHintAndGuestPersistence() {
        val storage = MemoryLeaderboardGuestStorage()
        var mode = "ok"
        val transport = FakeTransport { req ->
            when {
                mode == "unavailable" -> LeaderboardHttpResult.Unavailable("offline")
                mode == "inactive" && req.pathWithQuery.startsWith("/v1/boards?") ->
                    LeaderboardHttpResult.Response(
                        400,
                        LbJsonWriter.write(
                            LeaderboardWireCodec.encodeErrorEnvelope(
                                LeaderboardErrorEnvelope(
                                    schemaVersion = 1,
                                    code = LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                                    activeRulesVersions = listOf(2),
                                    updateHint = "Update Desktop KnC",
                                )
                            )
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/sessions" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSessionResponse(
                            LeaderboardSessionResponse(1, "sess-d1", 24, true, 999999L)
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/guests" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestResponse(
                            LeaderboardGuestResponse(1, "guest-d1", "SteadyBear")
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/submissions" -> {
                    val decoded = LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(req.body!!))
                    val sub = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>>(decoded).value
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSubmissionResponse(
                            LeaderboardSubmissionResponse(
                                schemaVersion = 1,
                                accepted = true,
                                entry = LeaderboardEntryDto(
                                    entryId = "gle_d1",
                                    score = sub.reportedScore,
                                    moves = sub.reportedMoves,
                                    acceptedAtEpochMs = 4000L,
                                    rankKey = sub.rankKey().wireRankKey(),
                                    pseudonym = "SteadyBear",
                                ),
                                created = true,
                            )
                        )
                    )
                }
                req.method == "GET" && req.pathWithQuery.startsWith("/v1/boards?") ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeBoardResponse(
                            LeaderboardBoardResponse(1, "SQUARE_GROWING|square_growing|1", "2026-Q4", emptyList())
                        )
                    )
                req.method == "DELETE" && req.pathWithQuery == "/v1/guests/me" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestDeletionResponse(
                            LeaderboardDeleteGuestResponse(1, deleted = true, entriesRemoved = 2)
                        )
                    )
                else -> error("unexpected ${req.method} ${req.pathWithQuery}")
            }
        }
        val feedback = mutableListOf<LeaderboardSubmissionFeedback>()
        val client = LeaderboardClient(
            config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "desktop"),
            guestStorage = storage,
            transport = transport,
            idGenerator = { "sub-d1" },
        )
        val tracker = LeaderboardRunTracker(
            client = client,
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
            onFeedback = { feedback += it },
        )
        val session = DesktopGameSession(
            restore = DesktopSessionRestore(snapshot = null, mode = com.sza.knc.core.game.GameMode.CLASSIC, gameType = GameType.SQUARE_GROWING),
            buildStamp = stamp,
            persist = {},
            seedSource = GameSeedSource { 101L },
            leaderboardTracker = tracker,
        )
        var guard = 0
        while (session.state.status == GameStatus.PLAYING && guard < 200) {
            session.skipTurn()
            guard++
        }
        assertEquals(GameStatus.GAME_OVER, session.state.status)
        assertIs<LeaderboardSubmissionFeedback.Accepted>(feedback.last())

        mode = "unavailable"
        var boardOut: LeaderboardClientOutcome<LeaderboardBoardResponse>? = null
        client.fetchBoard(GameType.SQUARE_GROWING, "square_growing", 1) { boardOut = it }
        assertIs<LeaderboardClientOutcome.Unavailable>(boardOut)
        assertEquals(GameStatus.PLAYING, session.newRun(GameType.SQUARE_GROWING).status)

        mode = "inactive"
        client.fetchBoard(GameType.SQUARE_GROWING, "square_growing", 1) { boardOut = it }
        val inactive = assertIs<LeaderboardClientOutcome.InactiveRulesVersion>(boardOut)
        assertEquals("Update Desktop KnC", inactive.updateHint)

        mode = "ok"
        var delOut: LeaderboardClientOutcome<LeaderboardDeleteGuestResponse>? = null
        client.deleteMyData { delOut = it }
        assertEquals(2, assertIs<LeaderboardClientOutcome.Ok<LeaderboardDeleteGuestResponse>>(delOut).value.entriesRemoved)
        assertNull(storage.loadGuest())

        // Guest identity persists across DesktopStateStore write/load cycles.
        val tempDir = Files.createTempDirectory("knc-desktop-lb")
        try {
            val store = DesktopStateStore(tempDir.resolve(DesktopStateStore.FILE_NAME), stamp)
            val saved = DesktopSavedState(
                leaderboardGuestToken = "tok-d9",
                leaderboardGuestPseudonym = "PineHawk",
            )
            store.write(saved)
            val loaded = assertIs<DesktopStoreLoad.Loaded>(store.load()).saved
            assertEquals(
                LeaderboardGuestIdentity("tok-d9", "PineHawk"),
                LeaderboardGuestIdentity(loaded.leaderboardGuestToken!!, loaded.leaderboardGuestPseudonym!!),
            )
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
